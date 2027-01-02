<div align="center">

<img src="docs/media/banner.svg" alt="ReelSeam — Lossless Android Video Editor" width="100%" />

# ReelSeam

**A fast, 100% offline Android video editor that cuts and joins without quality loss, and re-encodes only when you ask.**

[Latest Release](https://github.com/SkyDontFall/ReelSeam/releases/latest)
[License: GPL-3.0-or-later](LICENSE)
[Android 10+ (arm64)](https://github.com/SkyDontFall/ReelSeam/releases)
[Offline Only](app/src/main/AndroidManifest.xml)

[Download Latest APK](https://github.com/SkyDontFall/ReelSeam/releases/latest) · [Try the 0.8.0 Alpha](https://github.com/SkyDontFall/ReelSeam/releases/tag/v0.8.0-alpha) · [Supported Formats](docs/formats.md) · [Roadmap](ROADMAP.md) · [Report a Bug](https://github.com/SkyDontFall/ReelSeam/issues)

</div>

---

## Why ReelSeam?

Most mobile video editors force a full re-encode just to trim a clip, bloat to hundreds of megabytes, and phone home with telemetry. **ReelSeam** brings the desktop philosophy of Avidemux to Android—built from scratch in Kotlin and C++ (using zero Avidemux code) in a ~34 MB APK.

- **Instant Lossless Editing:** Cut, trim, join, reorder, and rotate or adjust aspect ratio at the container level without touching your video quality.
- **Desktop-Class Codecs in Your Pocket:** Pair your phone's hardware encoders with built-in **x264**, **x265**, **SVT-AV1**, and **VP9 (libvpx)**, complete with quality, bitrate, and target file-size controls.
- **44–78% Less Battery on Re-encodes:** Hardware-accelerated decoding during re-encoding cuts energy use dramatically while staying verified frame-by-frame against software decoding.
- **Private by Architecture:** Zero `INTERNET` permission in `AndroidManifest.xml`. No accounts, no analytics, no cloud uploads, and GPS/location metadata is stripped on export by default.
- **Color-Accurate Dark UI:** Always-dark Material 3 interface (near-black `#07080A` with white accents) so a bright surround never skews your eye while grading or comparing frames.

---

## Screenshots

| Navigation & Named Markers | Before / After Split Compare | Multi-Track Audio | Export & Lossless Cuts |
| :---: | :---: | :---: | :---: |
| <img src="docs/media/markers.png" alt="Navigation and named markers" width="210" /> | <img src="docs/media/compare.png" alt="Before and after split compare" width="210" /> | <img src="docs/media/audio.png" alt="Multi-track audio" width="210" /> | <img src="docs/media/export.png" alt="Export and lossless cuts" width="210" /> |

---

## Features

### Lossless & Frame-Exact Editing
- **Stream-copy cuts & joins:** Packet-by-packet cutting, joining, reordering, undo/redo, and keyframe snap preview.
- **Frame-exact re-encoding:** Switch seamlessly to full re-encode when you need frame-accurate trims, filters, or codec conversion.
- **Smart timeline navigation:** Thumbnail and audio waveform timeline, snapping, named markers, scene-change detection, and black-frame search.
- **Before/After Compare:** Draggable split-screen comparison view to inspect grades, sharpening, denoise, or stabilization in real time.

### Video Effects, Grading & Overlays
- **Geometry & framing:** Rotate, flip, straighten, crop, auto-deborder, resize, zoom, fade, FPS conversion, and deinterlace.
- **Color & restoration:** Color grading controls, `.cube` 3D LUT import, sharpen, denoise, HDR-to-SDR tone mapping, and video stabilization (`vid.stab`).
- **Motion & time:** Speed control (`0.25x`–`4x`), speed ramps, reverse playback, and freeze frames.
- **Overlays & privacy redaction:** Burned-in text and subtitles, image overlays, arrows/boxes/freehand drawing, and blur/pixelate/fill regions with motion tracking.

### Transitions & Layers
- **Transitions:** Crossfade, wipe, slide, or zoom between two parts of the edit.
- **Layers:** Video, pictures, text, GIF, APNG, or animated WebP above the main video, each with its own time, place, size, turn, crop, opacity, blend (Multiply, Screen, Overlay), mask, key color, and eased movement. Split screen places up to four side by side or stacked.

### Audio Studio
- **Multi-track management:** Keep, remove, reorder, duplicate, or export audio-only tracks.
- **External audio import:** Bring in MP3, AAC, M4A, FLAC, WAV, OGG, Opus, AC3, MKA, or extract audio directly from another video.
- **Processing & cleanup:** Time shift, gain, loudness normalization, resampling, channel mix/remap, dynamic range compression (DRC), 3-band EQ, noise removal for speech, pitch shift, fades, volume curves, and automatic silence removal.
- **Mixed sound:** Several sounds at once without clipping, ducking under speech, beat markers and tempo, lining up two recordings by their sound, and voice recording (the app asks for the microphone only when you press "Record voice").

### Batch Work & Larger Projects
- **Export queue:** Add more exports while one runs. The queue survives a crash, a restart and Android's limits, waits when the phone is hot or low on battery, and asks for a file that has moved.
- **Presets, templates & batches:** Save export settings and where a video is cut, then run them over many videos, with a list of what each export will be before anything starts.
- **Projects:** Earlier versions of an edit, your own intro, outro and watermark, and "collect into a folder": a project with all of its files, to move or to keep. The app's copies of effect files (pictures, color looks, subtitles) are listed under "About and licenses", where you can delete them.

### Subtitles, Chapters & Utility Exports
- **Subtitles & chapters:** SRT/ASS and embedded text subtitles that automatically follow your cuts, plus chapter generation from named markers.
- **Captions from speech:** With the separate, free add-on **ReelSeam Captions**, the app writes down what is said, on your phone and without the internet. Correct the texts, export them as a subtitle track or an SRT file, or draw them into the picture. *(New in 0.8.0.)*
- **Quick exports:** Export PNG/JPEG frame sequences (up to 300 frames), animated GIFs and WebP clips, contact sheets (up to 200 frames), or import image sequences.
- **Workflow polish:** Save and reopen projects, automatic crash recovery, Android Share / "Open with" integration, and background exports with live notification progress.

---

## Supported Formats

| Direction | Containers & Formats |
| :--- | :--- |
| **Import** | MP4, MOV, MKV, MPEG-TS, AVI, FLV, WMV, MPG, VOB, MXF, image sequences |
| **Export** | MP4, MKV, MOV, MPEG-TS, MPG, FLV, raw H.264 / HEVC, GIF, animated WebP, PNG/JPEG frames, contact sheets, audio-only |
| **Video Encoders** | Device hardware encoders + built-in **x264**, **x265**, **SVT-AV1**, **libvpx (VP9)** |
| **Audio Formats** | MP3 (LAME), AAC, M4A, FLAC, WAV, OGG, Opus, AC3, MKA |

See [docs/formats.md](docs/formats.md) for detailed container and codec compatibility.

---

## Installation

### Download the APK (Recommended)
1. Open the [Releases page](https://github.com/SkyDontFall/ReelSeam/releases/latest) and download the latest `arm64-v8a` APK. That is the stable version, 0.6.0. The export queue, presets, templates, batches and the other parts of "Batch Work & Larger Projects" and captions from speech are in the [0.8.0 alpha](https://github.com/SkyDontFall/ReelSeam/releases/tag/v0.8.0-alpha), which installs over it and keeps the app's data. For captions, also install the `ReelSeam-Captions` APK from the same page.
2. Install on any **Android 10+** (`arm64-v8a`) device.
3. Open a clip directly inside ReelSeam or share any video from your gallery using **Open with → ReelSeam**.

### Build from Source

**Requirements:** Android SDK (compileSdk 37 / minSdk 29), NDK r30 (`30.0.16248370`), Java 17, and CMake.

```bash
git clone https://github.com/SkyDontFall/ReelSeam.git
cd ReelSeam
./gradlew :app:assembleRelease
```

To install a side-by-side test build without touching your installed app data:

```bash
./gradlew :app:installDebug -PcheckId
```

---

## Architecture

ReelSeam is split cleanly into Gradle modules. The captions add-on is a second APK.

| Module | Stack | Responsibility |
| :--- | :--- | :--- |
| `:app` | Kotlin, Jetpack Compose, Material 3, Media3 ExoPlayer | Editor UI, timeline & waveform cache, split-screen compare, project storage, foreground `ExportService` |
| `:engine` | C++, JNI, FFmpeg 9.1, dav1d, x264, x265, SVT-AV1, libvpx, vid.stab, libass | Pure native media engine with zero UI dependencies—remuxing, decoding, filters, audio DSP, stabilization, and encoding |
| `:addon` | Kotlin | The protocol between the app and an add-on |
| `:captions` | C++, Kotlin, whisper.cpp | The separate **ReelSeam Captions** add-on: speech to text |

---

<details>
<summary><strong>Current Status &amp; Known Limitations (v0.8.0)</strong></summary>

ReelSeam is under active development (Phases 1–8 built). The export queue, batches and collected projects passed their checks on one phone ([docs/phase-7-checks.md](docs/phase-7-checks.md)). A few checks by hand from 0.6.0 are still open; [docs/phase-6-checks.md](docs/phase-6-checks.md) and [docs/phase-8-checks.md](docs/phase-8-checks.md) list them. Please keep the following current constraints in mind:

- **Device coverage:** Primarily tested so far on one Android 16 phone (`arm64-v8a`, Android 10+ supported). Bug reports from other devices and Android versions are welcome.
- **Captions:** Clear English speech is written down well. Other languages are clearly worse (measured: German and Spanish).
- **Smart-cut:** Pure stream-copy cuts snap to keyframes; hybrid smart-cut (re-encoding only boundary GOPs) is not yet enabled in the app UI (see [docs/smart-cut.md](docs/smart-cut.md)).
- **Open-GOP streams:** Stream-copy boundaries respect IDR keyframe constraints.
- **HDR metadata:** Dolby Vision and HDR10+ dynamic metadata are dropped when re-encoding.
- **Burned-in text font:** Currently uses bundled Noto Sans Regular for rendered text overlays.
- **Android 15+ background processing:** Android 15+ enforces a 6-hour/day foreground media-processing quota on long background exports.
- **Playing an edit:** Not every effect is shown while playing (the app names them; the still picture is exact). Up to four videos play at once in 1080p and two in 4K. A layer that goes backwards shows its first picture, and turned layers have hard edges.
- **Project files:** 0.6.0 and newer open projects from older versions, but version 0.5.0 cannot open a project that they save.
- **Export queue:** One export runs at a time, and only videos and sound files go through it. A batch decodes in software, which is slower than the phone's decoder.
- **Sound:** Lining up two recordings listens to the first 30 minutes of each and does not correct drift. Ducking goes down to -40 dB at most. A voice recording that no edit uses stays in the app's storage until the app's data is cleared.

</details>

---

## Open-Source Components & License

ReelSeam is free software licensed under **GPL-3.0-or-later** — see [LICENSE](LICENSE) and [NOTICE.md](NOTICE.md) for full license text and attributions.

Built on top of FFmpeg 9.1, dav1d, x264, x265, SVT-AV1, libvpx, LAME, Opus, libwebp, libass, FreeType, FriBidi, HarfBuzz, vid.stab, Noto Sans, and AndroidX / Jetpack Compose / Media3.
