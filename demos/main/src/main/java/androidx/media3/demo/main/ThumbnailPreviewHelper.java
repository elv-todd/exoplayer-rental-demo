/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package androidx.media3.demo.main;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.common.util.Util;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSourceUtil;
import androidx.media3.datasource.DataSpec;
import androidx.media3.exoplayer.dash.DashSegmentIndex;
import androidx.media3.exoplayer.dash.manifest.AdaptationSet;
import androidx.media3.exoplayer.dash.manifest.DashManifest;
import androidx.media3.exoplayer.dash.manifest.Period;
import androidx.media3.exoplayer.dash.manifest.RangedUri;
import androidx.media3.exoplayer.dash.manifest.Representation;
import androidx.media3.ui.TimeBar;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Shows a scrub-preview thumbnail above the time bar, using the DASH thumbnail tile track
 * (contentType="image" with the dashif thumbnail_tile EssentialProperty).
 *
 * <p>Rather than selecting the image track in the player, this fetches the tile JPEGs itself and
 * crops the cell for the scrub position. Tile URLs get the manifest URL's query parameters (e.g.
 * {@code authorization}) appended, since the fabric's image SegmentTemplate doesn't carry them.
 */
@OptIn(markerClass = UnstableApi.class)
/* package */ final class ThumbnailPreviewHelper implements TimeBar.OnScrubListener {

  private static final String TAG = "ThumbnailPreview";

  private final Player player;
  private final TimeBar timeBar;
  private final View timeBarView;
  private final ImageView thumbnailView;
  private final DataSource.Factory dataSourceFactory;
  private final ExecutorService executor;
  private final Handler mainHandler;
  // Tile URL -> region decoder over the downloaded JPEG. Each tile is a few MB compressed; decoding
  // the whole grid as one bitmap would be ~100MB, so decode only the requested cell.
  private final LruCache<String, BitmapRegionDecoder> decoders;

  private boolean scrubbing;
  private long requestedPositionMs;

  public ThumbnailPreviewHelper(
      Context context, Player player, TimeBar timeBar, ImageView thumbnailView) {
    this.player = player;
    this.timeBar = timeBar;
    this.timeBarView = (View) timeBar;
    this.thumbnailView = thumbnailView;
    this.dataSourceFactory = DemoUtil.getHttpDataSourceFactory(context);
    this.executor = Executors.newSingleThreadExecutor();
    this.mainHandler = new Handler(Looper.getMainLooper());
    this.decoders =
        new LruCache<String, BitmapRegionDecoder>(/* maxSize= */ 4) {
          @Override
          protected void entryRemoved(
              boolean evicted,
              String key,
              BitmapRegionDecoder oldValue,
              @Nullable BitmapRegionDecoder newValue) {
            oldValue.recycle();
          }
        };
    timeBar.addListener(this);
  }

  public void release() {
    timeBar.removeListener(this);
    mainHandler.removeCallbacksAndMessages(null);
    thumbnailView.setVisibility(View.INVISIBLE);
    // Evict (and recycle) decoders on the executor thread so it can't race an in-flight decode.
    executor.execute(
        () -> {
          synchronized (decoders) {
            decoders.evictAll();
          }
        });
    executor.shutdown();
  }

  // TimeBar.OnScrubListener

  @Override
  public void onScrubStart(TimeBar timeBar, long position) {
    scrubbing = true;
    requestThumbnail(position);
  }

  @Override
  public void onScrubMove(TimeBar timeBar, long position) {
    requestThumbnail(position);
  }

  @Override
  public void onScrubStop(TimeBar timeBar, long position, boolean canceled) {
    scrubbing = false;
    thumbnailView.setVisibility(View.INVISIBLE);
  }

  // Internal methods

  private void requestThumbnail(long positionMs) {
    requestedPositionMs = positionMs;
    @Nullable ThumbnailRequest request = buildRequest(positionMs);
    if (request == null) {
      thumbnailView.setVisibility(View.INVISIBLE);
      return;
    }
    positionThumbnailView(positionMs);
    executor.execute(
        () -> {
          @Nullable Bitmap bitmap = loadCell(request);
          mainHandler.post(
              () -> {
                // Drop stale results: only show the cell for the latest scrub position.
                if (!scrubbing || requestedPositionMs != positionMs) {
                  return;
                }
                if (bitmap == null) {
                  thumbnailView.setVisibility(View.INVISIBLE);
                  return;
                }
                thumbnailView.setImageBitmap(bitmap);
                thumbnailView.setVisibility(View.VISIBLE);
              });
        });
  }

  /** Centers the thumbnail horizontally over the scrub position, clamped to the time bar. */
  private void positionThumbnailView(long positionMs) {
    long durationMs = player.getDuration();
    if (durationMs == C.TIME_UNSET || durationMs <= 0) {
      return;
    }
    View parent = (View) thumbnailView.getParent();
    int[] barLocation = new int[2];
    int[] parentLocation = new int[2];
    timeBarView.getLocationInWindow(barLocation);
    parent.getLocationInWindow(parentLocation);
    float fraction = Math.min(1f, Math.max(0f, (float) positionMs / durationMs));
    float centerX = barLocation[0] - parentLocation[0] + fraction * timeBarView.getWidth();
    float x = centerX - thumbnailView.getWidth() / 2f;
    x = Math.max(0, Math.min(x, parent.getWidth() - thumbnailView.getWidth()));
    thumbnailView.setTranslationX(x);
    // Sit just above the time bar.
    float y =
        barLocation[1] - parentLocation[1] - thumbnailView.getHeight() - thumbnailView.getTop();
    thumbnailView.setTranslationY(y);
  }

  @Nullable
  private ThumbnailRequest buildRequest(long positionMs) {
    Object manifestObject = player.getCurrentManifest();
    if (!(manifestObject instanceof DashManifest)) {
      return null;
    }
    DashManifest manifest = (DashManifest) manifestObject;

    // Find the period containing the position (VOD content here is typically a single period).
    int periodIndex = 0;
    for (int i = 0; i < manifest.getPeriodCount(); i++) {
      if (manifest.getPeriod(i).startMs <= positionMs) {
        periodIndex = i;
      }
    }
    Period period = manifest.getPeriod(periodIndex);
    @Nullable Representation representation = findThumbnailRepresentation(period);
    if (representation == null) {
      return null;
    }
    @Nullable DashSegmentIndex index = representation.getIndex();
    if (index == null) {
      return null;
    }
    Format format = representation.format;
    int columns = format.tileCountHorizontal;
    int rows = format.tileCountVertical;
    if (columns <= 0 || rows <= 0 || format.width <= 0 || format.height <= 0) {
      return null;
    }

    long periodDurationUs = manifest.getPeriodDurationUs(periodIndex);
    long positionInPeriodUs = Util.msToUs(positionMs - period.startMs);
    long segmentNum = index.getSegmentNum(positionInPeriodUs, periodDurationUs);
    long segmentStartUs = index.getTimeUs(segmentNum);
    // Same tile timing as stock ExoPlayer (DefaultDashChunkSource + ContainerMediaChunk): the
    // segment's duration as returned by the index, divided evenly across the grid's cells.
    long segmentDurationUs = index.getDurationUs(segmentNum, periodDurationUs);
    if (segmentDurationUs <= 0) {
      return null;
    }
    int cellCount = columns * rows;
    int cell =
        (int)
            Math.min(
                cellCount - 1,
                Math.max(0, (positionInPeriodUs - segmentStartUs) * cellCount / segmentDurationUs));

    RangedUri rangedUri = index.getSegmentUrl(segmentNum);
    Uri tileUri = rangedUri.resolveUri(representation.baseUrls.get(0).url);
    tileUri = withManifestQueryParams(tileUri);

    int cellWidth = format.width / columns;
    int cellHeight = format.height / rows;
    int left = (cell % columns) * cellWidth;
    int top = (cell / columns) * cellHeight;
    return new ThumbnailRequest(
        tileUri, new Rect(left, top, left + cellWidth, top + cellHeight));
  }

  @Nullable
  private static Representation findThumbnailRepresentation(Period period) {
    for (AdaptationSet adaptationSet : period.adaptationSets) {
      if (adaptationSet.type == C.TRACK_TYPE_IMAGE && !adaptationSet.representations.isEmpty()) {
        return adaptationSet.representations.get(0);
      }
    }
    return null;
  }

  /** Copies query params from the media item's (manifest) URI that the tile URI doesn't have. */
  private Uri withManifestQueryParams(Uri tileUri) {
    @Nullable MediaItem mediaItem = player.getCurrentMediaItem();
    if (mediaItem == null || mediaItem.localConfiguration == null) {
      return tileUri;
    }
    Uri manifestUri = mediaItem.localConfiguration.uri;
    Uri.Builder builder = tileUri.buildUpon();
    for (String name : manifestUri.getQueryParameterNames()) {
      if (tileUri.getQueryParameter(name) == null) {
        @Nullable String value = manifestUri.getQueryParameter(name);
        if (value != null) {
          builder.appendQueryParameter(name, value);
        }
      }
    }
    return builder.build();
  }

  /** Runs on the executor thread. */
  @Nullable
  private Bitmap loadCell(ThumbnailRequest request) {
    String key = request.tileUri.toString();
    try {
      @Nullable BitmapRegionDecoder decoder;
      synchronized (decoders) {
        decoder = decoders.get(key);
      }
      if (decoder == null) {
        DataSource dataSource = dataSourceFactory.createDataSource();
        byte[] bytes;
        try {
          dataSource.open(new DataSpec(request.tileUri));
          bytes = DataSourceUtil.readToEnd(dataSource);
        } finally {
          DataSourceUtil.closeQuietly(dataSource);
        }
        decoder = BitmapRegionDecoder.newInstance(bytes, 0, bytes.length, /* isShareable= */ false);
        if (decoder == null) {
          Log.w(TAG, "Could not decode thumbnail tile: " + request.tileUri.getPath());
          return null;
        }
        synchronized (decoders) {
          decoders.put(key, decoder);
        }
      }
      synchronized (decoder) {
        return decoder.decodeRegion(request.cellRect, /* options= */ null);
      }
    } catch (IOException | RuntimeException e) {
      Log.w(TAG, "Thumbnail tile load failed: " + request.tileUri.getPath(), e);
      return null;
    }
  }

  private static final class ThumbnailRequest {
    final Uri tileUri;
    final Rect cellRect;

    ThumbnailRequest(Uri tileUri, Rect cellRect) {
      this.tileUri = tileUri;
      this.cellRect = cellRect;
    }
  }
}
