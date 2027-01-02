<div align="center">

<img src="docs/media/banner.svg" alt="ReelSeam offline Android video editor" width="100%" />

# ReelSeam — Offline Android Video Editor for Lossless Cuts and Joins

**Edit video on Android with lossless cuts and joins, precise trimming, audio tools, color controls, subtitles, and flexible exports. ReelSeam works offline and re-encodes only when your edit needs it.**

[Download the stable release](https://github.com/SkyDontFall/ReelSeam/releases/latest) · [Try version 0.8.0 alpha](https://github.com/SkyDontFall/ReelSeam/releases/tag/v0.8.0-alpha) · [Supported formats](docs/formats.md) · [Report a bug](https://github.com/SkyDontFall/ReelSeam/issues)

Android 10+ · arm64-v8a · GPL-3.0-or-later

</div>

---

## Edit video without an unnecessary quality loss

ReelSeam is an offline video editor for Android phones. It can copy compatible video and audio streams when cutting or joining, so those operations do not require a new encode. Choose re-encoding for frame-accurate boundaries, effects, or a different output format. Files stay on your device; the app does not request internet access.

### Editing and image tools

- Cut, join, reorder, undo, and redo clips; navigate with thumbnails, waveforms, markers, scene changes, and black-frame search.
- Compare the source and edited image with a split view. Crop, rotate, resize, stabilize, change speed, fade, and adjust frame rate.
- Adjust color, import 3D LUTs, sharpen or denoise, and use HDR-to-SDR tone mapping. Add text, subtitles, images, drawings, transitions, and animated or video layers.
- Blur, pixelate, or cover selected areas, with motion tracking for moving subjects.

### Audio, subtitles, and export

- Manage multiple audio tracks; import audio, record voice, align recordings, and adjust gain, timing, EQ, compression, pitch, and noise.
- Open or create SRT and ASS subtitles and chapters. Automatic speech captions are available through the separate ReelSeam Captions add-on and run on-device.
- Export video, audio, image sequences, contact sheets, GIF, and animated WebP. Use presets, templates, batches, and an export queue for repeat work.
- Save and reopen projects, recover edits after a crash, and open videos from Android sharing and file apps.

## Screenshots

| Timeline and markers | Before and after | Audio tracks | Export settings |
| :---: | :---: | :---: | :---: |
| <img src="docs/media/markers.png" alt="Timeline navigation and named markers" width="210" /> | <img src="docs/media/compare.png" alt="Split-screen before and after comparison" width="210" /> | <img src="docs/media/audio.png" alt="Multi-track audio editing" width="210" /> | <img src="docs/media/export.png" alt="Video export and lossless cuts" width="210" /> |

## Releases and installation

The latest stable release is **0.6.0**. **0.8.0 alpha** is available for evaluation and includes the export queue, presets, templates, batch exports, collected projects, and automatic captions through the separate add-on. Alpha builds may have unfinished behavior; see the release notes and [known limitations](#known-limitations) before use.

1. Download the `arm64-v8a` ReelSeam APK from the [latest release](https://github.com/SkyDontFall/ReelSeam/releases/latest). To try 0.8.0 alpha, choose its [release page](https://github.com/SkyDontFall/ReelSeam/releases/tag/v0.8.0-alpha).
2. Install it on a device running Android 10 or later.
3. Open a video in ReelSeam, or share it from another app and choose **Open with ReelSeam**.
4. For automatic captions, install the matching ReelSeam Captions add-on APK from the same release.

## Supported formats

ReelSeam supports common video containers including MP4, MOV, MKV, MPEG-TS, AVI, FLV, WMV, MPG, VOB, and MXF. It can export video, audio-only files, still images, image sequences, contact sheets, GIF, and animated WebP. Encoding options include supported device hardware codecs and bundled software encoders. Container and codec combinations vary by device and source file; see the [format compatibility guide](docs/formats.md).

## Known limitations

- Device coverage is still limited; most hands-on checks have used one Android phone. Compatibility can vary with Android version, device codecs, and source media.
- Stream-copy cuts follow keyframe boundaries. Hybrid smart-cut is not yet available in the app UI.
- Re-encoding drops Dolby Vision and HDR10+ dynamic metadata.
- Playback previews may not show every effect exactly as exported. The still picture and export apply the edit.
- Android may limit long background exports. See the release notes and in-app information for current constraints.

## Build from source

Requirements: Android SDK (compile SDK 37, minimum SDK 29), Java 17, Android NDK `30.0.16248370`, and CMake.

```bash
git clone https://github.com/SkyDontFall/ReelSeam.git
cd ReelSeam
./gradlew :app:assembleRelease
```

To install a side-by-side test build without replacing app data:

```bash
./gradlew :app:installDebug -PcheckId
```

## Architecture and license

The Android interface and app services use Kotlin, Jetpack Compose, and Media3. The media engine uses C++, JNI, and FFmpeg-based components. ReelSeam Captions is a separate APK and add-on; the main editor does not include a speech recognition engine.

ReelSeam is free and open-source software under **GPL-3.0-or-later**. See [LICENSE](LICENSE) and [NOTICE.md](NOTICE.md) for license terms and third-party notices.
