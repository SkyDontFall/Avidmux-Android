# AvidmuxPort

A small video editor for Android with four features:

1. **Lossless trim.** Cuts without re-encoding. Cuts can only fall on keyframes, and the app shows the real start and end before you export.
2. **Frame-exact trim.** Keeps exactly the frames you chose. Re-encodes.
3. **Insert a clip.** Puts a second video in front of any frame, or after the end. Re-encodes.
4. **Frame grab.** Saves the current frame, or every frame of a range of up to 300, as PNG at the video's own size and bit depth, or as 8-bit JPEG.

It opens MP4, MOV, MKV, MPEG-TS and AVI files with H.264, HEVC, MPEG-2, MPEG-4 Part 2, VP9 or AV1 video, and saves MP4 or MKV. Videos go to `Movies/AvidmuxPort`, pictures to `Pictures/AvidmuxPort`. Exports continue when you leave the app or turn the screen off. The app has no network access.

The idea of choosing between copying and re-encoding comes from [Avidemux](https://avidemux.org). No Avidemux code is used.

## Install

Needs an arm64 phone or tablet with Android 10 or newer.

1. Copy `app-debug.apk` to the phone and open it, or run `adb install -r app-debug.apk`.
2. Allow installing from that source when Android asks. Play Protect may warn about an unknown debug app.
3. Allow notifications at the first export to see progress outside the app.

## Known limitations

- 10-bit and HDR video stays 10-bit only if the phone's HEVC encoder supports it. If not, the app says so and asks first. 10-bit H.264 always becomes 8-bit, 12-bit becomes 10-bit, and 4:2:2 or 4:4:4 color becomes 4:2:0. The app warns about each of these.
- Mixing HDR and normal video gives wrong colors in the inserted clip. The app warns about it.
- Dolby Vision and HDR10+ data is lost when re-encoding. Only the plain HDR10 or HLG picture remains.
- Re-encoding is limited to what the phone's encoder accepts, typically up to 4K and at most 100 Mbit/s.
- Re-encoded sound is AAC with up to 6 channels; more channels are mixed down to stereo.
- Subtitles, chapters, attachments and extra video tracks are not exported.
- Files whose timestamps jump backwards by more than a second, such as joined recordings, are refused.
- Some H.264 keyframes cannot start a lossless cut because later frames need earlier ones. The app then uses the previous keyframe that can.
- If the phone cannot play a format (often MPEG-2), stepping, trimming and exporting still work with still pictures.
- HDR previews and pictures may look flat in apps that ignore color information.
- Android 15 and newer stop background exports after 6 hours a day.

## Build

Needs JDK 21, the Android SDK with NDK 30.0.16248370 and CMake 4.1.2.

1. Build FFmpeg first; see [engine/ffmpeg/README.md](engine/ffmpeg/README.md).
2. `./gradlew :app:assembleDebug`
3. The APK is `app/build/outputs/apk/debug/app-debug.apk`.

`engine/` holds the native code and has no user interface. `app/` is the Compose interface.

## Test

    python testclips/make.py --ffmpeg /path/to/ffmpeg     # makes the clips
    ./gradlew :engine:testDebugUnitTest                   # range and snapping rules
    engine/src/hostTest/run.sh copy_test                  # desktop; also index_test, grab_test, reencode_test, join_test
    engine/src/hostTest/run.sh library                    # the engine for the next line, which runs the whole app on the desktop
    ./gradlew :app:testDebugUnitTest
    ./gradlew :engine:installDebugAndroidTest :app:installDebug :app:installDebugAndroidTest
    testclips/push.sh                                     # copies the clips to the phone
    adb shell am instrument -w app.avidmuxport.engine.test/androidx.test.runner.AndroidJUnitRunner
    adb shell am instrument -w app.avidmuxport.test/androidx.test.runner.AndroidJUnitRunner

`ReencodeTest` expects a phone whose HEVC encoder takes 10-bit video. On Windows, if your user folder has a space in its name, add `-Dmaven.repo.local=` with a path without spaces to the app's desktop tests.

## License

GPL-3.0-or-later, see [LICENSE](LICENSE). Third-party software is listed in [NOTICE.md](NOTICE.md). The app shows all license texts and where to get the source code under the information button.
