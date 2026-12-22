# Task: build a small, fully working Android video editor

Build a native Android app in this folder that does the four operations below, and nothing else.
It is inspired by Avidemux's copy-or-re-encode model. It is a new app, not a port.

## License

The app is open source under **GPL-3.0-or-later** (version 3 because the AndroidX libraries are
Apache-2.0, which is not compatible with GPL-2). Add a `LICENSE` file, license notices for every
dependency, and check that each new dependency is GPL-3 compatible. Avidemux may be read as a
reference. If any of its code is reused, first confirm that file's license allows GPL-3, keep its
copyright notices and say which files came from it.

## The four features

1. **Lossless trim.** Keep a chosen range without re-encoding video or audio. Start and end snap to
   keyframes. Show the snapped times BEFORE the user exports.
2. **Frame-exact trim (re-encode).** Keep exactly the frames from the chosen start frame to the chosen
   end frame, inclusive.
3. **Insert anywhere (re-encode).** Insert a second video at any frame of the main video and re-render.
4. **Frame grab.** Save the current frame, or every frame in a short selected range, as PNG at the
   source resolution and bit depth.

Out of scope: filters, transitions, text, multi-track timeline, undo history, scripting, accounts,
ads, analytics, network access.

## Stack

- **App:** Kotlin, Jetpack Compose, Material 3. Single activity, ViewModel + StateFlow.
- Gradle Kotlin DSL with a version catalog. minSdk 29, latest stable compile/target SDK.
- **Engine:** FFmpeg libraries (libavformat, libavcodec, libavfilter, libavutil, libswscale,
  libswresample), called from a small C/C++ layer through JNI. Do not shell out to an ffmpeg binary.
- **Playback only:** AndroidX Media3 ExoPlayer, latest stable release.
- Storage Access Framework for input (video picker and file picker, so MKV/AVI/TS are selectable);
  MediaStore for output (Movies/ and Pictures/). Hand files to native code as file descriptors. Every
  input must be seekable.

## Building FFmpeg

- Build from the official FFmpeg source, latest stable release (9.1 as of December 2026; check
  ffmpeg.org). Verify the download's signature or checksum. No third-party prebuilt binaries, and no
  FFmpegKit or its forks.
- Cross-compile with the Android NDK (r28 or newer). Use WSL2 with the Linux NDK.
- arm64-v8a only. Shared libraries, aligned for 16 KB pages; verify the alignment.
- `--enable-gpl --disable-nonfree`. Do not add x264 or x265 yet; this version encodes with the
  hardware encoders.
- Enable `--enable-jni --enable-mediacodec --enable-zlib` and the `h264_mediacodec` and
  `hevc_mediacodec` encoders. Confirm from the configure output that they and the PNG encoder exist.
- Register the JavaVM with FFmpeg in `JNI_OnLoad`.
- Commit the build script with a pinned version. Show the license texts in the app and say where to
  get the source for the app and FFmpeg.

## Input and output support

- Containers: MP4, MOV, MKV, MPEG-TS, AVI.
- Video: H.264, HEVC, MPEG-2, MPEG-4 Part 2 (Xvid/DivX), VP9 and AV1 for all four features.
- Audio: copy any codec the output container accepts. Re-encode paths output AAC.
- Output: MP4 or MKV. Default to the input's family (MP4/MOV to MP4, everything else to MKV). Before
  export, block combinations the container cannot hold and explain why.
- Re-encode paths output H.264 or HEVC, matching the source when it is one of those.
- Handle rotation, variable frame rate, B-frames, non-zero start times, missing or broken timestamps
  (TS, AVI) and more than one audio track (keep all on copy when trimming).

## Architecture

- `engine/` module with no UI code: probe, frame index, frame decoder, stream-copy remuxer,
  re-encoder, frame grabber. A thin Kotlin API over the native code, with progress and cancel.
- `app/` module: Compose UI.
- **Frame index:** read every video packet once and record presentation timestamp, decode timestamp
  and keyframe flag, ordered by presentation time. All stepping, snapping and cutting uses this index.
  Never compute frame positions from a nominal frame rate. Do not trust the keyframe flag alone for
  cut points: check that the frame is one a decoder can start from cleanly.
- **Preview:** the still frame shown while stepping or scrubbing is decoded by FFmpeg, so it is exactly
  the frame the edit will use. ExoPlayer is only for playing with sound. If it cannot play a file, keep
  editing available through still frames and say so.
- One edit model: a list of loaded sources and an ordered list of segments (source, start, end), plus
  a mode (copy or re-encode). Trim is one segment; insert is three. Exporters work on the segment list,
  not on special cases. `ROADMAP.md` shows what comes later; build only what this file asks for.
- Long exports must survive the app going to the background (foreground service, correct service type).

## Rules for the stream-copy path (feature 1)

- Copy compressed packets unchanged apart from container-level bitstream conversion (for example
  `h264_mp4toannexb`, `hevc_mp4toannexb`, `aac_adtstoasc`). No decoder or encoder may be involved.
- Preserve rotation, color metadata, and B-frame timestamps. Output timestamps must be monotonic.
- A cut may only start on a sync frame a decoder can start from cleanly. For HEVC and H.264 open GOPs,
  drop or reject leading frames that reference data before the cut.
- A kept range ends just before a keyframe, or at end of file.
- Trim and offset audio by timestamp. A/V drift at any cut must be under 50 ms.
- Never silently fall back to re-encoding.

## Rules for re-encode paths (features 2 and 3)

- Decode with FFmpeg (MediaCodec decoder where it is reliable, software decoder as fallback). Encode
  with `h264_mediacodec` or `hevc_mediacodec`.
- Output keeps the main video's resolution, color information and bit depth, with a bitrate at least
  equal to the source's. If the device or encoder path cannot keep 10-bit or HDR, tell the user before
  export and let them cancel. Never downconvert silently.
- The inserted clip is scaled and letterboxed to the main video's frame, its timestamps and frame rate
  preserved, and its audio resampled to the main format. A clip without audio gets silence.

## Rules for frame grabs

- Decode in software to the exact indexed frame. No "closest keyframe" shortcut.
- Convert to RGB using the stream's color matrix and range. Apply rotation.
- Encode PNG with FFmpeg: 8-bit for 8-bit sources, 16-bit for 10-bit and higher. Keep the original
  transfer values for HDR, write color metadata where PNG supports it, and tell the user the image may
  look flat in viewers that ignore it.

## UI

One editor screen: open button, preview, scrubber, previous/next frame, previous/next keyframe, set
start, set end, "insert clip here", and an export action that offers the valid modes and states whether
each one re-encodes. Show current time, frame number, and whether the frame is a keyframe. Show
progress with cancel, and where the output was saved.

## Testing and definition of done

- First check for WSL2, a JDK, the Android SDK and NDK, and adb. List anything missing and how to
  install it; ask before installing system software.
- Initialize git. Commit after each milestone.
- Generate small test clips with desktop ffmpeg (burn in the frame number so cuts can be checked by
  eye): H.264 and HEVC in each supported container, with and without B-frames, variable frame rate,
  rotated, no audio, two audio tracks, mismatched resolution, open GOP, 10-bit HDR, Xvid AVI, MPEG-2 TS
  with a non-zero start time.
- Unit tests for snapping and range math. Instrumented tests on a real device for every feature:
  - Feature 1: hash the compressed video packets of the output and match them against the
    source packets (normalize bitstream format). This proves nothing was re-encoded.
  - Feature 2: first and last frames and the frame count match the selection.
  - Feature 3: the inserted clip starts on the chosen frame and the total duration is correct.
  - Feature 4: the saved frame is the requested frame number at source resolution and bit depth.
  - Every output: decodes start to finish with no errors, and audio stays in sync.
- A real phone is required for codec behavior; an emulator result does not count. If none is
  connected, finish what you can, then say exactly which tests were not run.
- Deliver a debug APK, its path, install steps, and a short README listing known limitations.

## Milestones (finish and verify each before the next)

1. FFmpeg build script and native libraries; a JNI call that reports the version loads on the phone.
2. Open a video, probe, frame index, frame and keyframe stepping, playback.
3. Lossless trim.
4. Frame grab.
5. Frame-exact trim.
6. Insert with re-encode.
7. Background export, error messages, APK.

Report honestly. If something does not work on the device, say so and show the error. Do not mark a
feature done because it compiles.
