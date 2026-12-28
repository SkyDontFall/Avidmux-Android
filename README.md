# AvidmuxPort

A small video editor for Android that copies wherever it can and re-encodes only when you ask for it.

- **Edit on a timeline.** Mark a range, then cut, copy, paste, delete or keep it. Append or insert other videos and move parts around. Undo, redo and reset are there, and the preview plays the edit.
- **Export without re-encoding.** Any number of parts, from one video or several, are copied packet by packet. Cuts can only fall on certain keyframes, and the app shows every cut that would move before you export. Videos whose pictures do not fit together are refused with the reason. If only the sound differs, the picture is still copied and the sound converted.
- **Export to the exact frame.** Re-encodes the picture. Edits with transitions, layers or mixed sound are always re-encoded. The sound is converted to AAC, or kept as it is where that is possible.
- **Choose the encoder.** The phone's own encoders are fast. x264, x265, SVT-AV1 and libvpx (VP9) are in the app as well; they are slower and make better pictures from the same number of bits. Set the quality, a bitrate or how large the file may get, the size of the picture, the speed and the distance of keyframes, and keep your settings for every video.
- **Save battery.** The phone's own decoder can read the video while it is re-encoded. That needed 44 to 78 % less energy on the two phones that were measured, and gives exactly the same pictures: the app compares some of them first, and stops without a file if the decoder fails. Software does it unless you choose this.
- **Compare.** After such an export, look at the original and the new file at the same frame, with a line to drag between them.
- **Audio tracks.** Keep, remove, reorder or duplicate them, set languages and the default track, and add audio files (MP3, AAC, M4A, FLAC, WAV, OGG, Opus, AC3, MKA or the sound of another video). Each track can be moved in time, made louder or quieter, normalized, resampled, mixed or remapped, and it is copied or converted to AAC, MP3, Opus, FLAC, AC3 or PCM, whichever the file type can hold. Playing the edit lets you hear all of that.
- **Save only the sound** of the edit or the marked part, without re-encoding where a file type fits.
- **Subtitles and chapters.** Text subtitles of the video, and SRT and ASS files that you add, follow the cuts and become tracks that viewers can turn off. Chapters are named markers in the edit and can be saved as chapters again.
- **What the video tells about you.** The export shows the place, date, title and other facts that the original file has, and you choose what the new file keeps. The place is left out unless you turn it on. "About this video" shows everything that the app knows about a file.
- **Turn or reshape the picture** without re-encoding, where the file type can store that (MP4, MOV and MKV).
- **Change the picture.** Turn, flip, straighten, crop by hand, remove black borders, resize, add borders, zoom, fade, change the frame rate and deinterlace. Change the colors or load a `.cube` LUT, sharpen, remove noise, stabilize, and turn HDR into normal video. Effects belong to a part of the edit, can have a time range, and can be copied to other parts. One tap shows the picture without them. They need a re-encoding export.
- **Draw and write on the picture.** Text, subtitles burned into the picture, pictures on top, arrows, boxes and freehand lines, and areas that are blurred, pixelated or filled, which can follow something that moves.
- **Transitions and layers.** Crossfade, wipe, slide or zoom between two parts of the edit, which makes the edit shorter by the length of the transition. Layers of video, pictures, text, GIF, APNG or animated WebP lie above the main video, each with its own time, place, size, turn, crop, opacity, blend (Multiply, Screen, Overlay), mask (rectangle, circle or vignette), key color and movement with easing. Split screen places up to four layers side by side or one above the other, with borders you can drag.
- **Change time and sound.** Speed from 0.25 to 4, speed ramps, reverse, freeze frames and a search for scene changes. Compression, bass, middle and treble, pitch, fades, a volume curve and the removal of silent parts.
- **Mixed sound.** Several sounds play at once and are mixed without clipping; the export says how much its loudest part was turned down. Ducking lowers the music while someone speaks, with its depth, attack and release. Beat markers and tempo help to cut to the music. Two recordings can be lined up by their sound, with how sure the match is and the drift. Voice recording plays the edit and records a WAV file; the app asks for the microphone only when you press "Record voice".
- **Find your way.** Step by frame, keyframe or cut, jump by seconds, go to a time, or search for black frames.
- **Save frames.** The current frame, or every frame of a range of up to 300, as PNG at the video's own size and bit depth, or as 8-bit JPEG.
- **GIF, animated WebP and contact sheets.** Save a short part as an image that plays by itself, with the size, frame rate and number of repeats that you want; the app says how large the file will be. A contact sheet shows up to 200 exact frames in one picture, with their times.
- **Image sequences.** Pick a folder, and the app lists the numbered PNG, JPEG, WebP, BMP and TIFF pictures in it as series, shows missing numbers and turns one into a video at the frame rate you type.
- **Projects.** Save an edit and open it later. The app also keeps the current edit, in case it is stopped or crashes. An edit with transitions, layers, mixed sound or beats is saved as project version 5, which version 0.5.0 cannot open.

It opens MP4, MOV, MKV, MPEG-TS, AVI, FLV, WMV, MPG, VOB and MXF files with H.264, HEVC, VP9, AV1 and many older kinds of video and saves MP4, MKV, MOV, TS, MPG, FLV and raw H.264 or HEVC. [docs/formats.md](docs/formats.md) says what fits where. Videos go to `Movies/AvidmuxPort`, pictures to `Pictures/AvidmuxPort`, audio files to `Music/AvidmuxPort`, raw streams to `Download/AvidmuxPort`. Exports continue when you leave the app or turn the screen off. Other apps can hand over videos with "Open with" and Share. The app has its own list of the videos on the phone; Android asks you before the app may see any of them, and everything else works without it. The app has no network access.

The idea of choosing between copying and re-encoding comes from [Avidemux](https://avidemux.org). No Avidemux code is used.

**Status:** version 0.5.0 (Phases 1 to 5) is built and tested on one phone with Android 16. Phase 6 (transitions, layers and mixed sound) is built and tested on the desktop; its checks on the phone are still open. [docs/phase-6-checks.md](docs/phase-6-checks.md) lists them, [docs/phase-5-checks.md](docs/phase-5-checks.md) has the results of Phase 5, and [ROADMAP.md](ROADMAP.md) shows what comes next.

## Install

Needs an arm64 phone or tablet with Android 10 or newer.

From version 0.4.0 on, each [release](https://github.com/SkyDontFall/Avidmux-Android/releases) has two APKs of the same app, with the same signature. Take `AvidmuxPort-X.apk`. The one with `debug` in its name also has the parts for debugging: it is larger and slower. Each can be installed over the other, and the app keeps its data.

1. Copy the APK to the phone and open it, or run `adb install -r` with its name.
2. Allow installing from that source when Android asks. Play Protect may warn about an unknown app.
3. Allow notifications at the first export to see progress outside the app.

Versions 0.1 to 0.3 had another ID (`app.avidmuxport`; now it is `app.reelseam`), so Android installs version 0.4.0 as a new app beside them, without their current edit and list of recent files. To move an edit, save it as a project in the old version and open the project in the new one, which may ask you to locate the videos. Then uninstall the old version.

## Known limitations

- Tested on one phone so far, with Android 16. Earlier versions and the phone's decoder were also tested on two phones with Android 17. It cannot play MPEG-2, but edits and exports it. Encoders and decoders differ between phones.
- In H.264 and HEVC, a part can follow another without re-encoding only at a keyframe after which nothing refers back to earlier frames (IDR). Files with open groups of pictures may have few or none, so that only an exact export can cut them.
- Joining videos that were encoded with different settings stores those settings inside the stream. Some players may not handle that at the cuts. The app warns about it. H.264 joins in MP4 are labelled `avc1`, because Android does not read `avc3`.
- Playing an edit is close, but not exact at the cuts. The still picture shows exactly which frame it is.
- Videos that other apps share can often be read only for a while. The app says so when you save a project; you may have to locate them when you open it again.
- A project holds references to videos, not the videos themselves. If one was moved or changed, the app asks you to locate the original.
- Exact cuts that re-encode only a few frames ("smart cut") are not included; see [docs/smart-cut.md](docs/smart-cut.md).
- 10-bit and HDR video stays 10-bit with x265, SVT-AV1 and libvpx, and with those of the phone's encoders that support it. If the chosen one does not, the app says so and asks first. The automatic choice makes 8-bit video from 10-bit H.264. 12-bit becomes 10-bit, and 4:2:2 or 4:4:4 color becomes 4:2:0. The app warns about each of these.
- Mixing HDR and normal video in an exact export gives wrong colors in the parts that differ from the main video. The app warns about it.
- Dolby Vision and HDR10+ data is lost when re-encoding. Only the plain HDR10 or HLG picture remains.
- The phone's encoders accept typically up to 4K, and the automatic bitrate is at most 100 Mbit/s. The encoders in the app take any size, but need much time and memory for 4K.
- The phone's decoder is used only for H.264, HEVC, VP9, AV1, MPEG-2 and MPEG-4 with 8 or 10 bits and 4:2:0 color, and only where the phone has a chip for it. The app says why it cannot be used.
- Converted sound has up to 6 channels; more are mixed down to stereo.
- Copied sound consists of whole packets, so at a cut it can be off by up to one packet, always less than 50 ms. Converted sound is exact.
- Moving a copied track can leave a part without sound at a cut. Players may skip such a hole, so the app converts the track and says so.
- An added audio file starts with the edited video and is not cut with it. When a lossless export moves its first cut to a keyframe, the file stays in step with the picture.
- AAC (`.aac`), AC3 and E-AC3 files without a container cannot say how much silence their encoder put in front. Their sound is late by that much: 21 ms for AAC, 5 ms for AC3. A track converted to AC3 starts with a fade of 5 ms.
- Android's own reader, on which many galleries and players depend, does not find everything in every file type: nothing in FLV files, no HEVC in TS files, no AC3 in MKV files, and more. The app says so before the export. For converted sound, it offers only what Android finds, except in FLV files.
- Android's own reader leaves out the last frame of every TS file, or one shortly before it, and it ignores in MKV files that a picture is turned. Other players do not have these problems.
- MPG files can only be made from MPEG-1 and MPEG-2 video, without re-encoding.
- FLV files hold one audio track. TS, MPG and FLV files and raw streams cannot say that a picture is turned, so only re-encoding helps there; it turns the picture itself.
- Android's own reader cannot open AC3 and E-AC3 files (`.ac3`, `.eac3`), so apps that rely on it cannot play them. The app warns before saving one.
- Many phones cannot decode AC3. The app warns if this one cannot.
- One track is heard at a time while playing. Tracks cannot be mixed together.
- Subtitles that are pictures (DVD, Blu-ray, DVB), data tracks, attached files and extra video tracks are not exported. The export names them.
- Subtitles and chapters need MP4, MOV or MKV files. Only MKV keeps the places, fonts and effects of ASS subtitles. The app does not show subtitle tracks over the picture; subtitles burned into the picture are seen in the still picture.
- Long videos need more memory, because the app keeps a list of all frames: about 20 MB more for each hour at 25 frames a second. A video of 10 hours needed about 200 MB more than one of 6 seconds.
- Android removes the place from MP4 videos before this app can read them, both from its own list and with "From files" (seen with Android 16). The app then does not show a place, and exports have none. The original file still has it. The place in MKV files is shown.
- A lossless copy keeps the compressed picture as it is. If a camera hides facts such as the place in the picture itself, they stay there; only re-encoding removes them.
- Files whose timestamps jump backwards by more than a second, such as joined recordings, are refused.
- Some H.264 keyframes cannot start a lossless cut because later frames need earlier ones. The app then uses the previous keyframe that can.
- If the phone cannot play a format (often MPEG-2), stepping, trimming and exporting still work with still pictures.
- Image sequences can be stepped through and edited, but played only after the export.
- HDR previews and pictures may look flat in apps that ignore color information.
- Android 15 and newer stop background exports after 6 hours a day.
- Playing an edit does not show every effect: not text, drawings, pictures on top, hidden areas, burned-in subtitles, LUTs, sharpening, denoising, deinterlacing, the stabilizer, colored or blurred borders, or the HDR conversion. The app names them under the picture, and the still picture is exact. A reversed part keeps its first picture while playing.
- Playing shows transitions and layers. Up to four videos play at once in 1080p and two in 4K; the others stand still, with a note above the picture. A layer that goes backwards shows its first picture, and turned layers have hard edges. If the phone cannot keep up, playing lowers its quality and says so. Playing does not show HDR brightness exactly.
- An area that follows something can lose it, for example behind another object. The app then stops the path there and says where.
- Burned-in text uses one font (Noto Sans). Letters that it does not have, such as Chinese, are not shown correctly.
- The stabilizer first examines the part, and makes the picture a little larger. On the test phone it took 21 ms for each 1080p frame to examine and 53 ms more for each frame to export.
- HDR video of Dolby Vision profile 5 cannot be turned into normal video.
- Lining up two recordings listens to the first 30 minutes of each. It names the drift but does not correct it. Ducking goes down to -40 dB at most, and what the speech search misses is not ducked.
- A voice recording that no edit uses any more stays in the app's storage until the app's data is cleared.

## Build

Needs JDK 21, the Android SDK with NDK 30.0.16248370 and CMake 4.1.2.

1. Build FFmpeg first; see [engine/ffmpeg/README.md](engine/ffmpeg/README.md).
2. `./gradlew :app:assembleDebug`
3. The APK is `app/build/outputs/apk/debug/app-debug.apk`.

`python tools/release.py` explains how both APKs of a release are built, signed and checked. Both are the app `app.reelseam`, signed with the same key, which is not in this project. The APKs that Gradle makes have your computer's debug key instead, so Android normally refuses them as an update of a release.

`engine/` holds the native code and has no user interface. `app/` is the Compose interface.

## Test

The desktop tests need g++, pkg-config and the development files of FFmpeg, libass and vid.stab (in the UCRT64 shell of MSYS2:
`pacman -S mingw-w64-ucrt-x86_64-{gcc,pkgconf,ffmpeg,libass,vid.stab}`).

    python testclips/make.py --ffmpeg /path/to/ffmpeg     # makes the clips; --check only looks for missing and old ones
    ./gradlew :engine:testDebugUnitTest --rerun           # edits, undo, snapping, project files
    engine/src/hostTest/run.sh copy_test                  # desktop; also index_test, grab_test, reencode_test, join_test, pair_test, black_test, sound_test, sample_test, images_test, output_test, extras_test, animation_test, encoder_test, decoder_test, effects_test, follow_test, steady_test, transition_test, hdr_test, scene_test, layer_test
    engine/src/hostTest/run.sh library                    # the engine for the next line, which runs the whole app on the desktop
    ./gradlew :app:testDebugUnitTest --rerun -PrequireHostTests
    ./gradlew :engine:installDebugAndroidTest :app:installDebug :app:installDebugAndroidTest -PcheckId
    testclips/push.sh                                     # copies the clips to the phone
    python testclips/phone_tests.py                       # builds and installs again if needed, runs both test apps, checks that every test ran and passed
    python testclips/phone_tests.py --only ExportTest     # the same for the named classes or tests (Class#test), with commas between them
    python testclips/shipping_tests.py                    # uses a copy of the shipping APK through its screen, as R8 may remove too much from it

The app's phone tests use a copy of the app, `app.reelseam.check`, which `-PcheckId` makes. It is named "AvidmuxPort test copy" and has an icon in another color. So the tests touch neither the installed app nor its edits. `shipping_tests.py` removes the copy at the end, with its clips; run `push.sh` again before the next `phone_tests.py`.

`SmartCutTest` is an experiment, and a failure there does not concern the app. That is why `phone_tests.py` leaves it out. To run it alone:

    adb shell am instrument -w -e class app.avidmuxport.engine.SmartCutTest app.avidmuxport.engine.test/androidx.test.runner.AndroidJUnitRunner

`ReencodeTest` asks Android whether the phone's HEVC encoder takes 10-bit video, and expects either 10-bit exports or the warning and 8 bits.
`HardwareDecodingTest` compares the phone's decoder with software for each kind of clip that the phone has a chip for, and prints which those are.

These commands alone do not prove that a phase works, as they can run with old clips, an old library or an old app. "Test inputs" and "What counts as a pass" in the archived [phase check](docs/archive/phase-check.md) say how to avoid that. `smart_test` on the desktop is part of the same experiment as `SmartCutTest`.

Without `-PrequireHostTests`, the app's desktop tests are skipped if the clips or the engine library are missing. With it they fail, also if one is older than its source.

A test cannot stop its own process. To check that by hand: make an edit, press Home, run `adb shell am kill app.reelseam`, and open the app from the recent apps. The edit must be back.

[docs/phase-6-checks.md](docs/phase-6-checks.md), [docs/phase-5-checks.md](docs/phase-5-checks.md), [docs/archive/phase-4-checks.md](docs/archive/phase-4-checks.md), [docs/archive/phase-3-checks.md](docs/archive/phase-3-checks.md) and [docs/archive/phase-2-checks.md](docs/archive/phase-2-checks.md) say which test covers which requirement. [BUGS.md](BUGS.md) lists the bugs found so far, and [BUGS_FIXED.md](BUGS_FIXED.md) has the details of the fixed ones.

## License

GPL-3.0-or-later, see [LICENSE](LICENSE). Third-party software is listed in [NOTICE.md](NOTICE.md). The app shows all license texts and where to get the source code under the information button.
