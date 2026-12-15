
# DRM rental demo

## Setup: set your token

add your Eluvio authorization token to `local.properties` in the repo root,
creating the file if it isn't there, via adding this line:

```
eluvio.token=<token>
```

There is also a convenience script that sets that line for you:

```
./set-token.sh <token>
```

Then build and run the `demo` configuration in Android Studio.

`local.properties` is ignored by git. The build puts your token in place of `::TOKEN::` in the sample list
(`demos/main/src/main/assets/eluvio.exolist.json`), in the built app only.


## Important Note

This implementation sends a Widevine license release for a deleted download,
so the license server learns of the deletion.  **That is not stock exoplayer.**

To remove it, comment out this line:
```
      releaseOfflineLicense(mediaItem, download);
```


## Try it

look for item **Eluvio - DRM rental test (offline)**

- click download arrow
  - select 1280x360 video and Stereo audio
  - wait for it to complete
- turn on airplane mode
- play it
- click checked-arrow icon again to delete (and try again)


## Logging license traffic

`wv-license-log.py` shows what the app sends to the Widevine license server (`/ks/wv`) and what comes back:
new licenses, downloads (offline licenses), renewals and releases. It runs on your computer, forwards each request
unchanged to the real server, and writes both sides to a log, decoded.

Needs `python3`, `curl` and `protoc` (`brew install protobuf`), and the phone connected over USB.

1. Start the logger in the repo root (it prints a line for each request):
   ```
   ./wv-license-log.py
   ```
2. Let the phone reach it over USB (redo this after reconnecting the phone):
   ```
   adb reverse tcp:8099 tcp:8099
   ```
3. Add this line to `local.properties`, then build and run the `demo` configuration:
   ```
   eluvio.licenseProxy=http://localhost:8099
   ```
   The build then sends every `https://<host>/ks/wv/` license URL in the sample list to
   `http://localhost:8099/<host>/ks/wv/` instead, in the built app only. Debug builds allow plain HTTP to
   localhost for this (`demos/main/src/debug`); release builds don't.
4. Use the app, and read `wv-license.log` (git-ignored).

When done, remove the `eluvio.licenseProxy` line and rebuild, stop the logger, and run
`adb reverse --remove tcp:8099`. The samples only play while the logger and the USB link are up.

Reading the log (field numbers from `protoc --decode_raw`; `authorization` tokens are written as `REDACTED`):
- request, top-level `3`: request type, `1` new, `2` renewal, `3` release
- request, `2 { 1 { 2: ... } }`: license type for a new license, `1` streaming, `2` offline (download)
- request, `2 { 2 { 3 { 1 { ... } } } }`: the existing license a renewal or release is for; its first field is
  the license id, and a renewal also carries `2` (seconds since playback started) and `3` (seconds since last
  played)
- response, `2 { 1 { ... } }`: the license id (`1`), type (`4`: `1` streaming, `2` offline) and version (`5`)
- response, `2 { 2 { ... } }`: the policy: `1` can play, `2` can persist, `3` can renew, `4` rental duration,
  `5` playback duration, `6` license duration (seconds)
- a non-200 response is logged as text: that's our license server refusing the request


---

## Built atop AndroidX Media

this is a fork of AndroidX Media

AndroidX Media is a collection of libraries for implementing media use cases on
Android, including local playback (via ExoPlayer), video editing (via Transformer) and media sessions.

### Documentation

*   The [developer guide][] provides a wealth of information.
*   The [class reference][] documents the classes and methods.
*   The [release notes][] document the major changes in each release.
*   The [media dev center][] provides samples and guidelines.
*   Follow our [developer blog][] to keep up to date with the latest
    developments!

[developer guide]: https://developer.android.com/guide/topics/media/media3
[class reference]: https://developer.android.com/reference/androidx/media3/common/package-summary
[release notes]: RELEASENOTES.md
[media dev center]: https://developer.android.com/media
[developer blog]: https://medium.com/google-exoplayer

