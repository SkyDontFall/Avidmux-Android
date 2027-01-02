# Design decisions

Written by the [design check](archive/design-check.md).

## 1. State

- **Date:** 24 December 2026
- **Phase:** 4, version 0.4.0
- **Last commit examined:** `06df435`
- **Review:** complete. It read every file in the scope again, as 172 of 210 had changed since `eda1aea`.
- **Start of the improvement:** `a3d5cd9`
- **Improvement:** complete on 25 December 2026. The user was asked about every proposed change and every open question. 45 and 57 were chosen and are done. 20 and 31 were measured on two phones and stay as they are.
- **Last commit that changed code:** `3a25acd`. All tests that need no phone passed on it, see part 5.
- **Phone results from before this commit no longer count,** as Kotlin code in the app changed. [phase-4-checks.md](archive/phase-4-checks.md) says so too, and all phone tests ran again on later commits. From 26 December 2026 until it was archived a day later, the phase check ran only the tests that a change can affect ([What to test](archive/phase-check.md#what-to-test)).

The review has 60 decisions: 58 `keep`, 2 `change`, 0 `measure first`, 0 `removed`.
Of the 42 decisions of Phase 3, none is gone. Those whose text says more or something else now are 2, 3, 4, 6, 7, 8, 11, 13, 17 to 20, 24, 26, 28 to 31, 33, 35, 38 and 40 to 42.
Decisions 43 to 60 are new. The check of Phase 3, with all its measurements, is in this file at commit `b6f7ce0`.

## 2. Decisions

| # | Decision | Location | Verdict | Outcome | Notes |
|---|---|---|---|---|---|
| 1 | The engine is C++ over the FFmpeg libraries, behind JNI | `jni.cpp`, `common.h` and others | `keep` |  |  |
| 2 | FFmpeg and all codec libraries come from one pinned script, with four patches | `build.sh`, `0001-mediacodecenc-input-layout.patch` and others | `keep` |  | The hashes that Phase 3 asked for are there now. |
| 3 | FFmpeg's own filters make the colors of GIF files | `animation.cpp`, `animation.h` and others | `keep` |  | The old text, "nothing uses it", is no longer true. |
| 4 | The C++ code is compiled with optimization, in the debug APK too | `build.gradle.kts`, `CMakeLists.txt` and others | `keep` |  | Changed in Phase 3, `7d9ee57`. |
| 5 | Kotlin holds a number for each open file, and work in progress shares ownership of it | `jni.cpp`, `source.h` and others | `keep` |  |  |
| 6 | An edit crosses JNI as flat arrays, and file information comes back as JSON | `jni.cpp`, `Edit.kt` and others | `keep` |  |  |
| 7 | Opening reads the whole file and inspects every video packet | `source.cpp`, `source.h` and others | `keep` |  |  |
| 8 | A read that fails stops the work, but a file that is cut off or damaged stays usable | `source.cpp`, `source.h` and others | `keep` |  | Changed in Phase 3, `e48829f`. |
| 9 | A lossless export cuts only at clean places and keeps parameter sets inside the stream | `remux.cpp`, `remux.h` and others | `keep` |  |  |
| 10 | Copied sound is lined up with the picture again at every cut | `soundwrite.cpp`, `sound.cpp` and others | `keep` |  |  |
| 11 | The engine reads and writes through file descriptors, and moves the MP4 index to the front itself | `fd_io.cpp`, `fd_io.h` and others | `keep` |  |  |
| 12 | One place turns cuts, shifts and added files into times | `sound.cpp`, `sound.h` and others | `keep` |  |  |
| 13 | The preview, the search for the peak and every conversion read the same finished sound | `audio.cpp`, `audio.h` and others | `keep` |  |  |
| 14 | Picture and sound are planned separately, and both exporters drive the same sound writers | `soundwrite.cpp`, `soundwrite.h` and others | `keep` |  |  |
| 15 | An added audio file is read once in full to note its real times | `sound.cpp`, `sound.h` and others | `keep` |  |  |
| 16 | Cut FLAC sound is numbered anew by our own code | `flac.cpp`, `flac.h` and others | `keep` |  |  |
| 17 | The engine alone says which file type fits copied sound | `soundwrite.cpp`, `soundwrite.h` and others | `keep` |  | Changed in Phase 3, `a1caae2`. For other small rules that exist twice, see 60. |
| 18 | What the user sees is decoded in software; only exports can use the phone's decoder, if the user wants | `decoder.cpp`, `decoder.h` and others | `keep` |  | The choice for exports is new. See also 50 and 51. |
| 19 | The phone's encoder is the automatic choice for re-encoding, and only it gets a constant bitrate of 1.3 times the source | `reencode.cpp`, `reencode.h` and others | `keep` |  | x264 and x265, the alternative of Phase 3, are now a choice of the user. |
| 20 | Re-encoding does its steps one after the other on one thread | `reencode.cpp`, `render.cpp` and others | `keep` |  | It was `measure first`. Measured on two phones on 25 December 2026, see there. |
| 21 | Our own code writes the pixels of PNG pictures from deep video, and the HDR information | `grab.cpp`, `grab.h` and others | `keep` |  |  |
| 22 | Timeline, draft and undo steps never change; every operation returns a new one | `Timeline.kt`, `Draft.kt` | `keep` |  |  |
| 23 | Until the user changes the audio, there is no list of tracks, and one older choice counts instead | `Draft.kt`, `Edit.kt` and others | `keep` |  |  |
| 24 | Projects are JSON files with a version number, and refer to files | `Project.kt`, `ProjectStore.kt` and others | `keep` |  |  |
| 25 | The shift of a track is kept in whole milliseconds | `Sound.kt`, `Project.kt` and others | `keep` |  |  |
| 26 | The app offers only the sound formats that Android's own reader finds in each file type | `Edit.kt`, `Sound.kt` and others | `keep` |  |  |
| 27 | Sound can be saved as AC3 and E-AC3 files, with a warning | `Edit.kt`, `SoundSheet.kt` and others | `keep` |  |  |
| 28 | The engine holds a few functions that only tests use | `Edit.kt`, `FrameIndex.kt` and others | `keep` |  |  |
| 29 | One view model holds one state that never changes | `EditorViewModel.kt`, `EditorScreen.kt` and others | `keep` |  |  |
| 30 | ExoPlayer plays one item per segment; its sound is a WAV file that does not exist | `EditPlayer.kt`, `PlayedSound.kt` | `keep` |  |  |
| 31 | Still pictures come from one thread, with at most two decoders and a store of decoded frames | `Stills.kt`, `EditorViewModel.kt` and others | `keep` |  | It was `measure first`. Measured on two phones on 25 December 2026, see there and 57. |
| 32 | Exports run apart from the screens, one at a time, with a foreground service | `ExportManager.kt`, `ExportService.kt` and others | `keep` |  |  |
| 33 | Results are written as hidden files in the shared storage, and left-over ones are deleted at the start | `ExportManager.kt`, `App.kt` | `keep` |  | Phase 7 plans to continue after a restart. It has to order this clean-up after that; it does not have to undo it. |
| 34 | The edit is kept in a session file shortly after each change | `ProjectStore.kt`, `EditorViewModel.kt` | `keep` |  |  |
| 35 | The app takes lasting permission to read chosen files and never gives it back | `Videos.kt`, `ProjectStore.kt` and others | `keep` |  |  |
| 36 | The activity handles turning by itself | `AndroidManifest.xml`, `MainActivity.kt` and others | `keep` |  |  |
| 37 | The diagnostic log never holds names, and nothing is sent | `DiagnosticLog.kt`, `AboutScreen.kt` | `keep` |  |  |
| 38 | Each version has a debug APK and a small shipping APK, which are the same app | `build.gradle.kts`, `build.gradle.kts` and others | `keep` |  | Was "a debug build only" in Phase 3. |
| 39 | Versions of all libraries are fixed in one list, and no library wires the parts together | `libs.versions.toml`, `gradle.properties` and others | `keep` |  |  |
| 40 | Desktop tests use the same engine code, with FFmpeg in place of the phone's encoder and decoder | `run.sh`, `animation_test.cpp` and others | `keep` |  |  |
| 41 | A script runs the phone tests and proves which tests ran on which build | `phone_tests.py`, `shipping_tests.py` and others | `keep` |  |  |
| 42 | Test clips are made by a script, with the frame number in each picture and a beep each second | `make.py`, `barcode.h` and others | `keep` |  |  |
| 43 | A folder of numbered pictures is read as if it were one MOV file | `images.cpp`, `images.h` and others | `keep` |  |  |
| 44 | Subtitles made of text are read completely when a video opens, and the engine writes them anew for each cut | `subtitles.cpp`, `subtitles.h` and others | `keep` |  |  |
| 45 | The text of added subtitle files is kept in the project, and a project has a largest size | `ProjectStore.kt`, `Project.kt` and others | `change` | done | Commit `3a25acd`. It was also a bug, 27. |
| 46 | A new file says nothing about the original unless the app knows the kind of fact, and the place is left out by default | `Details.kt`, `Edit.kt` and others | `keep` |  |  |
| 47 | The app also offers file types in which Android's own reader does not find everything, and says so before | `Container.kt`, `Edit.kt` and others | `keep` |  |  |
| 48 | Four encoders in the app stand beside the phone's, and two of them always look at the whole video first if there is a bitrate | `encoder.cpp`, `encoder.h` and others | `keep` |  |  |
| 49 | A file of a chosen size is made by trying again with fewer bits, at most three times | `FileSize.kt`, `ExportManager.kt` and others | `keep` |  |  |
| 50 | Before an export with the phone's decoder, the app compares some frames with software, and a wrong decoder is not used again | `decoder.cpp`, `decoder.h` and others | `keep` |  |  |
| 51 | A picture that keeps its size, bits and colors goes from the decoder to the encoder without a copy | `reencode.cpp`, `decoder.cpp` and others | `keep` |  |  |
| 52 | The engine writes GIF and WebP files and tells their size beforehand from a few frames | `animation.cpp`, `animation.h` and others | `keep` |  |  |
| 53 | Small pictures and the waveform are made for the visible part only, on a slow thread of their own, and kept in at most 64 MB of files | `TimelineArt.kt`, `ArtCache.kt` and others | `keep` |  |  |
| 54 | Markers are points between frames, and markers with a name are the chapters of the file | `Draft.kt`, `Timeline.kt` and others | `keep` |  |  |
| 55 | The app has its own list of the videos on the phone, beside the pickers of Android | `MediaPicker.kt`, `AndroidManifest.xml` and others | `keep` |  |  |
| 56 | What the user chooses for the app is in its settings, and what belongs to one edit is in the edit | `Settings.kt`, `Draft.kt` and others | `keep` |  |  |
| 57 | Comparing an export with its original uses a second store of still pictures, and both decoders close with the comparison | `Comparison.kt`, `CompareScreen.kt` and others | `change` | done | Commit `7c3ad03`. |
| 58 | The app asks before it starts an encoder that needs more memory than is free | `VideoSettings.kt`, `EncoderSettings.kt` and others | `keep` |  |  |
| 59 | Messages and panels lie over the controls and never change the place or size of the picture | `Messages.kt`, `GoToPanel.kt` and others | `keep` |  |  |
| 60 | A few small rules exist in C++ and in Kotlin | `output.h`, `encoder.h` and others | `keep` |  |  |

## 3. Each decision

### 1. The engine is C++ over the FFmpeg libraries, behind JNI

- **Files:** `engine/src/main/cpp/jni.cpp`, `engine/src/main/cpp/common.h`, `engine/src/main/cpp/CMakeLists.txt`, `engine/src/main/java/app/reelseam/engine/Native.kt`
- **Reason, and whether it holds:** `BUILD_PROMPT.md`, "Stack", requires it: "FFmpeg libraries through a small C/C++ JNI layer. Never run an ffmpeg binary." Frame-exact work needs single packets and frames. Still necessary.
- **Strongest alternative:** Android's own `MediaExtractor`, `MediaCodec` and `MediaMuxer`. Gain: a much smaller app and no native build. Cost: fewer file types, and results that differ between phones.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Android's reader does not find `avc3` video (bug 6), AC3 in MKV (bug 8), AC3 files (bug 9) or anything in FLV files. FFmpeg handles all of them.

### 2. FFmpeg and all codec libraries come from one pinned script, with four patches

- **Files:** `engine/ffmpeg/build.sh`, `engine/ffmpeg/patches/0001-mediacodecenc-input-layout.patch`, `engine/ffmpeg/patches/0002-mediacodec-av1-ten-bits.patch`, `engine/ffmpeg/patches/0003-mediacodecenc-keep-keyframes.patch`, `engine/ffmpeg/patches/0004-mediacodecdec-ten-bits.patch`, `testclips/phone_tests.py`
- **Reason, and whether it holds:** The brief requires official sources, pinned versions, checksums and a check that each component is present. Each patch corrects how FFmpeg uses the encoders and decoders of phones: shifted colors (0001), AV1 with 10 bits (0002), one keyframe for a whole video (0003, bug 24), and 8 bits for video with 10 (0004). The script also changes one line of x265's build file, so that x265 asks Android what the processor can do, and stops if that did not work. Phase 4 added x264, x265, SVT-AV1, libvpx (only its VP9 encoder) and libwebp.
- **Strongest alternative:** A ready-made FFmpeg package. Gain: no build of our own. Cost: no control of components, license and patches, and the brief rules it out.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `build.sh` fails if a component is missing. `BUILD_INFO.txt` has the SHA-256 of the script, the patches and the libraries, and `phone_tests.py` compares them. A second build gave the same six libraries byte for byte. All libraries take 24.5 MB; the brief allows 25.

### 3. FFmpeg's own filters make the colors of GIF files

- **Files:** `engine/src/main/cpp/animation.cpp`, `engine/src/main/cpp/animation.h`, `engine/ffmpeg/build.sh`, `engine/src/main/cpp/CMakeLists.txt`
- **Reason, and whether it holds:** In Phase 3, libavfilter was in the app without a use. Now `palettegen` and `paletteuse` choose the 256 colors of a GIF file. Phase 5 needs the library for video filters. So the reason is stronger than before.
- **Strongest alternative:** Our own code that chooses the colors. Gain: libavfilter could wait until Phase 5. Cost: code that FFmpeg already has, and probably worse colors.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `Filter` in `animation.cpp` is the only place that uses the library. `animation_test` reads each GIF again and compares the numbers in its pictures.

### 4. The C++ code is compiled with optimization, in the debug APK too

- **Files:** `engine/build.gradle.kts`, `engine/src/main/cpp/CMakeLists.txt`, `engine/src/hostTest/run.sh`
- **Reason, and whether it holds:** Without this setting, the debug build got none of the `-O` options, and the user waited longer.
- **Strongest alternative:** The usual debug build. Gain: a debugger follows the C++ code exactly. Cost: the times below.
- **Verdict:** `keep`
- **What happened:** Done in Phase 3 in `7d9ee57`. Nothing changed since.
- **Evidence:** Measured on the phone in Phase 3, 7 counted runs each way: 28 to 72 % less time for four of six jobs, not proven for the other two. All runs are in this file at commit `b6f7ce0`.

### 5. Kotlin holds a number for each open file, and work in progress shares ownership of it

- **Files:** `engine/src/main/cpp/jni.cpp`, `engine/src/main/cpp/source.h`, `engine/src/main/java/app/reelseam/engine/Native.kt`, `engine/src/main/java/app/reelseam/engine/VideoSource.kt`, `engine/src/main/cpp/images.h`, `engine/src/main/java/app/reelseam/engine/Images.kt`
- **Reason, and whether it holds:** Closing a video during a search crashed the app (bug 1). Now the memory stays until the last work with it is done.
- **Strongest alternative:** A lock that makes closing wait for the work. Gain: no table of handles. Cost: closing blocks, on the main thread too.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Bug 1 and its tests `aSearchOutlivesItsVideo` and `anotherVideoDuringASearch`.

### 6. An edit crosses JNI as flat arrays, and file information comes back as JSON

- **Files:** `engine/src/main/cpp/jni.cpp`, `engine/src/main/java/app/reelseam/engine/Edit.kt`, `engine/src/main/java/app/reelseam/engine/Native.kt`, `engine/src/main/java/app/reelseam/engine/Sound.kt`, `engine/src/main/java/app/reelseam/engine/VideoSource.kt`, `engine/src/main/java/app/reelseam/engine/VideoSettings.kt`, `engine/src/hostTest/jni/host_jni.cpp`
- **Reason, and whether it holds:** One call needs no look-up of Kotlin classes and fields from C++, so names on the Kotlin side can change freely. Phase 4 made the arrays longer: `exportReencode` has 25 parameters now, and `VideoSettings` crosses as 8 numbers. Checked again because of that.
- **Strongest alternative:** Pass Kotlin objects and read their fields through JNI, or pass one JSON text. Gain: names instead of a fixed order. Cost: look-ups by name that fail only at run time, or a JSON reader in C++, which the engine does not have.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Each order is still written in two places only: `Edit.flat` and `tracksFrom`, `Edit.flat` and `extrasFrom`, `VideoSettings.toNative` and `encodingFrom`. The desktop tests of `app/` go through the same functions, and `EncoderTest.theFileIsAsTheSettingsSay` compares the result with every setting. A wrong order would show there. No bug of this phase came from it.

### 7. Opening reads the whole file and inspects every video packet

- **Files:** `engine/src/main/cpp/source.cpp`, `engine/src/main/cpp/source.h`, `engine/src/main/cpp/bitstream.cpp`, `engine/src/main/cpp/bitstream.h`, `engine/src/main/java/app/reelseam/engine/FrameIndex.kt`, `engine/src/main/java/app/reelseam/engine/VideoSource.kt`, `engine/src/main/cpp/describe.cpp`, `engine/src/main/cpp/describe.h`, `engine/src/main/java/app/reelseam/engine/Details.kt`
- **Reason, and whether it holds:** Frame numbers have to be exact, and the marks for keyframes in a file can be wrong or miss open groups of pictures. `bitstream.h` says: "read from the bitstream itself, not from container flags". Since Phase 4, opening also reads the text of subtitles, and refuses files that this app cannot decode.
- **Strongest alternative:** Trust the table of an MP4 file and read others in the background. Gain: long files open sooner. Cost: two ways to index, wrong cut points when the flags are wrong, and MKV, TS and AVI have no such table.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** A copy that started at a keyframe that needs earlier frames was a real fault (table in `BUGS_FIXED.md`). `sample_test` opens FLV, WMV, MPG, VOB and MXF files, which often have no index or a wrong one. Opening shows progress and can be cancelled. On the phone, a 4K video of 20 minutes opened in about 0.4 s (`TimelineSpeedTest`).

### 8. A read that fails stops the work, but a file that is cut off or damaged stays usable

- **Files:** `engine/src/main/cpp/source.cpp`, `engine/src/main/cpp/source.h`, `engine/src/main/cpp/remux.cpp`, `engine/src/main/cpp/sound.cpp`, `engine/src/main/cpp/sound.h`, `engine/src/main/cpp/soundwrite.cpp`, `engine/src/main/cpp/audio.cpp`, `engine/src/main/cpp/fd_io.cpp`, `engine/src/main/cpp/fd_io.h`, `engine/src/hostTest/cpp/helpers.h`, `engine/src/main/cpp/images.cpp`
- **Reason, and whether it holds:** An export that lost its end must not be reported as finished. But what can be read of a damaged file stays usable, as the user chose in Phase 3.
- **Strongest alternative:** Refuse damaged files. Gain: one case less. Cost: the user cannot save what is left of a video.
- **Verdict:** `keep`
- **What happened:** Done in Phase 3 in `e48829f` and `192469c`. Nothing changed since.
- **Evidence:** A part of `copy_test` for every clip, `sound_test failing_storage` and `ExportingTest.aVideoThatCanNoLongerBeReadIsNotExported`. The new readers of Phase 4 (images, subtitles) share the same base class `Io`.

### 9. A lossless export cuts only at clean places and keeps parameter sets inside the stream

- **Files:** `engine/src/main/cpp/remux.cpp`, `engine/src/main/cpp/remux.h`, `engine/src/main/cpp/join.cpp`, `engine/src/main/cpp/join.h`, `engine/src/main/cpp/bitstream.cpp`, `engine/src/main/cpp/source.cpp`, `engine/src/main/java/app/reelseam/engine/CopyPlan.kt`, `engine/src/main/java/app/reelseam/engine/FrameIndex.kt`, `engine/src/main/java/app/reelseam/engine/Edit.kt`, `engine/src/main/java/app/reelseam/engine/Container.kt`
- **Reason, and whether it holds:** Packets can only be copied from a picture that needs no earlier one. Joined videos can have different parameter sets, so these go in front of every keyframe. H.264 in MP4 is labelled `avc1`, because Android's reader does not know `avc3` (bug 6, decided by the user).
- **Strongest alternative:** Smart cut: encode only the frames around a cut. Gain: exact cuts with almost no loss. Cost: it is proven on one phone only.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `docs/smart-cut.md` and bug 6. `ROADMAP.md` decides about smart cut.

### 10. Copied sound is lined up with the picture again at every cut

- **Files:** `engine/src/main/cpp/soundwrite.cpp`, `engine/src/main/cpp/sound.cpp`, `engine/src/main/cpp/soundwrite.h`
- **Reason, and whether it holds:** Sound packets do not end where pictures do. Without this, the error of each cut would add up. The brief requires less than 50 ms at any cut, not adding up.
- **Strongest alternative:** Convert the sound of every export with cuts. Gain: exact to the sample. Cost: a loss of quality that nobody asked for, against the brief.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `sound_test many_copied` measures every beep after more than 20 cuts.

### 11. The engine reads and writes through file descriptors, and moves the MP4 index to the front itself

- **Files:** `engine/src/main/cpp/fd_io.cpp`, `engine/src/main/cpp/fd_io.h`, `engine/src/main/cpp/output.cpp`, `engine/src/main/cpp/output.h`, `engine/src/main/cpp/images.cpp`, `engine/src/main/cpp/subtitles.cpp`, `engine/src/main/cpp/animation.cpp`
- **Reason, and whether it holds:** Android gives apps descriptors, not paths. FFmpeg opens the finished file again by name to move the index, which needs our own function here. This also gives progress, cancel and a check for free space. In Phase 4, the base class `Io` got four more uses: images, subtitle texts, a scale that only counts bytes, and changes in the finished MP4 file (place, subtitles that are off at first).
- **Strongest alternative:** Fragmented MP4. Gain: no move at the end. Cost: some players show no length or cannot seek.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** The index was written after the media data until c1ad4a8 (`checkIndexFirst`). `extras_test` reads the place and the subtitles of the finished files again.

### 12. One place turns cuts, shifts and added files into times

- **Files:** `engine/src/main/cpp/sound.cpp`, `engine/src/main/cpp/sound.h`, `engine/src/main/java/app/reelseam/engine/Edit.kt`
- **Reason, and whether it holds:** The brief requires one time mapping for preview, normalizing and all exports (`piecesOf` and `Layout`).
- **Strongest alternative:** None known.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** The preview has the samples of the export: `sound_test preview`, `SoundScreenTest.thePlayerGetsTheSamplesOfTheExport`.

### 13. The preview, the search for the peak and every conversion read the same finished sound

- **Files:** `engine/src/main/cpp/audio.cpp`, `engine/src/main/cpp/audio.h`, `engine/src/main/cpp/soundwrite.cpp`, `engine/src/main/cpp/jni.cpp`, `app/src/main/java/app/reelseam/PlayedSound.kt`, `engine/src/main/java/app/reelseam/engine/Loudness.kt`, `app/src/main/java/app/reelseam/TimelineArt.kt`
- **Reason, and whether it holds:** The brief prefers one implementation. What the user hears is then what is exported. The waveform of Phase 4 follows the same pieces of sound.
- **Strongest alternative:** Audio processors of ExoPlayer for the preview. Gain: less data through JNI. Cost: gain, mixing, shift and added files would exist twice, and sound that the phone cannot decode would stay silent.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `sound_test preview`, `SoundScreenTest.thePlayerGetsTheSamplesOfTheExport`, `PlayTest.everyKindOfSoundPlays` on the phone, and `TimelineArtTest.theWaveformShowsWhatExportsHave`, column for column.

### 14. Picture and sound are planned separately, and both exporters drive the same sound writers

- **Files:** `engine/src/main/cpp/soundwrite.cpp`, `engine/src/main/cpp/soundwrite.h`, `engine/src/main/cpp/remux.cpp`, `engine/src/main/cpp/reencode.cpp`, `engine/src/main/java/app/reelseam/engine/Edit.kt`, `engine/src/main/java/app/reelseam/engine/Sound.kt`, `engine/src/main/cpp/subtitles.cpp`
- **Reason, and whether it holds:** The brief requires it, so that each combination of copied and converted needs no exporter of its own.
- **Strongest alternative:** None known.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Two picture loops (`remux.cpp`, `reencode.cpp`) and one `SoundTracks` cover all four combinations. The subtitles of Phase 4 fit in the same way: one `SubtitleTracks` for both loops.

### 15. An added audio file is read once in full to note its real times

- **Files:** `engine/src/main/cpp/sound.cpp`, `engine/src/main/cpp/sound.h`, `engine/src/main/java/app/reelseam/engine/VideoSource.kt`
- **Reason, and whether it holds:** The brief forbids seeking by an estimated bitrate, because MP3 with a changing bitrate would drift. WAV is read in pieces of 20 ms, as copies consist of whole pieces (bug 10).
- **Strongest alternative:** Use FFmpeg's own seeking. Gain: files open sooner. Cost: FFmpeg guesses places in MP3, AAC and AC3 files.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `sound_test long_video` checks an MP3 of this kind after 10 minutes; bug 10.

### 16. Cut FLAC sound is numbered anew by our own code

- **Files:** `engine/src/main/cpp/flac.cpp`, `engine/src/main/cpp/flac.h`, `engine/src/main/cpp/soundwrite.cpp`
- **Reason, and whether it holds:** The brief requires a correct length and no stale checksum in the header. Each FLAC frame holds its own number.
- **Strongest alternative:** Encode it again, which loses nothing with FLAC. Gain: about one file less. Cost: more work for the phone, and the packets are no longer those of the source, which the brief requires of copies.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `checkFlac` in `sound_test` reads the results back.

### 17. The engine alone says which file type fits copied sound

- **Files:** `engine/src/main/cpp/soundwrite.cpp`, `engine/src/main/cpp/soundwrite.h`, `engine/src/main/cpp/jni.cpp`, `engine/src/main/java/app/reelseam/engine/Edit.kt`, `engine/src/main/java/app/reelseam/engine/Native.kt`, `engine/src/hostTest/cpp/sound_test.cpp`
- **Reason, and whether it holds:** Until Phase 3 the rule existed twice, and the desktop test checked the copy that the app did not use.
- **Strongest alternative:** The rule in Kotlin only. Gain: one call through JNI less. Cost: the desktop test of the engine could not check it.
- **Verdict:** `keep`
- **What happened:** Done in Phase 3 in `a1caae2`. Nothing changed since.
- **Evidence:** `SoundScreenTest.eachKindOfSoundHasItsFileType` checks 14 kinds of sound, and `sound_test copied_files` the engine.

### 18. What the user sees is decoded in software; only exports can use the phone's decoder, if the user wants

- **Files:** `engine/src/main/cpp/decoder.cpp`, `engine/src/main/cpp/decoder.h`, `engine/src/main/cpp/black.cpp`, `engine/src/main/cpp/black.h`, `engine/src/main/cpp/render.cpp`, `engine/src/main/cpp/render.h`, `engine/src/main/java/app/reelseam/engine/BlackFrames.kt`, `engine/src/main/java/app/reelseam/engine/VideoSource.kt`, `engine/src/main/java/app/reelseam/engine/HardwareDecoding.kt`, `app/src/main/java/app/reelseam/PhoneDecoders.kt`, `app/src/main/java/app/reelseam/EncoderSettings.kt`
- **Reason, and whether it holds:** Stills are the exact reference, so they must be the same on every phone. `ROADMAP.md`, Phase 4 Part D, asks for the phone's decoder as a choice for exports, with software as the default. Both reasons hold.
- **Strongest alternative:** The phone's decoder as the default. Gain: less battery for everybody. Cost: `ROADMAP.md` wants software as the default, results would depend on the phone, and on the test phone H.264 and VP9 take longer.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `docs/archive/phase-4-checks.md`, Part D: 44 to 78 % less energy on two phones. `HardwareDecodingTest` compared 65 clips on one phone and 71 on the other: every sample was the same.

### 19. The phone's encoder is the automatic choice for re-encoding, and only it gets a constant bitrate of 1.3 times the source

- **Files:** `engine/src/main/cpp/reencode.cpp`, `engine/src/main/cpp/reencode.h`, `engine/src/main/cpp/encoder.cpp`, `engine/src/main/cpp/encoder.h`, `engine/src/main/java/app/reelseam/engine/VideoSettings.kt`, `engine/ffmpeg/patches/0001-mediacodecenc-input-layout.patch`, `engine/ffmpeg/patches/0003-mediacodecenc-keep-keyframes.patch`
- **Reason, and whether it holds:** The phone's encoder is fast and saves battery. Phone encoders tend to stay below the rate they are given, so they get more. The encoder must return every frame, otherwise the export fails. Users who want more quality for the same size now have the encoders of decision 48.
- **Strongest alternative:** x264 as the automatic choice. Gain: the same result on every phone. Cost: much slower, and more battery.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `ReencodeTest` measures the picture error on the phone. `EncoderTest.theBitrateIsMet` on the phone: at most 1.1 % off with the phone's encoders.

### 20. Re-encoding does its steps one after the other on one thread

- **Files:** `engine/src/main/cpp/reencode.cpp`, `engine/src/main/cpp/render.cpp`, `engine/src/main/cpp/decoder.cpp`, `engine/src/main/cpp/encoder.cpp`
- **Reason, and whether it holds:** No reason was written down. Its benefit is simple code: no queues, and cancel stops at once. The measurement shows that the steps already overlap: FFmpeg's decoders and the encoders in the app use several threads inside, and the phone's encoder works beside the processor.
- **Strongest alternative:** 1. A thread for each step: decode, convert, encode. Cost: two queues with up to 8 pictures (12 MB each in 4K), and errors and cancelling have to pass between three threads. 2. Use the memory of the converted pictures again instead of taking new memory for each one, about ten lines. 3. The same, and FFmpeg converts with four threads.
- **Verdict:** `keep`
- **What happened:** Measured, as the user wished. Nothing changed, as no other way is proven to be better.
- **Evidence:** Measured on two phones with Android 17: the test phone and a newer, faster one. A temporary version of `reencode.cpp`, built from `7c3ad03` with the settings of the debug APK, ran in the engine's test app. The way was switched in the same process, and the order changed from run to run. Screen on, on the charger (the test phone was connected to it during the first minutes of part 1, the newer one was taken off it early in the repeat, see the result), thermal status 0 before every run, one warm-up and 7 counted runs each way, smallest gain worth a change 10 %. Whole exports without sound, with the software decoder. Median (lowest to highest), in ms.

**1. A thread for each step.** "Steps" is the time for decoding / converting / encoding of one picture, one after another:

| Phone | Export | Steps | One after another (today) | Three threads | Gain |
|---|---|---|---|---|---|
| The test phone | H.264 1080p, x264, 240 frames | 4.2 / 0.0 / 32.2 | 10874 (9577–11696) | 10967 (9638–15803) | none (0.9 % slower) |
| The test phone | HEVC 4K, the phone's encoder, 120 frames | 3.8 / 8.1 / 5.6 | 3005 (2758–3368) | 2937 (2785–3163) | 2.3 %, not proven |
| The test phone | H.264 4K, the phone's encoder, 120 frames | 2.5 / 7.1 / 5.0 | 2882 (2712–3070) | 2981 (2719–3051) | none (3.4 % slower) |
| The test phone | H.264 1080p, the phone's encoder, 240 frames | 2.8 / 1.5 / 3.2 | 2256 (2200–2442) | 2023 (1933–2254) | 10.3 %, not proven: the runs of one way differ by 11 % |
| The newer phone | H.264 1080p, x264, 240 frames | 2.8 / 0.0 / 20.8 | 6966 (6182–8390) | 8317 (6130–9325) | none (19.4 % slower) |
| The newer phone | HEVC 4K, the phone's encoder, 120 frames | 5.2 / 7.0 / 4.4 | 2967 (2945–3214) | 2820 (2774–3793) | 5.0 %, not proven |
| The newer phone | H.264 4K, the phone's encoder, 120 frames | 3.4 / 6.8 / 4.4 | 2969 (2781–3213) | 2767 (2524–3012) | 6.8 %, not proven |
| The newer phone | H.264 1080p, the phone's encoder, 240 frames | 2.2 / 1.3 / 4.0 | 2207 (2189–2373) | 2144 (2121–2310) | 2.9 %, not proven |

**2 and 3. Converting for the phone's encoder.** In 4K, taking new memory for each picture was the longest part of the longest step. "Converting" is the time for one picture:

| Phone | Export | Way | Converting | Today | New | Gain | Same file |
|---|---|---|---|---|---|---|---|
| The test phone | HEVC 4K, 120 frames | the same memory again | 6.9 → 2.4 | 2775 (2748–2905) | 2600 (2521–2658) | 6.3 %, not proven | yes |
| The test phone | HEVC 4K, 120 frames | the same memory again, four threads | 6.9 → 3.0 | 2775 (2748–2905) | 2646 (2567–2674) | 4.6 %, not proven | yes |
| The test phone | H.264 4K, 120 frames | the same memory again | 6.4 → 2.1 | 2695 (2646–2723) | 2441 (2406–2596) | 9.4 %, not proven | yes |
| The test phone | H.264 4K, 120 frames | the same memory again, four threads | 6.4 → 3.0 | 2695 (2646–2723) | 2483 (2450–2878) | 7.9 %, not proven | yes |
| The test phone | H.264 1080p, 240 frames | the same memory again | 1.5 → 0.3 | 2257 (1931–2332) | 2086 (2025–2168) | 7.6 %, not proven | yes |
| The test phone | H.264 1080p, 240 frames | the same memory again, four threads | 1.5 → 0.9 | 2257 (1931–2332) | 2102 (1808–2186) | 6.9 %, not proven | yes |
| The newer phone | HEVC 4K, 120 frames | the same memory again | 5.2 → 1.1 | 2251 (2218–2296) | 2084 (2080–2124) | 7.4 %, not proven | yes |
| The newer phone | HEVC 4K, 120 frames | the same memory again, four threads | 5.2 → 1.7 | 2251 (2218–2296) | 2090 (2072–2099) | 7.2 %, not proven | yes |
| The newer phone | H.264 4K, 120 frames | the same memory again | 5.5 → 1.1 | 2334 (2237–2455) | 2177 (2028–2224) | 6.7 %, not proven | yes |
| The newer phone | H.264 4K, 120 frames | the same memory again, four threads | 5.5 → 1.9 | 2334 (2237–2455) | 2134 (2041–2228) | 8.6 %, not proven | yes |
| The newer phone | H.264 1080p, 240 frames | the same memory again | 1.6 → 0.3 | 2105 (2087–2112) | 2074 (2057–2112) | 1.5 %, not proven | yes |
| The newer phone | H.264 1080p, 240 frames | the same memory again, four threads | 1.6 → 0.3 | 2105 (2087–2112) | 2067 (2064–2077) | 1.8 %, not proven | yes |

**The repeat, for 2 only.** Before it started, this was written down: the exports are 5 times as long, again with 7 runs each way, because the start and the end of an export take about 1 s, which hides a part of the gain in a short one.

| Phone | Export | Way | Converting | Today | New | Gain | Same file |
|---|---|---|---|---|---|---|---|
| The test phone | H.264 1080p, 1200 frames | the same memory again | 1.6 → 0.4 | 10557 (10070–10992) | 9669 (9491–9939) | 8.4 %, not proven | yes |
| The test phone | HEVC 4K, 600 frames | the same memory again | 8.3 → 2.7 | 13127 (12989–13156) | 12454 (12202–12541) | 5.1 %, not proven | yes |
| The test phone | H.264 4K, 600 frames | the same memory again | 7.6 → 2.3 | 12371 (11994–12648) | 11136 (11020–11423) | 9.98 %, not proven | yes |
| The newer phone | H.264 1080p, 1200 frames | the same memory again | 1.6 → 0.3 | 9679 (9580–9680) | 9588 (9556–9605) | 0.9 %, not proven | yes |
| The newer phone | HEVC 4K, 600 frames | the same memory again | 5.9 → 1.2 | 10644 (9926–12392) | 9483 (9439–10583) | 10.9 %, not proven: the runs of one way differ by 19 % | yes |
| The newer phone | H.264 4K, 600 frames | the same memory again | 6.9 → 1.4 | 11782 (10048–12218) | 10889 (8481–11337) | 7.6 %, not proven | yes |

**Result: keep.** Before the numbers of the newer phone were read, this was written down: each phone is judged alone, and a change is offered to the user if it is proven on one phone and makes nothing slower on the other.

- **A thread for each step** reaches 10 % in one export of eight only: 10.3 %, 1080p on the test phone, where the runs of one way differ by 11 %. With x264 it is not faster on the test phone and 19 % slower on the newer one.
- **The same memory again** makes converting 3 to 6 times as fast and leaves every file the same. But the steps already overlap, so a whole export gains only 0.9 to 10.9 %. One result reaches the 10 % that were chosen before, but does not count: during these runs, at 01:30, the newer phone was taken off its charger, and the runs of today's version differ by 19 %, more than the gain. Converting with four threads as well adds nothing.
- For Phase 5, which puts filters between decoding and encoding and changes this code anyway: all 12 measurements of the same memory show a gain, none a loss. New memory for a 4K picture costs 4 to 6 ms each time.

All runs, in ms:

- The test phone, H.264 1080p, x264, 240 frames, one after another: warm-up 10568; 10418, 9577, 11332, 10657, 10874, 11385, 11696
- The test phone, H.264 1080p, x264, 240 frames, three threads: warm-up 15385; 15803, 9638, 10967, 10787, 10748, 11372, 11704
- The test phone, HEVC 4K, the phone's encoder, 120 frames, one after another: warm-up 3275; 2758, 2864, 3004, 3005, 3368, 3155, 3092
- The test phone, HEVC 4K, the phone's encoder, 120 frames, three threads: warm-up 2872; 2785, 2937, 2912, 3086, 3163, 2925, 3007
- The test phone, H.264 4K, the phone's encoder, 120 frames, one after another: warm-up 2718; 2712, 2882, 2822, 2926, 2872, 3070, 2889
- The test phone, H.264 4K, the phone's encoder, 120 frames, three threads: warm-up 2952; 2981, 3051, 2763, 3042, 2719, 3041, 2861
- The test phone, H.264 1080p, the phone's encoder, 240 frames, one after another: warm-up 2656; 2225, 2200, 2238, 2285, 2351, 2256, 2442
- The test phone, H.264 1080p, the phone's encoder, 240 frames, three threads: warm-up 2083; 2009, 1933, 1942, 2095, 2147, 2023, 2254
- The newer phone, H.264 1080p, x264, 240 frames, one after another: warm-up 6142; 6182, 7363, 8390, 7656, 6841, 6851, 6966
- The newer phone, H.264 1080p, x264, 240 frames, three threads: warm-up 6325; 9286, 8317, 6130, 6759, 9325, 6905, 9243
- The newer phone, HEVC 4K, the phone's encoder, 120 frames, one after another: warm-up 3547; 3214, 2967, 2994, 3063, 2965, 2967, 2945
- The newer phone, HEVC 4K, the phone's encoder, 120 frames, three threads: warm-up 3073; 3793, 2851, 2820, 2776, 2779, 2830, 2774
- The newer phone, H.264 4K, the phone's encoder, 120 frames, one after another: warm-up 2910; 2915, 3046, 2794, 2781, 2969, 3121, 3213
- The newer phone, H.264 4K, the phone's encoder, 120 frames, three threads: warm-up 2818; 2737, 2570, 2524, 2819, 2767, 3012, 3000
- The newer phone, H.264 1080p, the phone's encoder, 240 frames, one after another: warm-up 2509; 2360, 2373, 2343, 2203, 2196, 2189, 2207
- The newer phone, H.264 1080p, the phone's encoder, 240 frames, three threads: warm-up 2309; 2289, 2310, 2301, 2129, 2144, 2135, 2121
- The test phone, HEVC 4K, 120 frames, new memory for each picture: warm-up 3099; 2761, 2748, 2826, 2775, 2905, 2806, 2756
- The test phone, HEVC 4K, 120 frames, the same memory again: warm-up 2704; 2521, 2615, 2658, 2588, 2589, 2600, 2632
- The test phone, HEVC 4K, 120 frames, the same memory again, four threads: warm-up 2741; 2661, 2660, 2631, 2674, 2592, 2567, 2646
- The test phone, H.264 4K, 120 frames, new memory for each picture: warm-up 2688; 2687, 2684, 2646, 2695, 2723, 2697, 2713
- The test phone, H.264 4K, 120 frames, the same memory again: warm-up 2500; 2417, 2463, 2406, 2455, 2416, 2441, 2596
- The test phone, H.264 4K, 120 frames, the same memory again, four threads: warm-up 2459; 2483, 2468, 2483, 2450, 2508, 2878, 2621
- The test phone, H.264 1080p, 240 frames, new memory for each picture: warm-up 2453; 2095, 1931, 2332, 2295, 2228, 2257, 2332
- The test phone, H.264 1080p, 240 frames, the same memory again: warm-up 2072; 2131, 2055, 2151, 2033, 2086, 2025, 2168
- The test phone, H.264 1080p, 240 frames, the same memory again, four threads: warm-up 2118; 1808, 2186, 2163, 2091, 2170, 2056, 2102
- The newer phone, HEVC 4K, 120 frames, new memory for each picture: warm-up 2648; 2244, 2218, 2248, 2251, 2288, 2296, 2284
- The newer phone, HEVC 4K, 120 frames, the same memory again: warm-up 2076; 2124, 2084, 2083, 2080, 2081, 2113, 2089
- The newer phone, HEVC 4K, 120 frames, the same memory again, four threads: warm-up 2073; 2072, 2090, 2091, 2097, 2099, 2086, 2083
- The newer phone, H.264 4K, 120 frames, new memory for each picture: warm-up 2284; 2334, 2270, 2454, 2455, 2287, 2237, 2374
- The newer phone, H.264 4K, 120 frames, the same memory again: warm-up 2113; 2140, 2028, 2190, 2224, 2037, 2177, 2222
- The newer phone, H.264 4K, 120 frames, the same memory again, four threads: warm-up 2125; 2139, 2041, 2069, 2134, 2055, 2215, 2228
- The newer phone, H.264 1080p, 240 frames, new memory for each picture: warm-up 2204; 2093, 2103, 2109, 2105, 2106, 2112, 2087
- The newer phone, H.264 1080p, 240 frames, the same memory again: warm-up 2075; 2112, 2074, 2060, 2078, 2084, 2057, 2069
- The newer phone, H.264 1080p, 240 frames, the same memory again, four threads: warm-up 2065; 2067, 2064, 2064, 2073, 2068, 2077, 2067
- The test phone, H.264 1080p, 1200 frames, new memory for each picture: warm-up 10625; 10106, 10070, 10441, 10612, 10655, 10557, 10992
- The test phone, H.264 1080p, 1200 frames, the same memory again: warm-up 9486; 9491, 9534, 9681, 9669, 9650, 9835, 9939
- The test phone, HEVC 4K, 600 frames, new memory for each picture: warm-up 12915; 13149, 13127, 13156, 12989, 13126, 13150, 13113
- The test phone, HEVC 4K, 600 frames, the same memory again: warm-up 12371; 12202, 12327, 12454, 12477, 12541, 12458, 12385
- The test phone, H.264 4K, 600 frames, new memory for each picture: warm-up 12191; 12243, 11994, 12648, 12227, 12464, 12442, 12371
- The test phone, H.264 4K, 600 frames, the same memory again: warm-up 11151; 11091, 11423, 11336, 11136, 11147, 11083, 11020
- The newer phone, H.264 1080p, 1200 frames, new memory for each picture: warm-up 9832; 9663, 9679, 9680, 9680, 9675, 9680, 9580
- The newer phone, H.264 1080p, 1200 frames, the same memory again: warm-up 9575; 9556, 9605, 9602, 9593, 9588, 9556, 9573
- The newer phone, HEVC 4K, 600 frames, new memory for each picture: warm-up 10013; 10423, 9926, 10938, 10644, 11275, 10382, 12392
- The newer phone, HEVC 4K, 600 frames, the same memory again: warm-up 8859; 9600, 9483, 9439, 10082, 9469, 10583, 9479
- The newer phone, H.264 4K, 600 frames, new memory for each picture: warm-up 9723; 12073, 10048, 11782, 11342, 11693, 11849, 12218
- The newer phone, H.264 4K, 600 frames, the same memory again: warm-up 10842; 8481, 10941, 10889, 10288, 10282, 11337, 11191


### 21. Our own code writes the pixels of PNG pictures from deep video, and the HDR information

- **Files:** `engine/src/main/cpp/grab.cpp`, `engine/src/main/cpp/grab.h`, `engine/src/main/cpp/render.cpp`
- **Reason, and whether it holds:** The comments in the code name two faults: the scaler of FFmpeg puts white at 65280 instead of 65535, and FFmpeg 9.1 writes a part of the HDR information at the wrong place.
- **Strongest alternative:** FFmpeg's scaler and PNG writer alone. Gain: less code. Cost: the faults come back.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `grab_test` compares the values. Check again when the FFmpeg version changes.

### 22. Timeline, draft and undo steps never change; every operation returns a new one

- **Files:** `engine/src/main/java/app/reelseam/engine/Timeline.kt`, `engine/src/main/java/app/reelseam/engine/Draft.kt`
- **Reason, and whether it holds:** The brief requires pure functions with unit tests. Undo keeps up to 100 earlier drafts.
- **Strongest alternative:** A list of commands that can be reversed. Gain: less memory. Cost: every operation needs a second one that takes it back.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** A draft holds segments, not pictures, so a step is small. `TimelineTest`, `DraftTest` and `SoundTest` run without files or a phone.

### 23. Until the user changes the audio, there is no list of tracks, and one older choice counts instead

- **Files:** `engine/src/main/java/app/reelseam/engine/Draft.kt`, `engine/src/main/java/app/reelseam/engine/Edit.kt`, `engine/src/main/java/app/reelseam/engine/Sound.kt`, `engine/src/main/java/app/reelseam/engine/Project.kt`, `app/src/main/java/app/reelseam/ExportSheet.kt`, `app/src/main/java/app/reelseam/EditorViewModel.kt`
- **Reason, and whether it holds:** The brief requires that untouched audio follows the main video and "must export as it does today". The older choice "original or AAC" for frame-exact exports therefore still counts.
- **Strongest alternative:** Always keep a list and drop the older choice. Gain: one state less. Cost: the export sheet changes, projects of version 1 have to be translated, and the requirement would be broken.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `SoundTest.untouchedTracksFollowTheMainVideo`, `ProjectTest`.

### 24. Projects are JSON files with a version number, and refer to files

- **Files:** `engine/src/main/java/app/reelseam/engine/Project.kt`, `app/src/main/java/app/reelseam/ProjectStore.kt`, `app/src/main/java/app/reelseam/EditorViewModel.kt`, `engine/src/main/java/app/reelseam/engine/VideoSettings.kt`, `engine/src/main/java/app/reelseam/engine/Subtitles.kt`
- **Reason, and whether it holds:** The brief requires a version number, opening older versions and finding moved files again. Version 3 has markers at points in time. A newer version is refused, because unknown settings would be lost without a word.
- **Strongest alternative:** A database or a copy of the videos inside the project. Gain: files cannot go missing. Cost: the size of the videos.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `ProjectTest` opens files of version 1 and 2 with the same frames marked, refuses a newer one, and gets a project of version 3 back the same. For the size of projects, see 45.

### 25. The shift of a track is kept in whole milliseconds

- **Files:** `engine/src/main/java/app/reelseam/engine/Sound.kt`, `engine/src/main/java/app/reelseam/engine/Project.kt`, `engine/src/main/java/app/reelseam/engine/Edit.kt`, `app/src/main/java/app/reelseam/SoundSheet.kt`
- **Reason, and whether it holds:** The brief says "Time shift in milliseconds".
- **Strongest alternative:** Samples or nanoseconds. Gain: finer steps. Cost: numbers that nobody can type or hear; 1 ms is far below the 50 ms allowed for copies.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Inside the engine, times are in nanoseconds, so nothing is added up in milliseconds.

### 26. The app offers only the sound formats that Android's own reader finds in each file type

- **Files:** `engine/src/main/java/app/reelseam/engine/Edit.kt`, `engine/src/main/java/app/reelseam/engine/Sound.kt`, `app/src/main/java/app/reelseam/SoundSheet.kt`, `engine/src/androidTest/java/app/reelseam/engine/SoundTracksTest.kt`, `engine/src/main/java/app/reelseam/engine/Container.kt`, `engine/src/androidTest/java/app/reelseam/engine/OutputsTest.kt`
- **Reason, and whether it holds:** The brief requires a test for each pair. The first phone run of Phase 3 corrected the table (bug 8). FLV files are the exception, as Android finds nothing in them (see 47).
- **Strongest alternative:** Offer all that FFmpeg can write. Gain: more choice. Cost: files that this phone cannot play.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `SoundTracksTest.everyOfferedKindOfSound` and `whatThisPhoneReadsOfTheOthers`.

### 27. Sound can be saved as AC3 and E-AC3 files, with a warning

- **Files:** `engine/src/main/java/app/reelseam/engine/Edit.kt`, `app/src/main/java/app/reelseam/SoundSheet.kt`, `app/src/main/java/app/reelseam/ExportSheet.kt`
- **Reason, and whether it holds:** The user decided it (bug 9). Android has no reader for these files, but other players do.
- **Strongest alternative:** Put this sound into MKA files. Android's reader for Matroska does not know AC3 either (bug 8), so nothing is gained.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Bugs 8 and 9.

### 28. The engine holds a few functions that only tests use

- **Files:** `engine/src/main/java/app/reelseam/engine/Edit.kt`, `engine/src/main/java/app/reelseam/engine/FrameIndex.kt`, `engine/src/main/java/app/reelseam/engine/Native.kt`, `engine/src/main/cpp/jni.cpp`, `engine/src/main/cpp/remux.cpp`, `engine/src/main/cpp/soundwrite.cpp`, `engine/src/androidTest/java/app/reelseam/engine/Sync.kt`, `engine/src/main/java/app/reelseam/engine/HardwareDecoding.kt`, `engine/src/main/cpp/decoder.cpp`, `engine/src/main/cpp/decoder.h`
- **Reason, and whether it holds:** Tests of two modules use them: `Edit.exactTrim` and `losslessTrim` in `app/` and `engine/`. The hashes of packets and the reading of sound need the native library. New in Phase 4: `breakPhoneDecoder`, which makes the phone's decoder fail at one frame.
- **Strongest alternative:** A separate module or library for tests. Gain: a little less in the app. Cost: a third module and a second native library, or the same helper written twice.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** They are short: some helpers of a few lines, and four native functions. No phone here has a broken decoder, so without `breakPhoneDecoder` the brief's "forced failure" could not be tested. Nothing in the app calls it.

### 29. One view model holds one state that never changes

- **Files:** `app/src/main/java/app/reelseam/EditorViewModel.kt`, `app/src/main/java/app/reelseam/EditorScreen.kt`, `app/src/main/java/app/reelseam/SoundSheet.kt`, `app/src/main/java/app/reelseam/ExportSheet.kt`, `app/src/main/java/app/reelseam/TimelineView.kt`, `app/src/main/java/app/reelseam/Viewport.kt`, `app/src/main/java/app/reelseam/Format.kt`, `app/src/main/java/app/reelseam/Settings.kt`, `app/src/main/java/app/reelseam/GoToPanel.kt`, `app/src/main/java/app/reelseam/Messages.kt`, `app/src/main/java/app/reelseam/SubtitleSheet.kt`, `app/src/main/java/app/reelseam/EncoderSettings.kt`
- **Reason, and whether it holds:** The brief requires a single activity, a view model and `StateFlow`. Timeline, sound, subtitles, playing and files depend on each other: undo must reach all of them. `EditorViewModel.kt` has about 900 lines now.
- **Strongest alternative:** Several view models, for example one for sound. Gain: smaller files. Cost: two owners of one undo history.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** All changes to the edit pass through one function (`edit`), which closes files that nothing needs any more. The screens of Phase 4 are in files of their own and get only the state and the view model.

### 30. ExoPlayer plays one item per segment; its sound is a WAV file that does not exist

- **Files:** `app/src/main/java/app/reelseam/EditPlayer.kt`, `app/src/main/java/app/reelseam/PlayedSound.kt`
- **Reason, and whether it holds:** The brief asks to hand the engine's samples to ExoPlayer through a media source of our own. A WAV file is the simplest form that ExoPlayer reads and can seek in. Lengths above 4 GB use RF64. `StopAfterPlay` works around a fault of Media3 1.11.2: sound that fits into the buffer completely never started (bug 18).
- **Strongest alternative:** `CompositionPlayer` of Media3. Gain: made for edits with cuts. Cost: it decodes the sound with the phone, so the preview would differ from the export, and a new dependency.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `PlaybackTest`, `PlayTest` and `SoundScreenTest.thePlayerGetsTheSamplesOfTheExport`. `PlaybackTest.aStopWaitsUntilTheSoundPlays` guards the workaround. Check it again when the version of Media3 changes.

### 31. Still pictures come from one thread, with at most two decoders and a store of decoded frames

- **Files:** `app/src/main/java/app/reelseam/Stills.kt`, `app/src/main/java/app/reelseam/EditorViewModel.kt`, `engine/src/main/cpp/decoder.cpp`, `engine/src/main/cpp/jni.cpp`
- **Reason, and whether it holds:** The comment says why there are two: each decoder keeps many frames. The size of the store, 160 MB each, had no written reason. The measurement gives one: it is a middle way between the memory and the time of a step back.
- **Strongest alternative:** A store of another size. Smaller: less memory, so Android stops the app less often, but stepping back decodes again more often. Larger: the opposite.
- **Verdict:** `keep`
- **What happened:** Measured, as the user wished. Nothing changed, as no other size is better in both time and memory.
- **Evidence:** Measured with the same phones, build and conditions as decision 20: one warm-up and 7 counted runs with each size, in changing order. Each run opened one decoder, showed frame 110 and stepped back 60 times. The mean of these steps counts, as a smaller store makes slow steps more frequent, not slower. The memory is what the process gained (PSS). Median (lowest to highest):

| Phone | Video | Store | Mean time of a step, ms | Steps above 80 ms | Memory, MB |
|---|---|---|---|---|---|
| The test phone | H.264 1080p | 40 MB | 43 (42–44) | 7 | 94 (94–95) |
| The test phone | H.264 1080p | 80 MB | 36 (35–37) | 3 | 130 (127–131) |
| The test phone | H.264 1080p | 160 MB (today) | 34 (33–34) | 2 | 205 (205–206) |
| The test phone | H.264 4K | 80 MB | 101 (90–107) | 19 | 267 (265–267) |
| The test phone | H.264 4K | 160 MB (today) | 58 (52–62) | 9 | 350 (350–352) |
| The test phone | H.264 4K | 320 MB | 39 (36–42) | 4 | 495 (481–497) |
| The newer phone | H.264 1080p | 40 MB | 41 (41–42) | 6 | 86 (86–87) |
| The newer phone | H.264 1080p | 80 MB | 37 (36–37) | 3 | 119 (118–120) |
| The newer phone | H.264 1080p | 160 MB (today) | 35 (35–36) | 2 | 197 (197–198) |
| The newer phone | H.264 4K | 80 MB | 74 (71–79) | 19 | 247 (246–247) |
| The newer phone | H.264 4K | 160 MB (today) | 47 (46–50) | 9 | 330 (329–331) |
| The newer phone | H.264 4K | 320 MB | 35 (34–37) | 4 | 461 (461–462) |

**Result: keep 160 MB,** a middle way:

- Twice as much makes a step back in 4K 26 and 33 % faster, but takes 131 and 145 MB more for each decoder, and there are two while comparing.
- Half as much saves 75 to 83 MB, but makes a step back in 4K 57 and 74 % slower. In 1080p it is only 6 % slower.

All runs:

- The test phone, H.264 1080p, 40 MB: 43, 42, 42, 44, 43, 44, 44 ms; 94, 95, 94, 94, 94, 94, 94 MB
- The test phone, H.264 1080p, 80 MB: 37, 36, 36, 36, 35, 35, 35 ms; 131, 127, 130, 130, 129, 129, 130 MB
- The test phone, H.264 1080p, 160 MB: 34, 33, 34, 34, 34, 34, 34 ms; 205, 205, 206, 205, 206, 205, 205 MB
- The test phone, H.264 4K, 80 MB: 90, 91, 97, 103, 101, 107, 101 ms; 267, 266, 267, 267, 267, 265, 267 MB
- The test phone, H.264 4K, 160 MB: 53, 52, 58, 57, 60, 61, 62 ms; 350, 350, 352, 350, 352, 352, 350 MB
- The test phone, H.264 4K, 320 MB: 37, 36, 36, 42, 39, 41, 40 ms; 483, 495, 495, 481, 495, 483, 497 MB
- The newer phone, H.264 1080p, 40 MB: 41, 41, 41, 41, 41, 41, 42 ms; 86, 86, 86, 86, 87, 86, 86 MB
- The newer phone, H.264 1080p, 80 MB: 37, 37, 37, 36, 37, 37, 37 ms; 119, 120, 119, 119, 119, 119, 118 MB
- The newer phone, H.264 1080p, 160 MB: 35, 35, 36, 35, 35, 35, 35 ms; 197, 197, 197, 197, 197, 198, 198 MB
- The newer phone, H.264 4K, 80 MB: 79, 77, 75, 74, 74, 74, 71 ms; 247, 246, 246, 247, 247, 247, 246 MB
- The newer phone, H.264 4K, 160 MB: 50, 50, 47, 47, 47, 47, 46 ms; 330, 329, 330, 329, 330, 330, 331 MB
- The newer phone, H.264 4K, 320 MB: 37, 35, 34, 35, 35, 35, 35 ms; 461, 462, 461, 461, 461, 462, 461 MB


### 32. Exports run apart from the screens, one at a time, with a foreground service

- **Files:** `app/src/main/java/app/reelseam/ExportManager.kt`, `app/src/main/java/app/reelseam/ExportService.kt`, `app/src/main/java/app/reelseam/App.kt`, `app/src/main/AndroidManifest.xml`
- **Reason, and whether it holds:** Android stops work in the background without such a service. `ServiceCompat` is not used, because version 1.20.0 drops the service type (comment in the code, and the table in `BUGS_FIXED.md`). No reason is written down for one export at a time.
- **Strongest alternative:** WorkManager. Gain: Android would restart the work. Cost: an export cannot continue from the middle, and it needs the same service for long work.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Bugs 4 and 5 show the cases that are now handled.

### 33. Results are written as hidden files in the shared storage, and left-over ones are deleted at the start

- **Files:** `app/src/main/java/app/reelseam/ExportManager.kt`, `app/src/main/java/app/reelseam/App.kt`
- **Reason, and whether it holds:** A half-finished file must not be seen. Android deletes hidden files only after a week, and one was left behind when Android stopped the app (95aae63). With access to all videos, Android also shows the unfinished files of other apps, so the clean-up asks only for the app's own.
- **Strongest alternative:** Write to the app's own folder and copy at the end. Gain: nothing to clean up. Cost: twice the space and time for large videos.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `ExportTest.startingAgainRemovesOnlyUnfinishedFiles`, `MediaPickerTest.onlyOwnRestsAreRemoved`, and `EncoderTest.notesFromAnExportThatWasKilledAreDeleted` for the notes of two passes.

### 34. The edit is kept in a session file shortly after each change

- **Files:** `app/src/main/java/app/reelseam/ProjectStore.kt`, `app/src/main/java/app/reelseam/EditorViewModel.kt`
- **Reason, and whether it holds:** An edit must survive a crash or a stop by Android. The user is asked only if something would be lost (bug 2).
- **Strongest alternative:** The saved state that Android offers. Gain: less code. Cost: it is lost when the app crashes or is swiped away.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `ProjectsTest`, and bug 2.

### 35. The app takes lasting permission to read chosen files and never gives it back

- **Files:** `app/src/main/java/app/reelseam/Videos.kt`, `app/src/main/java/app/reelseam/ProjectStore.kt`, `app/src/main/java/app/reelseam/MediaPicker.kt`, `app/src/main/java/app/reelseam/ImageSeries.kt`
- **Reason, and whether it holds:** Projects, recent files and the session must open the files again later.
- **Strongest alternative:** Give a permission back when nothing refers to the file. Gain: the limit of 512 per app is reached later. Cost: the app cannot know every project the user saved elsewhere.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `ROADMAP.md` plans this for Phase 7, where files are used in larger numbers. Nothing here blocks it.

### 36. The activity handles turning by itself

- **Files:** `app/src/main/AndroidManifest.xml`, `app/src/main/java/app/reelseam/MainActivity.kt`, `app/src/main/java/app/reelseam/EditorScreen.kt`, `app/src/main/res/values/themes.xml`, `app/src/main/res/values/strings.xml`
- **Reason, and whether it holds:** Open sheets, typed text and a file being chosen were lost when Android started the screen again (bug 11).
- **Strongest alternative:** Save the state of each sheet and field. Gain: it also survives a stop by Android. Cost: every new control has to save its own state.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Bugs 2, 11 and 13, `SoundScreenTest.turningThePhoneKeepsTheSheetOpen` and `MediaPickerTest.theListStaysWhenThePhoneTurns`.

### 37. The diagnostic log never holds names, and nothing is sent

- **Files:** `app/src/main/java/app/reelseam/DiagnosticLog.kt`, `app/src/main/java/app/reelseam/AboutScreen.kt`
- **Reason, and whether it holds:** The brief rules out network access and analytics. The user reads the log and decides whether to share it.
- **Strongest alternative:** A crash service. Gain: reports come by themselves. Cost: needs the network, against the brief.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** The log holds only the kind of an unknown error, not its text, as that could hold a path.

### 38. Each version has a debug APK and a small shipping APK, which are the same app

- **Files:** `app/build.gradle.kts`, `engine/build.gradle.kts`, `app/proguard-rules.pro`, `engine/consumer-rules.pro`, `tools/release.py`, `testclips/shipping_tests.py`, `app/src/check/res/values/strings.xml`, `app/src/check/res/drawable/ic_launcher_background.xml`
- **Reason, and whether it holds:** The user asked for both on 24 December 2026 (question 2). They have the same ID and key, so each can replace the other and the data stays. R8 removes unused code, but keeps all names, so that error reports can be read. The phone tests use a copy with an ID of its own, so that they never touch the edits of the user.
- **Strongest alternative:** One APK only. Gain: `release.py` and `shipping_tests.py` go away. Cost: either 67 MB for everybody, or no version that can be debugged. The user decided against it.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** 29.8 MB instead of 67.2 MB. `shipping_tests.py` passed all 16 checks on the phone. Its first run found that R8 had removed a function that only C++ calls, which no other test can find.

### 39. Versions of all libraries are fixed in one list, and no library wires the parts together

- **Files:** `gradle/libs.versions.toml`, `gradle.properties`, `build.gradle.kts`, `settings.gradle.kts`, `app/build.gradle.kts`, `engine/build.gradle.kts`, `gradle/wrapper/gradle-wrapper.properties`, `app/proguard-rules.pro`
- **Reason, and whether it holds:** Fixed versions make builds repeatable. The app has few long-lived parts, made in `App.kt`.
- **Strongest alternative:** Hilt or Koin for wiring. Gain: none at this size. Cost: a plugin and generated code.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** The parts that live as long as the app are created in one file.

### 40. Desktop tests use the same engine code, with FFmpeg in place of the phone's encoder and decoder

- **Files:** `engine/src/hostTest/run.sh`, `engine/src/hostTest/cpp/animation_test.cpp`, `engine/src/hostTest/cpp/barcode.h`, `engine/src/hostTest/cpp/black_test.cpp`, `engine/src/hostTest/cpp/copy_test.cpp`, `engine/src/hostTest/cpp/decoder_test.cpp`, `engine/src/hostTest/cpp/encoder_test.cpp`, `engine/src/hostTest/cpp/extras_test.cpp`, `engine/src/hostTest/cpp/grab_test.cpp`, `engine/src/hostTest/cpp/helpers.h`, `engine/src/hostTest/cpp/images_test.cpp`, `engine/src/hostTest/cpp/index_test.cpp`, `engine/src/hostTest/cpp/join_test.cpp`, `engine/src/hostTest/cpp/output_test.cpp`, `engine/src/hostTest/cpp/pair_test.cpp`, `engine/src/hostTest/cpp/reencode_test.cpp`, `engine/src/hostTest/cpp/sample_test.cpp`, `engine/src/hostTest/cpp/smart_test.cpp`, `engine/src/hostTest/cpp/sound_test.cpp`, `engine/src/hostTest/cpp/sync.h`, `engine/src/hostTest/jni/android/bitmap.h`, `engine/src/hostTest/jni/android/log.h`, `engine/src/hostTest/jni/host_jni.cpp`, `app/src/test/java/app/reelseam/CompareTest.kt`, `app/src/test/java/app/reelseam/DecoderTest.kt`, `app/src/test/java/app/reelseam/EditingTest.kt`, `app/src/test/java/app/reelseam/EncoderTest.kt`, `app/src/test/java/app/reelseam/ExportingTest.kt`, `app/src/test/java/app/reelseam/FileSizeTest.kt`, `app/src/test/java/app/reelseam/FormatTest.kt`, `app/src/test/java/app/reelseam/Host.kt`, `app/src/test/java/app/reelseam/ImageSeriesTest.kt`, `app/src/test/java/app/reelseam/LayoutTest.kt`, `app/src/test/java/app/reelseam/MediaPickerTest.kt`, `app/src/test/java/app/reelseam/MoreExportsTest.kt`, `app/src/test/java/app/reelseam/NamedMarkerTest.kt`, `app/src/test/java/app/reelseam/PictureSizeTest.kt`, `app/src/test/java/app/reelseam/PictureViewTest.kt`, `app/src/test/java/app/reelseam/PlaybackTest.kt`, `app/src/test/java/app/reelseam/PrivateDataTest.kt`, `app/src/test/java/app/reelseam/ProjectsTest.kt`, `app/src/test/java/app/reelseam/ScreenTest.kt`, `app/src/test/java/app/reelseam/SoundScreenTest.kt`, `app/src/test/java/app/reelseam/SubtitleTest.kt`, `app/src/test/java/app/reelseam/TimelineArtTest.kt`, `app/src/test/resources/robolectric.properties`, `engine/src/main/cpp/reencode.cpp`, `engine/src/main/cpp/encoder.cpp`, `engine/src/main/cpp/decoder.cpp`
- **Reason, and whether it holds:** Most faults can be found without a phone. The brief requires both kinds of test.
- **Strongest alternative:** Test on a phone only. Gain: no `#ifndef __ANDROID__` in the engine. Cost: each test needs the phone, which is often not connected.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Bugs 1, 10, 23 and 25 have desktop tests. In `decoder_test`, FFmpeg's decoder lays out its pictures as phones do, so every way from the decoder to the encoder is tested without a phone. What differs from the phone is written in `docs/archive/design-check.md`.

### 41. A script runs the phone tests and proves which tests ran on which build

- **Files:** `testclips/phone_tests.py`, `testclips/shipping_tests.py`, `testclips/push.sh`, `app/src/androidTest/java/app/reelseam/ExportTest.kt`, `app/src/androidTest/java/app/reelseam/PlayTest.kt`, `app/src/androidTest/java/app/reelseam/ReceiveTest.kt`, `app/src/androidTest/java/app/reelseam/ReopenTest.kt`, `app/src/androidTest/java/app/reelseam/TimelineSpeedTest.kt`, `engine/src/androidTest/java/app/reelseam/engine/AnimationTest.kt`, `engine/src/androidTest/java/app/reelseam/engine/BlackFramesTest.kt`, `engine/src/androidTest/java/app/reelseam/engine/Clips.kt`, `engine/src/androidTest/java/app/reelseam/engine/CopyTest.kt`, `engine/src/androidTest/java/app/reelseam/engine/EncoderTest.kt`, `engine/src/androidTest/java/app/reelseam/engine/GrabTest.kt`, `engine/src/androidTest/java/app/reelseam/engine/HardwareDecodingTest.kt`, `engine/src/androidTest/java/app/reelseam/engine/ImagesTest.kt`, `engine/src/androidTest/java/app/reelseam/engine/IndexTest.kt`, `engine/src/androidTest/java/app/reelseam/engine/JoinTest.kt`, `engine/src/androidTest/java/app/reelseam/engine/ManyCutsTest.kt`, `engine/src/androidTest/java/app/reelseam/engine/OutputsTest.kt`, `engine/src/androidTest/java/app/reelseam/engine/PhoneDecoder.kt`, `engine/src/androidTest/java/app/reelseam/engine/ReencodeTest.kt`, `engine/src/androidTest/java/app/reelseam/engine/SmartCutTest.kt`, `engine/src/androidTest/java/app/reelseam/engine/SoundTracksTest.kt`, `engine/src/androidTest/java/app/reelseam/engine/Sync.kt`, `engine/src/androidTest/java/app/reelseam/engine/VersionTest.kt`
- **Reason, and whether it holds:** Earlier phone results could not be tied to a commit. The script compares the lists of tests and the content of the files (4a5b5a9, 1a25454).
- **Strongest alternative:** `./gradlew connectedAndroidTest`. Gain: no script. Cost: it removes the app at the end, and with it the user's data, and it does not compare clips and APKs.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** The history of commits 4a5b5a9 to c434076 gives the gaps that it closes. It ran on a real phone in the phase check of Phase 3. Now it also compares the checksums of the FFmpeg libraries in the APK.

### 42. Test clips are made by a script, with the frame number in each picture and a beep each second

- **Files:** `testclips/make.py`, `engine/src/hostTest/cpp/barcode.h`, `engine/src/hostTest/cpp/sync.h`, `engine/src/androidTest/java/app/reelseam/engine/Clips.kt`, `engine/src/androidTest/java/app/reelseam/engine/Sync.kt`, `.gitignore`, `.gitattributes`
- **Reason, and whether it holds:** A test can then read from the result which frame it sees and where each beep is.
- **Strongest alternative:** Real videos. Gain: closer to use. Cost: no exact answer to compare with, large files and unclear rights.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** All suites depend on it. `make.py --check` finds old clips.

### 43. A folder of numbered pictures is read as if it were one MOV file

- **Files:** `engine/src/main/cpp/images.cpp`, `engine/src/main/cpp/images.h`, `engine/src/main/java/app/reelseam/engine/Images.kt`, `app/src/main/java/app/reelseam/ImageSeries.kt`, `app/src/main/java/app/reelseam/ImagePicker.kt`, `engine/src/main/cpp/source.cpp`, `engine/src/main/cpp/jni.cpp`, `engine/src/hostTest/cpp/images_test.cpp`, `app/src/test/java/app/reelseam/ImageSeriesTest.kt`, `engine/src/androidTest/java/app/reelseam/engine/ImagesTest.kt`
- **Reason, and whether it holds:** `images.h`: "so that the rest of the engine needs to know little about them". Stepping, cutting, joining and exporting then work as with any video. One picture is open at a time. In the app, the address of a series is that of its folder with a note at its end, so it fits wherever that of a video fits, also in projects.
- **Strongest alternative:** Turn the pictures into a real video file first. Gain: no code for a file that does not exist. Cost: time and storage before the user sees anything, and a loss of quality or a very large file.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `images_test` and `ImageSeriesTest`. A picture that is missing or damaged is named and does not stop the others. Only 10 other lines of the engine ask whether a source is made of images.

### 44. Subtitles made of text are read completely when a video opens, and the engine writes them anew for each cut

- **Files:** `engine/src/main/cpp/subtitles.cpp`, `engine/src/main/cpp/subtitles.h`, `engine/src/main/java/app/reelseam/engine/Subtitles.kt`, `engine/src/main/cpp/source.cpp`, `engine/src/hostTest/cpp/extras_test.cpp`, `engine/src/test/java/app/reelseam/engine/SubtitlesTest.kt`, `app/src/test/java/app/reelseam/SubtitleTest.kt`, `app/src/main/java/app/reelseam/SubtitleSheet.kt`
- **Reason, and whether it holds:** Text is small. A line that a cut goes through must be shortened, and one that began before the cut must still be shown. That is only possible if all lines are known.
- **Strongest alternative:** Copy the packets, as with sound. Gain: less code. Cost: lines at cuts start or end at the wrong time, and MKV and MP4 write them differently.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `extras_test` reads the lines of the results again, after cuts and in all three file types. `SubtitlesTest` checks which tracks a result has.

### 45. The text of added subtitle files is kept in the project, and a project has a largest size

- **Files:** `app/src/main/java/app/reelseam/ProjectStore.kt`, `engine/src/main/java/app/reelseam/engine/Project.kt`, `engine/src/main/java/app/reelseam/engine/Subtitles.kt`, `app/src/main/java/app/reelseam/EditorViewModel.kt`, `app/src/test/java/app/reelseam/ProjectsTest.kt`
- **Reason, and whether it holds:** The text is in the project, so that it cannot get lost and needs no permission. That reason holds. Reading stops at 10 MB (`MAX_PROJECT`), so that the app does not load a huge file that is no project. At the review, saving did not know this limit: the app saved a project that it could not open again. Before Phase 4, a project held only a few numbers and could not get so large.
- **Strongest alternative:** Saving checks the same limit. If the project is too large, the app says so, names the subtitle files as the cause, and saves nothing. Reading says "This project is too large" instead of "This is not a video file".
- **Verdict:** `change`
- **Gain:** reliability. The user learns it while the edit is still open, not when they need the project again.
- **Risk:** low. Only projects above 10 MB are affected. Usual subtitle files have less than 0.5 MB.
- **Behavior affected:** saving a project above 10 MB gives a message. Nothing else.
- **Files to change:** `ProjectStore.kt`, `EditorViewModel.kt` (its error message for saving), a new test in `ProjectsTest.kt`, and bug 27 in `BUGS.md` and `BUGS_FIXED.md`.
- **What happened:** The user first chose "Later". An open bug prevents the end of the phase, which the question had not said, so they were asked again and chose "Correct it now" (25 December 2026). Done in `3a25acd`. The new test `ProjectsTest.aProjectThatWouldBeTooLargeToOpenIsNotSaved` failed before the change. After it, `ProjectsTest` and `SubtitleTest` passed.
- **Evidence:** Shown by a trial at `06df435` (desktop, temporary test, not committed). Three added SRT files of 3.9 MB each, which the app allows, gave a project of 12,218,237 bytes. The app said "Saved as much.reelseam." and had no unsaved changes. Opening it again gave "This is not a video file that this app can read, or it is damaged."

### 46. A new file says nothing about the original unless the app knows the kind of fact, and the place is left out by default

- **Files:** `engine/src/main/java/app/reelseam/engine/Details.kt`, `engine/src/main/java/app/reelseam/engine/Edit.kt`, `engine/src/main/cpp/describe.cpp`, `engine/src/main/cpp/describe.h`, `engine/src/main/cpp/output.cpp`, `engine/src/main/cpp/output.h`, `app/src/main/java/app/reelseam/FactSettings.kt`, `app/src/main/java/app/reelseam/InfoSheet.kt`, `engine/src/hostTest/cpp/extras_test.cpp`, `engine/src/test/java/app/reelseam/engine/DetailsTest.kt`, `app/src/test/java/app/reelseam/PrivateDataTest.kt`
- **Reason, and whether it holds:** `ROADMAP.md` asks that private data does not leave the phone by accident. A list of what is kept is safer than a list of what is removed: a new kind of tag that nobody knows stays out. The place is private for most users, also in subtitles of drones.
- **Strongest alternative:** Copy all tags and remove the known private ones. Gain: nothing gets lost. Cost: what the app does not know leaks.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `PrivateDataTest.thePlaceIsLeftOutUnlessTheUserWantsIt`, and `extras_test`, which searches the finished files for the place. The list of what each file type can store is checked by `extras_test`.

### 47. The app also offers file types in which Android's own reader does not find everything, and says so before

- **Files:** `engine/src/main/java/app/reelseam/engine/Container.kt`, `engine/src/main/java/app/reelseam/engine/Edit.kt`, `app/src/main/java/app/reelseam/ExportSheet.kt`, `engine/src/androidTest/java/app/reelseam/engine/OutputsTest.kt`, `engine/src/androidTest/java/app/reelseam/engine/SoundTracksTest.kt`
- **Reason, and whether it holds:** The user decided it ("offer the warning"). Other players read these files. What Android finds is a table in `Container.kt`.
- **Strongest alternative:** Offer only what Android finds. Gain: no table and no warnings. Cost: no FLV at all and no HEVC in TS files, although the brief asks for these file types.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `OutputsTest` compares the table with what the phone finds, for each pair.

### 48. Four encoders in the app stand beside the phone's, and two of them always look at the whole video first if there is a bitrate

- **Files:** `engine/src/main/cpp/encoder.cpp`, `engine/src/main/cpp/encoder.h`, `engine/src/main/java/app/reelseam/engine/VideoSettings.kt`, `app/src/main/java/app/reelseam/EncoderSettings.kt`, `engine/ffmpeg/build.sh`, `engine/src/hostTest/cpp/encoder_test.cpp`, `app/src/test/java/app/reelseam/EncoderTest.kt`, `engine/src/androidTest/java/app/reelseam/engine/EncoderTest.kt`
- **Reason, and whether it holds:** The brief asks for x264, x265, SVT-AV1 and libvpx: the same result on every phone, 10 bits and HDR, and AV1 and VP9 on phones without a chip for them. `encoder.h` gives the reason for two passes: with one, x265 made a video of 12 seconds 22 % too large, and libvpx 12 % too small.
- **Strongest alternative:** x264 and the phone's encoders only. Gain: smaller libraries and fewer settings. Cost: it breaks the brief, and phones without a chip for AV1 or VP9 could not make them.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `encoder_test` and `EncoderTest` on desktop and phone. Bitrates are at most 6.2 % off. The four encoders add 13 MB to the libraries.

### 49. A file of a chosen size is made by trying again with fewer bits, at most three times

- **Files:** `engine/src/main/java/app/reelseam/engine/FileSize.kt`, `app/src/main/java/app/reelseam/ExportManager.kt`, `app/src/main/java/app/reelseam/EncoderSettings.kt`, `app/src/test/java/app/reelseam/FileSizeTest.kt`
- **Reason, and whether it holds:** No encoder meets a size exactly, and the user must never get a larger file than chosen. If the third try is too large as well, nothing is saved and the app says why.
- **Strongest alternative:** One try with a large reserve. Gain: never a second export. Cost: every file is much smaller, and so worse, than it could be.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `FileSizeTest`: 81 to 99 % of the chosen size, with every encoder and file type. On the phone 94 to 99 % in the first try.

### 50. Before an export with the phone's decoder, the app compares some frames with software, and a wrong decoder is not used again

- **Files:** `engine/src/main/cpp/decoder.cpp`, `engine/src/main/cpp/decoder.h`, `engine/src/main/java/app/reelseam/engine/HardwareDecoding.kt`, `app/src/main/java/app/reelseam/PhoneDecoders.kt`, `app/src/main/java/app/reelseam/ExportManager.kt`, `app/src/test/java/app/reelseam/DecoderTest.kt`, `engine/src/androidTest/java/app/reelseam/engine/HardwareDecodingTest.kt`
- **Reason, and whether it holds:** Decoders differ between phones, and the app was tested on two only. Up to 48 frames of each video are compared. If the decoder fails, no file stays and the app offers the same export with software. It never switches without a word, so the user knows what made the file.
- **Strongest alternative:** Trust the decoder. Gain: exports start a moment earlier. Cost: a wrong picture in the file that nobody notices.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `DecoderTest.aDecoderThatShowsSomethingWrongIsNotUsedAgain`, `.aDecoderThatFailsLeavesNoFileAndSoftwareIsOffered`, and `HardwareDecodingTest.whatGoesWrongIsNoticed` on both phones.

### 51. A picture that keeps its size, bits and colors goes from the decoder to the encoder without a copy

- **Files:** `engine/src/main/cpp/reencode.cpp`, `engine/src/main/cpp/decoder.cpp`, `engine/src/main/cpp/decoder.h`, `engine/src/hostTest/cpp/decoder_test.cpp`, `engine/src/androidTest/java/app/reelseam/engine/HardwareDecodingTest.kt`
- **Reason, and whether it holds:** The first version brought every picture into the layout of software and back. That cost much of the energy that the phone's decoder saves.
- **Strongest alternative:** One layout for all pictures. Gain: one way instead of several. Cost: see the evidence.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `docs/archive/phase-4-checks.md`, Part D: HEVC in 4K needed 0.065 J per frame before and 0.038 J after, with 10 bits 0.137 and 0.051 J. These are means of two long runs in alternating order, not 7 short ones, as the rule for battery asks. `decoder_test` checks every way with 115 videos.

### 52. The engine writes GIF and WebP files and tells their size beforehand from a few frames

- **Files:** `engine/src/main/cpp/animation.cpp`, `engine/src/main/cpp/animation.h`, `engine/src/main/java/app/reelseam/engine/Animation.kt`, `app/src/main/java/app/reelseam/MoreExports.kt`, `engine/src/hostTest/cpp/animation_test.cpp`, `engine/src/androidTest/java/app/reelseam/engine/AnimationTest.kt`, `app/src/test/java/app/reelseam/MoreExportsTest.kt`
- **Reason, and whether it holds:** A GIF file gets large quickly, so the user has to know the size before. FFmpeg does the encoding. Each frame is shown as long as in the video.
- **Strongest alternative:** Android's own classes. They cannot write GIF or animated WebP files. For the size: make the whole file first. Cost: the user waits after each change of a setting.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `animation_test`: the expected size is 0.96 to 1.03 times the real one, and each of 124 clips shows the right frame at each moment.

### 53. Small pictures and the waveform are made for the visible part only, on a slow thread of their own, and kept in at most 64 MB of files

- **Files:** `app/src/main/java/app/reelseam/TimelineArt.kt`, `app/src/main/java/app/reelseam/ArtCache.kt`, `app/src/main/java/app/reelseam/TimelineView.kt`, `engine/src/main/cpp/decoder.cpp`, `engine/src/main/java/app/reelseam/engine/Loudness.kt`, `app/src/test/java/app/reelseam/TimelineArtTest.kt`, `app/src/androidTest/java/app/reelseam/TimelineSpeedTest.kt`
- **Reason, and whether it holds:** Playing and stepping come first. A small picture is a keyframe of the edit near its place, which needs no other frames. Only with fewer than 8 frames in each, or without a keyframe in the part, the frame itself is decoded, as a keyframe from elsewhere showed what was not there (bug 33). Files in the cache folder survive a restart, and Android may delete them. Their names say nothing about the video.
- **Strongest alternative:** Make everything when a video opens. Gain: simpler code. Cost: minutes of work for long videos, most of it never seen.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `TimelineSpeedTest` on the phone, 4K video of 20 minutes: a step took 26 ms with them and 23.5 ms without, a jump 170 and 178 ms, and no picture was dropped while playing.

### 54. Markers are points between frames, and markers with a name are the chapters of the file

- **Files:** `engine/src/main/java/app/reelseam/engine/Draft.kt`, `engine/src/main/java/app/reelseam/engine/Timeline.kt`, `engine/src/main/java/app/reelseam/engine/Project.kt`, `app/src/main/java/app/reelseam/GoToPanel.kt`, `app/src/main/java/app/reelseam/Snapping.kt`, `engine/src/test/java/app/reelseam/engine/DraftTest.kt`, `app/src/test/java/app/reelseam/NamedMarkerTest.kt`
- **Reason, and whether it holds:** The user decided the first part, as in Avidemux: "Set end" does not take the frame that is shown. Two markers at one place can then mark nothing. One kind of marker serves for finding places and for chapters, so that a cut moves both in the same way.
- **Strongest alternative:** The end marker belongs to the marked part, as in Phase 3. Gain: no new project version. Cost: against the decision of the user.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `DraftTest.namedMarkersMoveWithTheirSegment` compares the frame of each name after every possible move. `ProjectTest` opens older projects with the same frames marked.

### 55. The app has its own list of the videos on the phone, beside the pickers of Android

- **Files:** `app/src/main/java/app/reelseam/MediaPicker.kt`, `app/src/main/AndroidManifest.xml`, `app/src/test/java/app/reelseam/MediaPickerTest.kt`, `testclips/shipping_tests.py`
- **Reason, and whether it holds:** The user asked for it, with the choice between all videos, some, or none. The pickers of Android stay and need no permission. A version without the list only has to leave out the permissions in the manifest.
- **Strongest alternative:** Only the photo picker of Android. Gain: no permission and one file less. Cost: against the wish of the user.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `MediaPickerTest`, 12 tests for Android 10 to 17, and `shipping_tests.py` with Android's own questions on the phone.

### 56. What the user chooses for the app is in its settings, and what belongs to one edit is in the edit

- **Files:** `app/src/main/java/app/reelseam/Settings.kt`, `engine/src/main/java/app/reelseam/engine/Draft.kt`, `engine/src/main/java/app/reelseam/engine/Project.kt`, `app/src/main/java/app/reelseam/EditorViewModel.kt`, `app/src/main/java/app/reelseam/PhoneDecoders.kt`
- **Reason, and whether it holds:** `Settings.kt`: "What belongs to an edit is in its draft instead". The way to encode can be both: the settings hold the usual way, and an edit can have its own. The phone's decoder is a matter of the phone, so projects do not hold it.
- **Strongest alternative:** Everything in the settings. Gain: one place. Cost: opening an old project would export it in another way than before.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `EncoderTest.settingsCanBeKeptForEveryVideo`, `.aProjectKeepsItsSettings` and `DecoderTest.theChoiceIsRememberedAndTheResultIsTheSame`.

### 57. Comparing an export with its original uses a second store of still pictures, and both decoders close with the comparison

- **Files:** `app/src/main/java/app/reelseam/Comparison.kt`, `app/src/main/java/app/reelseam/CompareScreen.kt`, `app/src/main/java/app/reelseam/Stills.kt`, `app/src/main/java/app/reelseam/EditorViewModel.kt`, `app/src/test/java/app/reelseam/CompareTest.kt`
- **Reason, and whether it holds:** A second store is right: the editor keeps its pictures while the user compares, and both videos have a decoder. At the review, only the decoder of the new file was closed when the comparison ended (`endComparison`). That of the original stayed, with up to 160 MB of pictures, until its video was closed. No reason was written down.
- **Strongest alternative:** Close both decoders when the comparison ends.
- **Verdict:** `change`
- **Gain:** resources. Up to 160 MB of pictures, and what the decoder itself needs. With less free memory, Android stops the app sooner, and encoders such as SVT-AV1 may not get enough.
- **Risk:** low. The next comparison opens the original again, for one frame.
- **Behavior affected:** none that the user can see.
- **Files to change:** `Stills.kt`, `EditorViewModel.kt`, and a new test in `CompareTest.kt`.
- **What happened:** The user chose it on 24 December 2026. Done in `7c3ad03`. The new test `CompareTest.noDecoderStaysOpen` failed before the change. After it, `CompareTest` and `PictureViewTest` passed.
- **Evidence:** Shown in the code, and by a trial at `06df435` (temporary test, not committed) with a 1080p video of 50 frames: 0 decoders before comparing, 2 while comparing, 1 after it. The number does not vary and is the same on a phone, as the same Kotlin code runs there. Desktop only, one run: the app had 980 MB in use after the comparison, and 704 MB when that decoder was closed too.

### 58. The app asks before it starts an encoder that needs more memory than is free

- **Files:** `engine/src/main/java/app/reelseam/engine/VideoSettings.kt`, `app/src/main/java/app/reelseam/EncoderSettings.kt`, `app/src/test/java/app/reelseam/EncoderTest.kt`, `app/src/test/java/app/reelseam/FormatTest.kt`
- **Reason, and whether it holds:** Android stops an app that takes too much memory, and the export is lost. How much each encoder needs for each pixel was measured on a phone.
- **Strongest alternative:** Refuse such an export. Gain: it never fails in this way. Cost: the numbers are only about right, and Android can often free memory.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `EncoderTest.anEncoderThatNeedsTooMuchMemoryIsNotStartedWithoutAsking`, `FormatTest.encodersThatNeedMuchMemory`.

### 59. Messages and panels lie over the controls and never change the place or size of the picture

- **Files:** `app/src/main/java/app/reelseam/Messages.kt`, `app/src/main/java/app/reelseam/GoToPanel.kt`, `app/src/main/java/app/reelseam/EditorScreen.kt`, `app/src/main/java/app/reelseam/Picture.kt`, `app/src/main/java/app/reelseam/PictureSize.kt`, `app/src/test/java/app/reelseam/LayoutTest.kt`, `app/src/test/java/app/reelseam/PictureSizeTest.kt`
- **Reason, and whether it holds:** The brief asks for more room for the picture. In 0.3.0 a message pushed it and made it smaller, while the user was looking at it.
- **Strongest alternative:** The snackbar of Material. Gain: no code of our own. Cost: it shows one message at a time, but the progress of an export and a warning can be there together.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `LayoutTest.nothingMovesThePictureInPortrait` and `…InLandscape`.

### 60. A few small rules exist in C++ and in Kotlin

- **Files:** `engine/src/main/cpp/output.h`, `engine/src/main/cpp/encoder.h`, `engine/src/main/java/app/reelseam/engine/Container.kt`, `engine/src/main/java/app/reelseam/engine/VideoSettings.kt`, `engine/src/main/java/app/reelseam/engine/HardwareDecoding.kt`, `engine/src/main/cpp/decoder.cpp`, `engine/src/androidTest/java/app/reelseam/engine/OutputsTest.kt`, `engine/src/androidTest/java/app/reelseam/engine/HardwareDecodingTest.kt`
- **Reason, and whether it holds:** They are `isRaw` and `storesLook` (one line each), `takesTwoPasses`, and which decoder of the phone FFmpeg takes. The engine decides what is done. The screen needs the answer without waiting, or before a file is open. For the decoder, FFmpeg gives only an error, but the user has to read the reason.
- **Strongest alternative:** Ask the engine through JNI each time, as in decision 17. Gain: each rule exists once. Cost: a native function for each line, and FFmpeg has none that tells which decoder it would take.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Unlike decision 17, both copies are used, and the tests hold them against what the engine does: `OutputsTest` holds `storesLook` against the finished files, and `HardwareDecodingTest` runs each decoder that Kotlin promises. For two passes each copy has a test of its own (`encoder_test` and `EncoderTest`); there, Kotlin only writes the text.

### Seen, but not proposed

- Seven places in the engine make an empty picture with the same four lines. That is how a file is split into helpers, and no fault came from it.
- Pictures are fitted between black borders in four places (exports, images, GIF and WebP, contact sheets). Each has another layout of the pixels and rounds in its own way, so one function would not be simpler.
- The folders for exports and the names of the APKs still say "ReelSeam". The change to the new name is a task of its own.

## 4. Questions for the user

1. **What should the app do if a file cannot be read to its end while it is being opened?** (decision 8, Phase 3)
   - Answer (24 December 2026): if the storage fails, do not open the file and say why. If the file itself is cut off or damaged, open what can be read.
2. **Should a later version be a small release build?** (decision 38, Phase 3)
   - Answer (24 December 2026): yes, in Phase 4. From then on, each release on GitHub has both the debug and the shipping APK.
3. **Should decisions 20 and 31 be measured on a phone in this phase?** Both need a trial version on the phone.
   - Answer (24 December 2026): now, and on both phones. The results are in the two decisions.
4. **What to do with decisions 45 and 57?**
   - Answer: change both, see there.

The list of tests in `README.md` misses no test of the project. `smart_test` and `SmartCutTest` are named as experiments.

## 5. Test commands and results

The review changed no code and ran none of the project's tests. Its trial ran on `06df435` in a temporary worktree, which has been removed:

| Trial | Result |
|---|---|
| `./gradlew :app:testDebugUnitTest --tests 'app.reelseam.Trial*' -PrequireHostTests`, two temporary tests | Decisions 45 and 57 |

### After the improvement

On `3a25acd`, the last commit that changed code, with nothing uncommitted. The computer's FFmpeg has `libavcodec` 63.24.100.

| Command | Passed | Failed | Skipped | Not applicable |
|---|---|---|---|---|
| `./gradlew :app:assembleDebug` | built | | | |
| `python testclips/make.py --check` | 480 clips | 0 | 0 | |
| `engine/src/hostTest/run.sh library` | built | | | |
| `./gradlew testDebugUnitTest :app:lintDebug :engine:lintDebug --parallel --continue -PrequireHostTests`. The old results were deleted first, so every test ran | 240: 161 of the app, 79 of the engine. Lint: 0 errors, 12 warnings | 0 | 0 | |
| `run.sh index_test`, `copy_test`, `grab_test`, `reencode_test`, `output_test`, `extras_test`, `animation_test` | 124 clips each | 0 | 0 | 0 |
| `run.sh join_test` | 116 | 0 | 0 | 8 |
| `run.sh decoder_test` | 115 | 0 | 0 | 9 |
| `run.sh pair_test` | 24 | 0 | 0 | 2 |
| `run.sh encoder_test` | 42 | 0 | 0 | 0 |
| `run.sh sound_test` | 15 | 0 | 0 | 0 |
| `run.sh images_test` | 11 | 0 | 0 | 0 |
| `run.sh sample_test` | 7 | 0 | 0 | 0 |
| `run.sh black_test` | 3 | 0 | 0 | 0 |

`output_test` was started twice. The first time, the linker stopped with "ld returned 1 exit status" while three other tests were being built, so the test did not run. Alone, it was built and passed.

`README.md` misses none of the tests. The tests that need a phone are part of the phase check. No new idea came up during the improvement.

## 6. Files read

The scope command gives 210 files. To read: 210. Read: 210. Not read: 0.

172 of them changed since `eda1aea`: 81 are new, 91 are changed, none was deleted or renamed. The other 38 were read again because they use what changed.

`Languages.kt` (a searchable list of language names and codes) and `Theme.kt` (always dark, as a bright surround makes it harder to judge a picture) hold no decision of their own.

No untracked files were left out, as there were none. No file in the scope had uncommitted edits. The ignored files are build output, test clips, APKs, `local.properties` and `.handoff/`.

| File | |
|---|---|
| `.gitattributes` | read |
| `.gitignore` | read |
| `app/build.gradle.kts` | read |
| `app/proguard-rules.pro` | read |
| `app/src/androidTest/java/app/reelseam/ExportTest.kt` | read |
| `app/src/androidTest/java/app/reelseam/PlayTest.kt` | read |
| `app/src/androidTest/java/app/reelseam/ReceiveTest.kt` | read |
| `app/src/androidTest/java/app/reelseam/ReopenTest.kt` | read |
| `app/src/androidTest/java/app/reelseam/TimelineSpeedTest.kt` | read |
| `app/src/check/res/drawable/ic_launcher_background.xml` | read |
| `app/src/check/res/values/strings.xml` | read |
| `app/src/main/AndroidManifest.xml` | read |
| `app/src/main/java/app/reelseam/AboutScreen.kt` | read |
| `app/src/main/java/app/reelseam/App.kt` | read |
| `app/src/main/java/app/reelseam/ArtCache.kt` | read |
| `app/src/main/java/app/reelseam/CompareScreen.kt` | read |
| `app/src/main/java/app/reelseam/Comparison.kt` | read |
| `app/src/main/java/app/reelseam/ContactSheet.kt` | read |
| `app/src/main/java/app/reelseam/DiagnosticLog.kt` | read |
| `app/src/main/java/app/reelseam/EditPlayer.kt` | read |
| `app/src/main/java/app/reelseam/EditorScreen.kt` | read |
| `app/src/main/java/app/reelseam/EditorViewModel.kt` | read |
| `app/src/main/java/app/reelseam/EncoderSettings.kt` | read |
| `app/src/main/java/app/reelseam/ExportManager.kt` | read |
| `app/src/main/java/app/reelseam/ExportService.kt` | read |
| `app/src/main/java/app/reelseam/ExportSheet.kt` | read |
| `app/src/main/java/app/reelseam/FactSettings.kt` | read |
| `app/src/main/java/app/reelseam/Format.kt` | read |
| `app/src/main/java/app/reelseam/FullScreen.kt` | read |
| `app/src/main/java/app/reelseam/GoToPanel.kt` | read |
| `app/src/main/java/app/reelseam/ImagePicker.kt` | read |
| `app/src/main/java/app/reelseam/ImageSeries.kt` | read |
| `app/src/main/java/app/reelseam/InfoSheet.kt` | read |
| `app/src/main/java/app/reelseam/LookSettings.kt` | read |
| `app/src/main/java/app/reelseam/MainActivity.kt` | read |
| `app/src/main/java/app/reelseam/MediaPicker.kt` | read |
| `app/src/main/java/app/reelseam/Messages.kt` | read |
| `app/src/main/java/app/reelseam/MoreExports.kt` | read |
| `app/src/main/java/app/reelseam/PhoneDecoders.kt` | read |
| `app/src/main/java/app/reelseam/Picture.kt` | read |
| `app/src/main/java/app/reelseam/PictureSize.kt` | read |
| `app/src/main/java/app/reelseam/PictureZoom.kt` | read |
| `app/src/main/java/app/reelseam/PlayedSound.kt` | read |
| `app/src/main/java/app/reelseam/ProjectStore.kt` | read |
| `app/src/main/java/app/reelseam/Settings.kt` | read |
| `app/src/main/java/app/reelseam/Snapping.kt` | read |
| `app/src/main/java/app/reelseam/SoundSheet.kt` | read |
| `app/src/main/java/app/reelseam/Stills.kt` | read |
| `app/src/main/java/app/reelseam/SubtitleSheet.kt` | read |
| `app/src/main/java/app/reelseam/Theme.kt` | read |
| `app/src/main/java/app/reelseam/TimelineArt.kt` | read |
| `app/src/main/java/app/reelseam/TimelineView.kt` | read |
| `app/src/main/java/app/reelseam/Videos.kt` | read |
| `app/src/main/java/app/reelseam/Viewport.kt` | read |
| `app/src/main/res/values/strings.xml` | read |
| `app/src/main/res/values/themes.xml` | read |
| `app/src/test/java/app/reelseam/CompareTest.kt` | read |
| `app/src/test/java/app/reelseam/DecoderTest.kt` | read |
| `app/src/test/java/app/reelseam/EditingTest.kt` | read |
| `app/src/test/java/app/reelseam/EncoderTest.kt` | read |
| `app/src/test/java/app/reelseam/ExportingTest.kt` | read |
| `app/src/test/java/app/reelseam/FileSizeTest.kt` | read |
| `app/src/test/java/app/reelseam/FormatTest.kt` | read |
| `app/src/test/java/app/reelseam/Host.kt` | read |
| `app/src/test/java/app/reelseam/ImageSeriesTest.kt` | read |
| `app/src/test/java/app/reelseam/LayoutTest.kt` | read |
| `app/src/test/java/app/reelseam/MediaPickerTest.kt` | read |
| `app/src/test/java/app/reelseam/MoreExportsTest.kt` | read |
| `app/src/test/java/app/reelseam/NamedMarkerTest.kt` | read |
| `app/src/test/java/app/reelseam/PictureSizeTest.kt` | read |
| `app/src/test/java/app/reelseam/PictureViewTest.kt` | read |
| `app/src/test/java/app/reelseam/PlaybackTest.kt` | read |
| `app/src/test/java/app/reelseam/PrivateDataTest.kt` | read |
| `app/src/test/java/app/reelseam/ProjectsTest.kt` | read |
| `app/src/test/java/app/reelseam/ScreenTest.kt` | read |
| `app/src/test/java/app/reelseam/SoundScreenTest.kt` | read |
| `app/src/test/java/app/reelseam/SubtitleTest.kt` | read |
| `app/src/test/java/app/reelseam/TimelineArtTest.kt` | read |
| `app/src/test/resources/robolectric.properties` | read |
| `build.gradle.kts` | read |
| `engine/build.gradle.kts` | read |
| `engine/consumer-rules.pro` | read |
| `engine/ffmpeg/build.sh` | read |
| `engine/ffmpeg/patches/0001-mediacodecenc-input-layout.patch` | read |
| `engine/ffmpeg/patches/0002-mediacodec-av1-ten-bits.patch` | read |
| `engine/ffmpeg/patches/0003-mediacodecenc-keep-keyframes.patch` | read |
| `engine/ffmpeg/patches/0004-mediacodecdec-ten-bits.patch` | read |
| `engine/src/androidTest/java/app/reelseam/engine/AnimationTest.kt` | read |
| `engine/src/androidTest/java/app/reelseam/engine/BlackFramesTest.kt` | read |
| `engine/src/androidTest/java/app/reelseam/engine/Clips.kt` | read |
| `engine/src/androidTest/java/app/reelseam/engine/CopyTest.kt` | read |
| `engine/src/androidTest/java/app/reelseam/engine/EncoderTest.kt` | read |
| `engine/src/androidTest/java/app/reelseam/engine/GrabTest.kt` | read |
| `engine/src/androidTest/java/app/reelseam/engine/HardwareDecodingTest.kt` | read |
| `engine/src/androidTest/java/app/reelseam/engine/ImagesTest.kt` | read |
| `engine/src/androidTest/java/app/reelseam/engine/IndexTest.kt` | read |
| `engine/src/androidTest/java/app/reelseam/engine/JoinTest.kt` | read |
| `engine/src/androidTest/java/app/reelseam/engine/ManyCutsTest.kt` | read |
| `engine/src/androidTest/java/app/reelseam/engine/OutputsTest.kt` | read |
| `engine/src/androidTest/java/app/reelseam/engine/PhoneDecoder.kt` | read |
| `engine/src/androidTest/java/app/reelseam/engine/ReencodeTest.kt` | read |
| `engine/src/androidTest/java/app/reelseam/engine/SmartCutTest.kt` | read |
| `engine/src/androidTest/java/app/reelseam/engine/SoundTracksTest.kt` | read |
| `engine/src/androidTest/java/app/reelseam/engine/Sync.kt` | read |
| `engine/src/androidTest/java/app/reelseam/engine/VersionTest.kt` | read |
| `engine/src/hostTest/cpp/animation_test.cpp` | read |
| `engine/src/hostTest/cpp/barcode.h` | read |
| `engine/src/hostTest/cpp/black_test.cpp` | read |
| `engine/src/hostTest/cpp/copy_test.cpp` | read |
| `engine/src/hostTest/cpp/decoder_test.cpp` | read |
| `engine/src/hostTest/cpp/encoder_test.cpp` | read |
| `engine/src/hostTest/cpp/extras_test.cpp` | read |
| `engine/src/hostTest/cpp/grab_test.cpp` | read |
| `engine/src/hostTest/cpp/helpers.h` | read |
| `engine/src/hostTest/cpp/images_test.cpp` | read |
| `engine/src/hostTest/cpp/index_test.cpp` | read |
| `engine/src/hostTest/cpp/join_test.cpp` | read |
| `engine/src/hostTest/cpp/output_test.cpp` | read |
| `engine/src/hostTest/cpp/pair_test.cpp` | read |
| `engine/src/hostTest/cpp/reencode_test.cpp` | read |
| `engine/src/hostTest/cpp/sample_test.cpp` | read |
| `engine/src/hostTest/cpp/smart_test.cpp` | read |
| `engine/src/hostTest/cpp/sound_test.cpp` | read |
| `engine/src/hostTest/cpp/sync.h` | read |
| `engine/src/hostTest/jni/android/bitmap.h` | read |
| `engine/src/hostTest/jni/android/log.h` | read |
| `engine/src/hostTest/jni/host_jni.cpp` | read |
| `engine/src/hostTest/run.sh` | read |
| `engine/src/main/cpp/CMakeLists.txt` | read |
| `engine/src/main/cpp/animation.cpp` | read |
| `engine/src/main/cpp/animation.h` | read |
| `engine/src/main/cpp/audio.cpp` | read |
| `engine/src/main/cpp/audio.h` | read |
| `engine/src/main/cpp/bitstream.cpp` | read |
| `engine/src/main/cpp/bitstream.h` | read |
| `engine/src/main/cpp/black.cpp` | read |
| `engine/src/main/cpp/black.h` | read |
| `engine/src/main/cpp/common.h` | read |
| `engine/src/main/cpp/decoder.cpp` | read |
| `engine/src/main/cpp/decoder.h` | read |
| `engine/src/main/cpp/describe.cpp` | read |
| `engine/src/main/cpp/describe.h` | read |
| `engine/src/main/cpp/encoder.cpp` | read |
| `engine/src/main/cpp/encoder.h` | read |
| `engine/src/main/cpp/fd_io.cpp` | read |
| `engine/src/main/cpp/fd_io.h` | read |
| `engine/src/main/cpp/flac.cpp` | read |
| `engine/src/main/cpp/flac.h` | read |
| `engine/src/main/cpp/grab.cpp` | read |
| `engine/src/main/cpp/grab.h` | read |
| `engine/src/main/cpp/images.cpp` | read |
| `engine/src/main/cpp/images.h` | read |
| `engine/src/main/cpp/jni.cpp` | read |
| `engine/src/main/cpp/join.cpp` | read |
| `engine/src/main/cpp/join.h` | read |
| `engine/src/main/cpp/output.cpp` | read |
| `engine/src/main/cpp/output.h` | read |
| `engine/src/main/cpp/reencode.cpp` | read |
| `engine/src/main/cpp/reencode.h` | read |
| `engine/src/main/cpp/remux.cpp` | read |
| `engine/src/main/cpp/remux.h` | read |
| `engine/src/main/cpp/render.cpp` | read |
| `engine/src/main/cpp/render.h` | read |
| `engine/src/main/cpp/sound.cpp` | read |
| `engine/src/main/cpp/sound.h` | read |
| `engine/src/main/cpp/soundwrite.cpp` | read |
| `engine/src/main/cpp/soundwrite.h` | read |
| `engine/src/main/cpp/source.cpp` | read |
| `engine/src/main/cpp/source.h` | read |
| `engine/src/main/cpp/subtitles.cpp` | read |
| `engine/src/main/cpp/subtitles.h` | read |
| `engine/src/main/java/app/reelseam/engine/Animation.kt` | read |
| `engine/src/main/java/app/reelseam/engine/BlackFrames.kt` | read |
| `engine/src/main/java/app/reelseam/engine/Container.kt` | read |
| `engine/src/main/java/app/reelseam/engine/CopyPlan.kt` | read |
| `engine/src/main/java/app/reelseam/engine/Details.kt` | read |
| `engine/src/main/java/app/reelseam/engine/Draft.kt` | read |
| `engine/src/main/java/app/reelseam/engine/Edit.kt` | read |
| `engine/src/main/java/app/reelseam/engine/FileSize.kt` | read |
| `engine/src/main/java/app/reelseam/engine/FrameIndex.kt` | read |
| `engine/src/main/java/app/reelseam/engine/HardwareDecoding.kt` | read |
| `engine/src/main/java/app/reelseam/engine/Images.kt` | read |
| `engine/src/main/java/app/reelseam/engine/Languages.kt` | read |
| `engine/src/main/java/app/reelseam/engine/Loudness.kt` | read |
| `engine/src/main/java/app/reelseam/engine/Native.kt` | read |
| `engine/src/main/java/app/reelseam/engine/Project.kt` | read |
| `engine/src/main/java/app/reelseam/engine/Sound.kt` | read |
| `engine/src/main/java/app/reelseam/engine/Subtitles.kt` | read |
| `engine/src/main/java/app/reelseam/engine/Timeline.kt` | read |
| `engine/src/main/java/app/reelseam/engine/VideoSettings.kt` | read |
| `engine/src/main/java/app/reelseam/engine/VideoSource.kt` | read |
| `engine/src/test/java/app/reelseam/engine/CopyPlanTest.kt` | read |
| `engine/src/test/java/app/reelseam/engine/DetailsTest.kt` | read |
| `engine/src/test/java/app/reelseam/engine/DraftTest.kt` | read |
| `engine/src/test/java/app/reelseam/engine/FakeFootage.kt` | read |
| `engine/src/test/java/app/reelseam/engine/FrameIndexTest.kt` | read |
| `engine/src/test/java/app/reelseam/engine/FrameRateTest.kt` | read |
| `engine/src/test/java/app/reelseam/engine/ProjectTest.kt` | read |
| `engine/src/test/java/app/reelseam/engine/SoundTest.kt` | read |
| `engine/src/test/java/app/reelseam/engine/SubtitlesTest.kt` | read |
| `engine/src/test/java/app/reelseam/engine/TimelineTest.kt` | read |
| `gradle.properties` | read |
| `gradle/libs.versions.toml` | read |
| `gradle/wrapper/gradle-wrapper.properties` | read |
| `settings.gradle.kts` | read |
| `testclips/make.py` | read |
| `testclips/phone_tests.py` | read |
| `testclips/push.sh` | read |
| `testclips/shipping_tests.py` | read |
| `tools/release.py` | read |

## 7. Decisions of Phase 6

Sections 1 to 6 are the review of 25 December 2026. These decisions came after it.

### 61. A transition belongs to the segment that it leads to, and the timeline counts the frames of both segments once

- **Files:** `Transition.kt`, `Timeline.kt`, `Draft.kt` in `engine/src/main/java/app/reelseam/engine`
- **Decision:** `Segment.transition` says how a segment follows the one before it. The two overlap for that time, so the edit gets shorter. A frame of the edit in a transition
  belongs to the segment that ends, and `SourceFrame.mix` says what is seen with it. The frames in a transition are those of the video that has more of them there; two photos get 30 per second.
- **Reason:** All that uses segments (exports, undo, projects, the clipboard) carries transitions without a second list that has to stay in step. Each frame of the edit still belongs to exactly one segment.
- **Edit steps count in places:** a place counts all frames of all segments, also those that a transition hides. A step runs on places, as it did before there were transitions, and then the numbers go
  back to frames. A transition whose segments get another neighbor, or no longer have room, goes away in the same step, and the app says so.
- **Limits:** 40 ms to 10 s, and each segment is seen alone for at least 40 ms. So a transition is always a little shorter than the shorter segment, and each segment has a frame of its own.
- **Rejected:** a list of transitions beside the segments (each step would have to repair it); counting hidden frames as frames of the edit (each step forward, each picture export and each time would need an exception).
- **Known limit:** projects count frames in transitions, so `transitionTimes` must never change.
- **Evidence:** `TransitionTest` makes 1,800 random steps on edits with transitions and checks each frame, time and marker.

### 62. Layers have times of the edit, and a cut does not move them

- **Files:** `Layers.kt`, `Draft.kt`
- **Decision:** A layer track holds layers that never overlap, and the order of the tracks is the stack order. Layers and beats stay at their times when a cut makes the edit shorter, as added sounds and volume curves do.
  Movement points count from the start of their layer, so they move with it.
- **Reason:** One rule for all that lies beside the main video. **Rejected:** moving layers with the frame below them, which would tear them from music that stays.

### 63. Phase 6 writes project version 5, and only if the edit uses something new

- **Files:** `Project.kt`, `Layers.kt`
- **Decision:** Transitions, layers, beats, mixed tracks and ducking need version 5. Other projects are written as before, as version 3 or 4, so that 0.5.0 can open them. Since the rename to ReelSeam, the format name is another, and 0.5.0 opens no project that 0.6.0 saves.
- **Evidence:** `OldProjectsTest` opens a stored file of each version from 1 to 4. Those of 3 and 4 were written by the code of 0.5.0, and saving them again gives the same text.

### 64. A transition is calculated from two finished pictures, in the samples of the output

- **Files:** `transition.cpp`, `reencode.cpp`, `animation.cpp`, `jni.cpp` in `engine/src/main/cpp`; `EditStills` in `VideoSource.kt`
- **Decision:** Both segments make their finished picture as they do alone, with all their effects, in the size and colors of the output. `between()` makes one picture of the two: YUV 4:2:0 with 8 or 10 bits, as the encoder
  gets it. The export, GIF, WebP, PNG, JPEG, contact sheet and still picture all call it.
- **Crossfade:** the average of each sample, rounded once. **Wipe** and **slide:** the edge is at a whole sample of color, so every sample is an unchanged one. **Zoom:** the first picture grows about its middle to twice
  its size and fades into the second one.
- **Reason:** Nothing is converted twice, and there is one place that can be wrong. **Rejected:** FFmpeg's `xfade` filter (it takes two streams with one frame rate, so frames of phone videos would move or repeat, and the still picture would need a second way);
  mixing in linear light (a crossfade of two normal videos would look different from that of other editors, and each frame would need two more conversions).
- **Cost:** two decoders are open during a transition, also for two parts of one video. Before and after it, there is one, as before.
- **Evidence:** `transition_test` calculates each frame again in another way: wipe and slide are equal, a crossfade is at most half a step off.

### 65. Kotlin says which frames a transition has, and the engine is told each one

- **Files:** `Timeline.kt` (`nativeFrames`, `part`), `Speed.kt` (`nativeRanges`), `sound.h`, `transition.cpp` (`eachSeen`)
- **Decision:** The engine gets, for each segment, which of its frames are seen alone, and for each frame of a transition its time and its number in both segments. It does not find them out itself.
- **Reason:** The rules for these frames (which video gives the times, what is too close to an edge) must be the same for still picture and export forever, as projects count these frames. One place is better than the same rule in two languages (decision 60).
- **Marks in a transition:** a part that begins or ends within one keeps both segments with the whole transition, and `skipUs` and `dropUs` say how much time is left out at its ends. So an export shows the same pictures as the marked frames, at the same times.
  **Rejected:** cutting the transition itself, as its share would then start again at 0.
- **Evidence:** `TransitionTest.aPartShowsWhatTheEditShows` compares 4,000 random parts of random edits with the edit, frame by frame.

### 66. In a transition, the sound of the two parts is faded evenly

- **Files:** `audio.cpp` (`readPieces`)
- **Decision:** The first part gets quieter as evenly as the second one gets louder, whatever the picture does. A sound fade of an effect counts only for its own segment there.
- **Reason:** The two shares always add up to 1, so a transition is never louder than its parts and can never clip. **Known limit:** between two sounds that have nothing in common, the middle is about 3 dB quieter. A curve of equal power would avoid that, but
  makes two parts of the same music up to 3 dB louder, which then clips.

### 67. Mixed tracks are added up and turned down where they get louder than -1 dBFS

- **Files:** `mixer.cpp`, `Edit.kt`
- **Decision:** All tracks that are marked for it are added as floating-point numbers, each with its own settings. Where the sum would pass -1 dBFS, the gain goes down before that and comes back after it, within 0.1 s. Below that, the mix is exactly the sum.
  The note after the export says by how much the loudest part was turned down.
- **Reason for -1 dBFS:** AAC, MP3 and Opus change samples a little; the rest of the room is for that. The app uses the same limit when it normalizes a track.
- **The gain depends only on the sound within 0.1 s of a sample,** not on what came before. So a jump gives the same samples as playing up to there, and an export that is made again is the same. **Rejected:** FFmpeg's `alimiter`, which remembers what came
  before, and turning down the whole mix, which would make a long video quiet because of one loud moment.
- **Without anything new, nothing changes:** 22 files of edits with cuts, joins, speed, effects, processed sound, animations and copies are byte for byte what the engine made before this milestone.
- **Evidence:** `sound_test mixes`: two tones that are 4.6 dB too loud stay below the limit without new tones; a mix with 20 dB too much has no cut-off sample in PCM, FLAC and AAC.

### 68. The GPU draws transitions while playing, the CPU draws all exports

- **Files:** `EditPictures.kt`, `PlayedPicture.kt`, `EditRenderer.kt`, `EditPlayer.kt`
- **Decision:** An edit with transitions is one item for ExoPlayer. ExoPlayer keeps the clock, the sound and the surface; `EditRenderer` takes the place of its video renderer, and `EditPictures` draws each frame of the edit from up to
  two textures. Each texture gets its frames from a decoder of the phone, or for a photo from the engine. Edits without transitions play as before. Exports, stills and GIFs still come only from the engine.
- **Measured** with `TwoVideosTest`, 28 December 2026, on the third test phone (Android 16), on battery. Nearly all the time, two videos are seen at once. Memory is the most that the app used, without what the phone's codecs use outside of it.

| Two videos drawn together | 1080p, 30 per second | 4K, 25 per second |
|---|---|---|
| **Playing one transition, GPU, phone's decoders (chosen)** | **0 of 181 left out, 318 MB** | **1 to 3 of 79 left out (1.3 to 3.8 %), 632 MB** |
| Playing, GPU, phone's decoders, for 4K a new decoder every second | the same | 14 % left out, 630 MB |
| Playing, GPU, Android's software decoders | 1 left out, 295 MB | 20 to 50 % left out, 472 MB |
| Playing, CPU, engine's software decoder | 16 to 18 % left out, 928 MB | 59 to 65 % left out, 1,186 MB |
| Playing, CPU, phone's decoders | 40 to 46 % left out, 903 MB | 69 to 75 % left out, 1,009 MB |
| Export, GPU, phone's decoders and encoder | 50 per second, 488 MB | 26 per second, 778 MB; in two of four runs the phone took the encoder away |
| Export, CPU, engine's decoder, phone's H.264 encoder | 50 per second, 529 MB | 11 per second, 1,051 MB |
| Export, CPU, engine's decoder, x264 | 34 per second, 857 MB | 8 per second, 2,158 MB |
| Export, CPU, phone's decoder, phone's H.264 encoder | 26 per second, 782 MB | does not start: too many codecs at once |
| Export, CPU, phone's decoder, x264 | 34 per second, 783 MB | 8 per second, 1,938 MB |

- **Reason:** Only the GPU shows two videos without leaving out many pictures. For exports, it is not faster at 1080p, and the pictures would no longer be those of the engine.
- **Limit: two videos at once** (`EditPictures.AT_ONCE`). The next one opens 1.5 s before it is seen, but never as a third one. If the phone cannot open the second one, a cut takes the place of the transition, and the app says so.
- **Rejected:** two ExoPlayers side by side (two clocks, so the frames of both videos would not belong together); a second texture in the effects of ExoPlayer (the next segment stalls at the cut after the transition, as its decoder begins again at a keyframe).
- **New part of Media3:** `media3-inspector` reads the files, as it knows the same types and times as ExoPlayer. Same license and authors as the rest of Media3.
- **Known limits:** a segment that goes backwards shows its first picture; HDR is shown with normal brightness; what `PlayingEffects.notShown` names is not shown here either; where 4K transitions follow each other within about a second, pictures are left out.
- **A fault to avoid:** the shader compiler of one phone fails if a function gets an external texture as an argument. So `main()` reads each one, once.
- **Evidence:** `PlayingEffectsTest.playingShowsTransitions` on the phone, against the still picture: crossfade 32.6 dB, wipe 29.5, slide 29.3, zoom 33.4, after a transition 29.2, photos 45.3; at least 25 are needed. `PlaybackTest.playsTransitionsAsOneItem` on the desktop.

### 69. Budgets for Phase 6

The first two were written together with the numbers of decision 68. `TwoVideosTest` checks those for playing; the others are read by a person.

| What | Budget | Measured |
|---|---|---|
| Pictures left out while playing an edit with a transition, 1080p | at most 2 % | 0 % |
| The same in 4K | at most 5 % | 1.3 to 3.8 % |
| Memory of the app for a 4K export with two videos at once | at most 1.2 GB with the phone's encoder, 2.3 GB with x264 | 1.05 GB, 2.16 GB |
| Start after a crash: from the tap to the question whether to go on | at most 2 s | 1.4 s for the first screen, without a session (`am start -W`, five times, debug build) |
| Then until the edit is there, two short videos | at most 1 s | 0.5 to 0.7 s to open them (`ReopenTest`) |

### 70. Playing a mixed track plays the whole mix

- **Files:** `SoundReader.planned` in `Edit.kt`, `PlayedSound.kt`, `EditorViewModel.kt`
- **Decision:** If the track that is heard is mixed, playing gives the mix as an export has it, in the format of its first track. A track that is not mixed still plays alone.
- **Evidence:** `TransitionExportTest.playingAMixGivesTheSamplesOfTheExport`: at most one step of 16 bits apart.

### 71. A photo of a slideshow is a short picture series of one file

- **Files:** `Slideshow.kt`, `Videos.kt`, `EditorViewModel.slideshow`
- **Decision:** A photo opens in the engine as numbered pictures that are all the same file, under the address of the photo with `#photo&N`. Without a zoom, N is 1 and the segment holds that frame for the chosen time. With the slow zoom,
  N is 30 per second, as effects count in the time of the source and a held frame would stand still. The canvas is the size of the first photo, at most 1920 on the longer side. Edits with photos, and so image sequences too, now play through `EditPictures`.
- **Reason:** No change in the engine or the project format: transitions, stills, exports and projects treat it as any video. EXIF turning is that of the image series.
- **Known limits:** with a slow zoom, the photo is decoded again for each frame, so exports of large photos are slow and playing may leave out frames. A zoom that is added later to a photo without one stands still.


### 72. How a layer becomes part of the picture

- **Files:** `compose.cpp` (`Compositor`), `LayersOnTop.kt`, `LayerPlans::parse`
- **Decision:** The engine puts the layers on the finished frame, after its effects and the transition and before the encoder's format. The still picture, all picture exports and the video export call the same
  `Compositor::put`. It works in the YUV 4:2:0 of the output, with 8 or 10 bits. Each layer is a sheet of samples multiplied with alpha, and alpha itself once for brightness and once for color.
- **Order:** picture, key color, crop, mask, place with scale and turn, opacity, blend. So a mask turns with its layer, and its box counts after the crop.
- **Reason for YUV:** What no layer covers keeps its exact samples, and a layer with full opacity gives its own. Going through RGB and back would change every sample a little.
- **A layer that stays is not resampled.** If place, scale and turn never change and the turn is 0, its picture is made in the size in which it is seen, and goes to even pixels. All others are moved between pixels, or slow movements would tremble.
- **Key color:** The distance counts in the plane of the colors, and brightness only as far as the key itself is gray. So shadows on a green wall disappear too, and a black key does not remove white. Up to `strength / 200` a color is gone, and over
  `softness / 200` more it comes back.
- **Masks:** The soft edge lies within the box and is as wide as `softness` percent of half its shorter side, with a slow start and end. A hard edge is one pixel wide. A vignette is `(1 - r²) ^ (0.5 + softness / 50)`.
- **Blends:** calculated in R'G'B' as other editors do. `Normal` needs no RGB.
- **Times come from Kotlin,** one for each frame of the export (`LayersOver.times`), from the timeline of the draft. Times counted again from the segments can be 1 µs off, and then a layer would come a frame late.
- **Layers move on while a frame stays,** such as a photo or a frozen frame: at each step of the frame rate of an export, and 30 times a second in a GIF or WebP without a rate.
- **Known limits:** at most 4 heights of the output for a text; no removal of the green light that a wall throws on a person. An edit with a visible layer always goes through the `Stage`; one without is made as before.
- **Evidence:** `layer_test` calculates each sample in another way (blends, masks, keys, places, movement, HDR; at most about 0.6 of a step of 8 bits off for soft masks) and compares the still picture with what the encoder gets, without a difference. `LayersExportTest`.

### 73. Layers and HDR

- **Files:** `Compositor::Curves`, `hdrLevel` and `hdrLight` in `tone.cpp`
- **Decision:** The rules of mixed edits hold for layers too. In a normal result, an HDR layer gets normal colors. In an HDR result, images and text get the white of paper (203 nits). A normal video in an HDR result looks wrong, as it does on the timeline, and
  `reencodeWarnings` says so for layers as well.
- **Blends in HDR** count light relative to that white, with a gamma of 2.4. So `Multiply` with white changes nothing, and light above white stays.

### 74. FFmpeg reads GIF, APNG and WebP for layers

- **Files:** `animated.cpp`, `engine/ffmpeg/build.sh` (`gif`, `apng`, `webp_anim`)
- **Decision:** FFmpeg's own readers, with the times that browsers use: a picture of less than 11 ms stays 100 ms. Only the last picture is kept in memory. A file with one picture works as an image.
- **Rejected:** `libwebpdemux`: it would be another library for something that this version of FFmpeg can do itself.
- **Known limit:** going backwards in such a file reads it again from its start.

### 75. The sound of layers is a part of the mix

- **Files:** `withLayers` in `LayersOnTop.kt`, `Edit.soundTracks`, `piecesOf` in `sound.cpp`
- **Decision:** `Edit.soundTracks` adds a mixed track for each video of a layer that has sound, with the volume of the layer, at its own time. If the edit has no mix yet, its first track becomes one. These tracks come last, so the numbers of the user's tracks stay.
  They are never in a `Draft` or a project.
- **Heard or seen:** a hidden layer is still heard and a muted one still seen. A layer is also heard if the user removed all other sound; its track can be muted.
- **Known limit:** of a video with several audio tracks, the default one is heard.
- **Evidence:** `sound_test layers`, `LayersExportTest.theSoundOfALayerIsInTheMixAtItsTime` (at most one step of 16 bits off in the file).

### 76. Ducking is a volume curve

- **Files:** `Ducked.kt`, `findSpeech` in `SoundAnalysis.kt`
- **Decision:** Speech is looked for in the sum of the mixed tracks that have no ducking. Then the volume curve of each ducked track gets points: down from the start of the speech over the attack, back after its end over the release. If one is
  interrupted, the volume turns around where it is. Exports and playing both do this before they open the sound, so the engine needs no new code and they give the same samples.
- **Memory:** 5 minutes at a time are looked at. The last result is kept, as each seek and each try of an export asks again.
- **Known limits:** the curve never goes below -40 dB, and what `findSpeech` misses is not ducked.
- **Evidence:** `LayersExportTest.musicGetsQuieterWhileSomeoneSpeaks` (each level within 0.3 dB), `LayersTest.duckingFollowsTheSpeech`.

### 77. The GPU draws layers while playing, and videos of layers give way first

- **Files:** `EditPictures.kt`, `LayerProgram.kt`, `PlayedPicture.kt`, `LayerPicture` in `LayersOnTop.kt` and `compose.cpp`
- **Decision:** An edit with visible layers plays through `EditPictures`, as one with transitions does (decision 68). `LayerProgram` does the same steps as `Compositor` for each layer: key color, crop, mask, place, opacity, blend. Videos come from decoders of the
  phone; texts, images and animations come from the engine, so letters look the same. Exports and still pictures are not changed.
- **Limit:** decision 68 measured two videos in 4K. What counts is how many pixels the decoders make, so now up to four videos are open at once if they have no more pixels together than two in 4K. The next part of the edit counts too.
- **What gives way,** in this order, each with a note above the picture:
  1. More videos than that: a layer shows the first picture of its video, which stands still; a transition becomes a cut.
  2. More than a quarter of 100 pictures late: the main video no longer waits for the videos of layers, which then show fewer pictures.
- **Measured** with `TwoVideosTest`, 28 December 2026, on the third test phone (Android 16), on battery: masked, turning videos that move over a video, and a moving text.

| Videos at once | Left out | Memory at most |
|---|---|---|
| **Two in 1080p, 30 per second (the budget is 2 %)** | **2 of 150 (1.3 %)** | **320 MB** |
| Three in 1080p | 3 of 150 | 377 MB |
| Four in 1080p | 7 of 150 | 435 MB |
| Two in 4K, 25 per second | 12 to 13 of 50, all in the first half second, while the decoders start | 633 MB |

- **Over a frame that stays,** such as a photo, layers move in 30 pictures a second. **Known limit:** when playing stops there, the still picture shows them as at the start of that frame, because the place in an edit is a frame.
- **Blends:** the GPU can do `Multiply` and `Screen` by itself. `Overlay` first copies what is below.
- **Sound:** the player gets the layers too, so `Edit.soundTracks` adds their sound as for an export.
- **Rejected:** small stand-in copies of large videos. They were optional, and two videos in 4K play without them once they have started.
- **Known limits:** a layer that goes backwards shows its first picture, as in the main video. The key color counts as in BT.709 for all videos. Turned layers have hard edges while playing.
- **Evidence:** `PlayingEffectsTest.playingShowsLayers` on the phone, against the still picture: 26.5 to 30.4 dB for 12 cases; at least 25 are needed. On the desktop `PlaybackTest.playsLayers`, `PlaybackTest.layersMoveOverAFrameThatStays`, `LayersExportTest.picturesOfLayers`.

### 78. Screens for layers

- **One panel** over the controls, so that the picture stays visible: the tracks with Mute, Hide and Lock, the chosen layer with its numbers, and split screen.
- **On the picture:** one finger moves the chosen layer and two resize it, as one undo step each. The middle of a layer snaps to the middle and the thirds, unless "Snap while dragging" is off. Thirds and safe areas are drawn.
- **Split screen** places and crops the layers of pictures at the current frame. The main video stays below; to place it too, "Main video as layer" adds its current part again, without sound. **Known limit:** that is one more video for the limit of decision 77.
- **Borders** can be moved until the panel closes or another layer is chosen; they are not stored, as the layers hold the result.
- **A new layer** goes on top, on the top track if that has room. "Bring up" and "Send down" move it between tracks.

### 79. Screens for movement and the sound tools

- **Movement points** are edited on the timeline, as the volume curve is: "Movement on the timeline" closes the panel of the layers, and the layer can still be moved on the picture. A point is one time for place, size, turn and opacity. A layer that moves gets a point where it is changed; one that stays changes for all times.
- **Key color:** green, blue or any value. It is not picked from the picture.
- **Beats** are found in the track that is heard, or set by tempo. They show on the timeline and are snap targets.
- **Lining up** sets the shift of an added audio file, or the start of a video layer, against the first audio track of the videos. A layer that began before the edit loses its start, to the frame. Drift is named, not corrected: the tempo of a track has whole percent only. **Known limit:** the first 30 minutes of each recording are listened to.
- **Voice recording** plays the edit and records into a WAV file of the app's own storage, which becomes a mixed audio track. The delay is corrected with the time that Android gives for the first sample, against the player's time, which counts the output delay. **Known limit:** a recording that no edit uses any more stays until the app's data is cleared. **Not shown on a phone:** how exact the correction is.
- **Evidence:** `SoundToolsScreenTest`.

### 80. The mark of the app

- **Decision:** `docs/media/icon.svg` is the design of the mark. The app icon and the banner of the README are made from it: white `#F3F3F5`, red `#B41620` to `#FF5254`, the overlap `#A80F1C`, on `#0D0E0D`. The icon leaves out the thin border of the tile, as each launcher cuts the icon to its own shape. The copy for tests has a blue background.
- **Why:** one source, so that the icon and the banner cannot drift apart. The colours inside the app are not changed.

## 8. Decisions of Phase 7

Batch work and larger projects. The brief is `BUILD_PROMPT.md`; what was checked is in [phase-7-checks.md](phase-7-checks.md).

### 81. Budgets for Phase 7

| What | Budget | Measured |
|---|---|---|
| Start of the app: reading and recovering a queue of 100 jobs | at most 1 s | 13 ms on the desktop (`JobQueueTest`). On the test phone the app started 0.23 s later with 100 jobs than with 3 (1.48 and 1.25 s) |
| Looking at one video of a batch, a 10 minute 1080p clip | at most 2 s | about 1 s or less on the test phone: the preview was there when the file list closed |
| Collecting a project: copying | at least half of what the storage can do | 1.15 GB in 1.3 s on the test phone; a plain copy took 1.05 s, and 1.75 s with `sync` |
| Memory of the app while the queue runs | as for one export (decision 69), as one job runs at a time | on the test phone at most 851 MB during the first 4K export of a queue and 825 MB during the second |

### 82. The memory of the queue

- **Decision:** one JSON file in the app's storage, written beside itself and renamed over the old one. It keeps the last 20 finished jobs. A job holds its whole project, so it opens its files itself, and runs after a restart as it did before.
- A death during a job counts as a strike against it only if the app is to blame. Android says why a process ended (Android 11 and later): a stop by the user or by an update is no strike. Being closed because memory is low is one: the export itself may use too much, and would then be started again for ever. Where Android does not say, it is one only if neither the phone nor the app was started anew in between. After **two** strikes a job is not started again by itself, as one that crashes the app each time would do so for ever.
- **No room:** a job that finds too little room before it starts waits, and is tried again at each start of the app. One that fills the storage while it exports has failed, and only "Try again" starts it. For an encode by quality the check before the start is only a guess, so it would else begin from zero at each start of the app.
- **Why not AtomicFile:** its rename does not replace a file on Windows, where the tests run.

### 83. The queue waits for a hot or empty phone

- **Decision:** the next export waits from the thermal status "severe" on, and at 15 % battery or less without a charger. On by default, with a switch and "Go on now". An export that runs is finished.
- **Why:** nobody watches a queue. A hot phone slows the encoder down anyway, and an empty one ends the job.
- **Why the one that runs goes on:** until 0.7.0 it was stopped, too. An export cannot be continued, so it began again from zero each time, and one that heats the phone up by itself would never have been done. Android slows a hot phone down on its own.

### 84. What a preset keeps

- **Decision:** what fits any video: how the file is made, the output size, rate and colors, turn and mirroring, the grade with its LUT, denoise, sharpen, deinterlacing, and how each audio track is processed. No times, crop, places in the picture, channel maps or files of the user.
- Applying one is one step that can be undone. What it cannot do is said, and the checks of the export sheet run on the result as on any edit.

### 85. Templates and batches

- **Decision:** a template is where one video was cut: each cut a time from the start or from the end, chosen per cut. It cuts at the first frame at or after that time (with half a millisecond of play, as other frame rates round differently). Speeds, effects and transitions are not part of it; an edit with several videos, layers or added sound is refused.
- A batch looks at each video before anything is queued, with the same checks as the export sheet, and leaves out what cannot be done, with the reason. It decodes in software, which reads everything; the phone's decoder is not tried.

### 86. Versions of projects

- **Decision:** a copy of the project file when a project is saved, and while an unsaved edit changes at most one in five minutes for each video. The newest **30** are kept, of all edits together. They hold no media; a video that is gone is asked for, as for any project.
- **Why:** a project is small (a few kilobytes, more with subtitle files), so the bound is for the list to stay readable more than for storage.

### 87. Intro, outro and watermark

- **Decision:** one of each, copied into the app's storage. Intro and outro are parts of the edit like any other. The watermark is a picture layer in the lower right corner, 20 % of what fits into the picture, 3 % from the edges, placed by shares of the result, over the edit as long as it is when added.
- An older copy stays when a new one is chosen, as projects may show it. "Remove" deletes all.

### 88. A collected project

- **Decision:** a flat folder with the project file (`.reelseam`), the videos and sounds, the app's own files (LUTs, pictures of layers and effects) under their content names, and a subfolder for each series of pictures. The project is written last, so that a half collection does not open. Files are found by name and size; the project then checks frames and length, and asks for what does not fit.
- **One collection for each folder** (31 December 2026): collecting into a folder that already holds a `.reelseam` file is refused, and a folder with several does not open. The app names them and says what to do. Before, the first name of the alphabet was opened without a word, which could be an old copy.
- The room is asked from the file system of the folder, where that can be done, and 50 MB are left free.

## 9. Decisions of Phase 8

The protocol itself is described in [add-ons.md](add-ons.md).

### 89. whisper.cpp with Whisper base

- **Decision:** whisper.cpp 1.9.6 with OpenAI's multilingual model "base" in 5 bits (60 MB), and Silero VAD 6.2 to find where someone speaks. All are under the MIT license.
- **Measured** on the desktop, over 34 minutes of LibriSpeech test-clean with pauses of 0.2 to 4 s between the readers, in the final way of decision 90. Spelling ("adviser", "128th") counts as an error.

| Model | Size | Word errors | Time compared to base |
|---|---|---|---|
| tiny | 32 MB | 11.9 %, against 10.7 % for base in the same, first way | about half |
| **base** | 60 MB | **6.4 %** | 1 |
| small | 190 MB | 6.6 %, against 6.7 % for base in the same way, without listening again | about 3 |

- "small" is better with single words (138 wrong, not 209), but leaves out more. In languages other than English its advantage is larger, by OpenAI's own numbers; that was not measured here. To change the model, change it in `captions/get.py` and the heads for the times in `captions.cpp`.
- **Rejected:** Parakeet v3 (670 MB and more, 25 languages), SenseVoice (a license of its own), Moonshine (free models are for English only).

### 90. Word times come from what the model listens to, and what it leaves out is heard again

- **Decision:** DTW over the attention of the model instead of its own time marks. DTW gives where the *next* word begins, so each word goes from the end of the one before it to its own; the voice detection then takes the pauses out.
- **Measured:** the start of a word is typically 45 ms off (160 with its own marks), 90 % are within 145 ms (615), 99 % within 530 ms (1,440).
- The model writes no time marks at all, as with them it leaves out whole sentences: 10.7 % word errors became 6.7 %. Where it still ends early, usually when another person begins, the voice detection notices more than a second of speech without words, and the rest gets a window of its own: 6.4 %.
- Windows of up to 29 s are cut at a pause, so memory does not grow with the length of the video.

### 91. A service behind a signature permission, with pipes

- **Decision:** one bound service for each add-on, with sound and words through two pipes. Only ReelSeam declares the permission, and both sides compare certificates as well.
- **Why pipes:** nothing is written to the storage, nothing has to be deleted after a crash, and the end of either process is seen at once by the other one. Shared memory would need its own way to say how far it is filled.
- `cancel` names the job. Without that, a second job that was refused as "busy" ended the first one, which a test found.
- What a job needs is JSON, so that later versions can add to it.

### 92. Captions are subtitle tracks, with a text for each video

- **Decision:** captions become SRT texts in the times of each source video. So they follow cuts, speeds and moves, and everything that knows subtitle tracks (exports, projects, undo, drawing) works with them. A subtitle track can have a text for each video now. What is said in an added sound has the times of the edit, as that sound does.
- **Projects** are of version 6 only if they have such a track. All others are written as before, so 0.7.0 opens them.
- **Drawn into the picture,** they are the burned-in subtitles of Phase 5, as a file for each segment. When the texts change, the drawn ones change in the same step.
- **Known limit:** drawn captions of an added sound stay with their segment when parts before it are added or removed. Switch "Draw into the picture" off and on then.

### 93. Making captions runs like an export

- **Decision:** beside the queue, with the same progress, notification, service and "Cancel". It needs what an export needs (to go on in the background), but its result belongs to the open edit, so it would make no sense in a queue that outlives the app.
- If the edit has changed meanwhile, the captions still fit, as their times are those of the videos. If another project was opened, they are thrown away.

### 94. Budgets for captions

| What | Budget | Measured on the desktop | On the test phone (Android 16) |
|---|---|---|---|
| Word errors, clear English speech | at most 10 % | 6.4 % | 4.3 % of 1,601 words (another, shorter part of the same collection) |
| Start of a word | typically within 100 ms, 90 % within 300 ms | 45 ms, 145 ms | not measured again |
| Memory of the add-on's process | at most 450 MB | 305 MB, for 13 minutes as for 4 | 285 to 290 MB (PSS; 375 MB with shared parts), for 10 minutes |
| Memory of ReelSeam for it | no more than for an export | not measured | 182 MB, no more than with the video only open |
| Time | shorter than the sound on the test phone | 0.04 of it with 4 threads | 0.18 to 0.25: 111 to 155 s for 613 s, while the phone stayed cool |
| Size of the add-on | at most 80 MB | 64 MB | the same |

**Other languages** have no budget, and are clearly worse. Two minutes each of read books, German and Spanish, with old words and spelling: 29.6 % and
13.1 % word errors on the phone. The next larger model gets 22.1 % and 6.0 % for the same two clips on the desktop, but takes about three times as long there
and makes the add-on about 130 MB larger. In English it was not better (decision 89).

### 95. The add-on has its own version

- **Decision:** `app.reelseam.captions` begins at 1.0.0 and gets a new version only when it changes. Whether two versions fit together is the business of the protocol, not of these numbers.
- The app is 34.8 MB (release, 0.7.0 with this phase). `tools/release.py` checks that it holds no part of the speech engine, that both have the same key, and that neither can use the internet.

### 96. The app deletes its copies of effect files only when the user selects them

- **Decision of the user:** 1 January 2027. A project file that is saved elsewhere names these copies, and the app cannot know all such files, so it deletes nothing by itself.
- The page "Stored effect files" (`StoredFiles.kt`) shows what is known to use each copy: earlier versions, presets and the recent projects. What the open edit, the last edit or an unfinished export needs cannot be selected.
- A copy is named by its contents, so adding the same file again repairs every project that uses it.

## 10. Decisions of Phase 9

### 97. Noise removal is part of the app: RNNoise, through FFmpeg's `arnndn`

- **Decision:** no add-on. FFmpeg 9.1, which the app already has, contains RNNoise as the filter `arnndn`, with a mix of cleaned and original sound. It needed one word in `engine/ffmpeg/build.sh` and a model of 0.3 MB (0.11 MB compressed).
- **Measured** on the desktop, over 158 recordings of one speaker in the test set of VoiceBank-DEMAND (noisy and clean pairs, 48 kHz). Higher is better in the first three columns. One thread, with starting the program.

| Filter | PESQ | STOI | SI-SDR | Time for 1 s of mono |
|---|---|---|---|---|
| none | 2.17 | 0.919 | 8.5 dB | |
| **`arnndn`, RNNoise's own model (`std`)** | **2.39** | 0.915 | **12.0 dB** | 6 ms |
| `arnndn`, five other models (`bd`, `cb`, `lq`, `mp`, `sh`) | 2.35 to 2.38 | 0.911 to 0.917 | 10.7 to 11.6 dB | 4 to 5 ms |
| `afftdn` (no model) | 2.23 | 0.918 | 8.5 dB | 2 ms |
| `anlmdn` (no model) | 2.20 | 0.919 | 8.5 dB | 18 ms |

- STOI says how well speech is understood. It does not get better: this makes noisy speech more pleasant, not clearer.
- **License:** the model file holds exactly the 87,502 numbers of `rnn_data.c` in RNNoise 0.1 (compared), which is under the BSD 3-clause license.
- **Size:** `libavfilter.so` grows from 389,208 to 415,144 bytes, and the model takes 127,366 bytes in the APK: about 0.15 MB together.
- **Newer models,** measured later on the same recordings as they are, with as much noise as voice (0 dB), and without noise, where 4.64 is unchanged:

| Model | PESQ as recorded | PESQ at 0 dB | PESQ without noise | STOI as recorded | Time for 1 s of mono |
|---|---|---|---|---|---|
| none | 2.17 | 1.52 | 4.64 | 0.919 | |
| `arnndn std`, in the app | 2.39 | 1.75 | 4.18 | 0.915 | 6 ms |
| RNNoise 0.2 (1.4 MB of weights, BSD) | 2.56 | 1.95 | 3.98 | 0.927 | 6 ms |
| DeepFilterNet3 (MIT or Apache 2.0, a program of 27 MB) | **3.18** | **2.60** | **4.54** | **0.941** | 103 ms |

- DeepFilterNet3 is clearly the best, also for clean speech, and the one with the highest STOI. It is about 17 times slower. RNNoise 0.2 is a little better with noise and a little worse without. The user chose to keep the model in the app, and to put DeepFilterNet3 in the roadmap for later, as an optional add-on. `NoiseRemover` in `noise.cpp` is the only place that knows the filter, so another one can take its place.

### 98. It is a setting of the track, not a cleaned copy

- **Decision:** `SoundShape.noise`, from 0 (off) to 100 %, next to pitch and the bands. It works while playing and exporting, before all other settings of the track. So undo, presets, templates, projects and collected projects have it without code of their own, and there is no file that can be missing.
- The filter gives its sound back 10 ms late. `NoiseRemover` reads that much ahead, so nothing moves. Each channel is cleaned for itself.
- It learns the noise from what came before. After a seek it begins one to two seconds earlier; samples then differ by up to 0.004 of full scale from playing up to there. Exports always begin at the start.
- **Projects** are of version 7 only if they use it, so that an older app says it is too old, and does not leave the noise in without a word.
- **Known limits:** it takes most music for noise. The waveform shows the sound before it.
