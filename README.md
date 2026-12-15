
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


## Try it

see Eluvio - DRM rental test (offline)

- click download arrow
  - select 1280x360 video and Stereo audio
  - wait for it to complete
- turn on airplane mode
- play it
- click checked-arrow icon again to delete (and try again)


## Important Note

This implementation sends a Widevine license release for a deleted download,
so the license server learns of the deletion.  **That is not stock exoplayer.**

To remove it, comment out this line:
```
      releaseOfflineLicense(mediaItem, download);
```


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

