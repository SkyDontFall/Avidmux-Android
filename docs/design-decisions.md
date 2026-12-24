# Design decisions

Written by the [design check](design-check.md).

## 1. State

- **Date:** 24 December 2026
- **Phase:** 4, version 0.4.0
- **Last commit examined:** `06df435`
- **Review:** complete. It read every file in the scope again, as 172 of 210 had changed since `eda1aea`.
- **Whole check:** not complete. The improvement part is open: the user has not yet chosen what to do with decisions 45 and 57, and question 3 has no answer.

The review has 60 decisions: 56 `keep`, 2 `change`, 2 `measure first`, 0 `removed`.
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
| 20 | Re-encoding does its steps one after the other on one thread | `reencode.cpp`, `render.cpp` and others | `measure first` |  | Needs a phone. Measure how long decoding, fitting and encoding each take. See question 3. |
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
| 31 | Still pictures come from one thread, with at most two decoders and a store of decoded frames | `Stills.kt`, `EditorViewModel.kt` and others | `measure first` |  | Needs a phone. The time is measured now, the memory is not. See question 3, and 57. |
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
| 45 | The text of added subtitle files is kept in the project, but only reading a project has a largest size | `ProjectStore.kt`, `Project.kt` and others | `change` | waiting | A bug: the app saves a project that it cannot open again. Rare. |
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
| 57 | Comparing an export with its original uses a second store of still pictures, which keeps the original open afterwards | `Comparison.kt`, `CompareScreen.kt` and others | `change` | waiting | Memory that nobody needs any more. A small change. |
| 58 | The app asks before it starts an encoder that needs more memory than is free | `VideoSettings.kt`, `EncoderSettings.kt` and others | `keep` |  |  |
| 59 | Messages and panels lie over the controls and never change the place or size of the picture | `Messages.kt`, `GoToPanel.kt` and others | `keep` |  |  |
| 60 | A few small rules exist in C++ and in Kotlin | `output.h`, `encoder.h` and others | `keep` |  |  |

## 3. Each decision

### 1. The engine is C++ over the FFmpeg libraries, behind JNI

- **Files:** `engine/src/main/cpp/jni.cpp`, `engine/src/main/cpp/common.h`, `engine/src/main/cpp/CMakeLists.txt`, `engine/src/main/java/app/avidmuxport/engine/Native.kt`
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

- **Files:** `engine/src/main/cpp/jni.cpp`, `engine/src/main/cpp/source.h`, `engine/src/main/java/app/avidmuxport/engine/Native.kt`, `engine/src/main/java/app/avidmuxport/engine/VideoSource.kt`, `engine/src/main/cpp/images.h`, `engine/src/main/java/app/avidmuxport/engine/Images.kt`
- **Reason, and whether it holds:** Closing a video during a search crashed the app (bug 1). Now the memory stays until the last work with it is done.
- **Strongest alternative:** A lock that makes closing wait for the work. Gain: no table of handles. Cost: closing blocks, on the main thread too.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Bug 1 and its tests `aSearchOutlivesItsVideo` and `anotherVideoDuringASearch`.

### 6. An edit crosses JNI as flat arrays, and file information comes back as JSON

- **Files:** `engine/src/main/cpp/jni.cpp`, `engine/src/main/java/app/avidmuxport/engine/Edit.kt`, `engine/src/main/java/app/avidmuxport/engine/Native.kt`, `engine/src/main/java/app/avidmuxport/engine/Sound.kt`, `engine/src/main/java/app/avidmuxport/engine/VideoSource.kt`, `engine/src/main/java/app/avidmuxport/engine/VideoSettings.kt`, `engine/src/hostTest/jni/host_jni.cpp`
- **Reason, and whether it holds:** One call needs no look-up of Kotlin classes and fields from C++, so names on the Kotlin side can change freely. Phase 4 made the arrays longer: `exportReencode` has 25 parameters now, and `VideoSettings` crosses as 8 numbers. Checked again because of that.
- **Strongest alternative:** Pass Kotlin objects and read their fields through JNI, or pass one JSON text. Gain: names instead of a fixed order. Cost: look-ups by name that fail only at run time, or a JSON reader in C++, which the engine does not have.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Each order is still written in two places only: `Edit.flat` and `tracksFrom`, `Edit.flat` and `extrasFrom`, `VideoSettings.toNative` and `encodingFrom`. The desktop tests of `app/` go through the same functions, and `EncoderTest.theFileIsAsTheSettingsSay` compares the result with every setting. A wrong order would show there. No bug of this phase came from it.

### 7. Opening reads the whole file and inspects every video packet

- **Files:** `engine/src/main/cpp/source.cpp`, `engine/src/main/cpp/source.h`, `engine/src/main/cpp/bitstream.cpp`, `engine/src/main/cpp/bitstream.h`, `engine/src/main/java/app/avidmuxport/engine/FrameIndex.kt`, `engine/src/main/java/app/avidmuxport/engine/VideoSource.kt`, `engine/src/main/cpp/describe.cpp`, `engine/src/main/cpp/describe.h`, `engine/src/main/java/app/avidmuxport/engine/Details.kt`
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

- **Files:** `engine/src/main/cpp/remux.cpp`, `engine/src/main/cpp/remux.h`, `engine/src/main/cpp/join.cpp`, `engine/src/main/cpp/join.h`, `engine/src/main/cpp/bitstream.cpp`, `engine/src/main/cpp/source.cpp`, `engine/src/main/java/app/avidmuxport/engine/CopyPlan.kt`, `engine/src/main/java/app/avidmuxport/engine/FrameIndex.kt`, `engine/src/main/java/app/avidmuxport/engine/Edit.kt`, `engine/src/main/java/app/avidmuxport/engine/Container.kt`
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

- **Files:** `engine/src/main/cpp/sound.cpp`, `engine/src/main/cpp/sound.h`, `engine/src/main/java/app/avidmuxport/engine/Edit.kt`
- **Reason, and whether it holds:** The brief requires one time mapping for preview, normalizing and all exports (`piecesOf` and `Layout`).
- **Strongest alternative:** None known.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** The preview has the samples of the export: `sound_test preview`, `SoundScreenTest.thePlayerGetsTheSamplesOfTheExport`.

### 13. The preview, the search for the peak and every conversion read the same finished sound

- **Files:** `engine/src/main/cpp/audio.cpp`, `engine/src/main/cpp/audio.h`, `engine/src/main/cpp/soundwrite.cpp`, `engine/src/main/cpp/jni.cpp`, `app/src/main/java/app/avidmuxport/PlayedSound.kt`, `engine/src/main/java/app/avidmuxport/engine/Loudness.kt`, `app/src/main/java/app/avidmuxport/TimelineArt.kt`
- **Reason, and whether it holds:** The brief prefers one implementation. What the user hears is then what is exported. The waveform of Phase 4 follows the same pieces of sound.
- **Strongest alternative:** Audio processors of ExoPlayer for the preview. Gain: less data through JNI. Cost: gain, mixing, shift and added files would exist twice, and sound that the phone cannot decode would stay silent.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `sound_test preview`, `SoundScreenTest.thePlayerGetsTheSamplesOfTheExport`, `PlayTest.everyKindOfSoundPlays` on the phone, and `TimelineArtTest.theWaveformShowsWhatExportsHave`, column for column.

### 14. Picture and sound are planned separately, and both exporters drive the same sound writers

- **Files:** `engine/src/main/cpp/soundwrite.cpp`, `engine/src/main/cpp/soundwrite.h`, `engine/src/main/cpp/remux.cpp`, `engine/src/main/cpp/reencode.cpp`, `engine/src/main/java/app/avidmuxport/engine/Edit.kt`, `engine/src/main/java/app/avidmuxport/engine/Sound.kt`, `engine/src/main/cpp/subtitles.cpp`
- **Reason, and whether it holds:** The brief requires it, so that each combination of copied and converted needs no exporter of its own.
- **Strongest alternative:** None known.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Two picture loops (`remux.cpp`, `reencode.cpp`) and one `SoundTracks` cover all four combinations. The subtitles of Phase 4 fit in the same way: one `SubtitleTracks` for both loops.

### 15. An added audio file is read once in full to note its real times

- **Files:** `engine/src/main/cpp/sound.cpp`, `engine/src/main/cpp/sound.h`, `engine/src/main/java/app/avidmuxport/engine/VideoSource.kt`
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

- **Files:** `engine/src/main/cpp/soundwrite.cpp`, `engine/src/main/cpp/soundwrite.h`, `engine/src/main/cpp/jni.cpp`, `engine/src/main/java/app/avidmuxport/engine/Edit.kt`, `engine/src/main/java/app/avidmuxport/engine/Native.kt`, `engine/src/hostTest/cpp/sound_test.cpp`
- **Reason, and whether it holds:** Until Phase 3 the rule existed twice, and the desktop test checked the copy that the app did not use.
- **Strongest alternative:** The rule in Kotlin only. Gain: one call through JNI less. Cost: the desktop test of the engine could not check it.
- **Verdict:** `keep`
- **What happened:** Done in Phase 3 in `a1caae2`. Nothing changed since.
- **Evidence:** `SoundScreenTest.eachKindOfSoundHasItsFileType` checks 14 kinds of sound, and `sound_test copied_files` the engine.

### 18. What the user sees is decoded in software; only exports can use the phone's decoder, if the user wants

- **Files:** `engine/src/main/cpp/decoder.cpp`, `engine/src/main/cpp/decoder.h`, `engine/src/main/cpp/black.cpp`, `engine/src/main/cpp/black.h`, `engine/src/main/cpp/render.cpp`, `engine/src/main/cpp/render.h`, `engine/src/main/java/app/avidmuxport/engine/BlackFrames.kt`, `engine/src/main/java/app/avidmuxport/engine/VideoSource.kt`, `engine/src/main/java/app/avidmuxport/engine/HardwareDecoding.kt`, `app/src/main/java/app/avidmuxport/PhoneDecoders.kt`, `app/src/main/java/app/avidmuxport/EncoderSettings.kt`
- **Reason, and whether it holds:** Stills are the exact reference, so they must be the same on every phone. `ROADMAP.md`, Phase 4 Part D, asks for the phone's decoder as a choice for exports, with software as the default. Both reasons hold.
- **Strongest alternative:** The phone's decoder as the default. Gain: less battery for everybody. Cost: `ROADMAP.md` wants software as the default, results would depend on the phone, and on the test phone H.264 and VP9 take longer.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `docs/phase-4-checks.md`, Part D: 44 to 78 % less energy on two phones. `HardwareDecodingTest` compared 65 clips on one phone and 71 on the other: every sample was the same.

### 19. The phone's encoder is the automatic choice for re-encoding, and only it gets a constant bitrate of 1.3 times the source

- **Files:** `engine/src/main/cpp/reencode.cpp`, `engine/src/main/cpp/reencode.h`, `engine/src/main/cpp/encoder.cpp`, `engine/src/main/cpp/encoder.h`, `engine/src/main/java/app/avidmuxport/engine/VideoSettings.kt`, `engine/ffmpeg/patches/0001-mediacodecenc-input-layout.patch`, `engine/ffmpeg/patches/0003-mediacodecenc-keep-keyframes.patch`
- **Reason, and whether it holds:** The phone's encoder is fast and saves battery. Phone encoders tend to stay below the rate they are given, so they get more. The encoder must return every frame, otherwise the export fails. Users who want more quality for the same size now have the encoders of decision 48.
- **Strongest alternative:** x264 as the automatic choice. Gain: the same result on every phone. Cost: much slower, and more battery.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `ReencodeTest` measures the picture error on the phone. `EncoderTest.theBitrateIsMet` on the phone: at most 1.1 % off with the phone's encoders.

### 20. Re-encoding does its steps one after the other on one thread

- **Files:** `engine/src/main/cpp/reencode.cpp`, `engine/src/main/cpp/render.cpp`, `engine/src/main/cpp/decoder.cpp`, `engine/src/main/cpp/encoder.cpp`
- **Reason, and whether it holds:** No reason is written down. Its benefit is simple code: no queues, and cancel stops at once. FFmpeg's decoders and the encoders in the app already use several threads inside, and the phone's encoder works beside the processor. So much already happens at the same time.
- **Strongest alternative:** Decode, scale and encode at the same time, or let FFmpeg scale with several threads. Gain: possibly shorter exports. Cost: queues, more memory, harder cancelling.
- **Verdict:** `measure first`
- **What happened:** Nothing changed. The time of each step was not measured in this phase.
- **Evidence:** Not measured. Part D measured whole exports only, 19 to 115 frames per second. These numbers do not say which step is the slow one.

### 21. Our own code writes the pixels of PNG pictures from deep video, and the HDR information

- **Files:** `engine/src/main/cpp/grab.cpp`, `engine/src/main/cpp/grab.h`, `engine/src/main/cpp/render.cpp`
- **Reason, and whether it holds:** The comments in the code name two faults: the scaler of FFmpeg puts white at 65280 instead of 65535, and FFmpeg 9.1 writes a part of the HDR information at the wrong place.
- **Strongest alternative:** FFmpeg's scaler and PNG writer alone. Gain: less code. Cost: the faults come back.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `grab_test` compares the values. Check again when the FFmpeg version changes.

### 22. Timeline, draft and undo steps never change; every operation returns a new one

- **Files:** `engine/src/main/java/app/avidmuxport/engine/Timeline.kt`, `engine/src/main/java/app/avidmuxport/engine/Draft.kt`
- **Reason, and whether it holds:** The brief requires pure functions with unit tests. Undo keeps up to 100 earlier drafts.
- **Strongest alternative:** A list of commands that can be reversed. Gain: less memory. Cost: every operation needs a second one that takes it back.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** A draft holds segments, not pictures, so a step is small. `TimelineTest`, `DraftTest` and `SoundTest` run without files or a phone.

### 23. Until the user changes the audio, there is no list of tracks, and one older choice counts instead

- **Files:** `engine/src/main/java/app/avidmuxport/engine/Draft.kt`, `engine/src/main/java/app/avidmuxport/engine/Edit.kt`, `engine/src/main/java/app/avidmuxport/engine/Sound.kt`, `engine/src/main/java/app/avidmuxport/engine/Project.kt`, `app/src/main/java/app/avidmuxport/ExportSheet.kt`, `app/src/main/java/app/avidmuxport/EditorViewModel.kt`
- **Reason, and whether it holds:** The brief requires that untouched audio follows the main video and "must export as it does today". The older choice "original or AAC" for frame-exact exports therefore still counts.
- **Strongest alternative:** Always keep a list and drop the older choice. Gain: one state less. Cost: the export sheet changes, projects of version 1 have to be translated, and the requirement would be broken.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `SoundTest.untouchedTracksFollowTheMainVideo`, `ProjectTest`.

### 24. Projects are JSON files with a version number, and refer to files

- **Files:** `engine/src/main/java/app/avidmuxport/engine/Project.kt`, `app/src/main/java/app/avidmuxport/ProjectStore.kt`, `app/src/main/java/app/avidmuxport/EditorViewModel.kt`, `engine/src/main/java/app/avidmuxport/engine/VideoSettings.kt`, `engine/src/main/java/app/avidmuxport/engine/Subtitles.kt`
- **Reason, and whether it holds:** The brief requires a version number, opening older versions and finding moved files again. Version 3 has markers at points in time. A newer version is refused, because unknown settings would be lost without a word.
- **Strongest alternative:** A database or a copy of the videos inside the project. Gain: files cannot go missing. Cost: the size of the videos.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `ProjectTest` opens files of version 1 and 2 with the same frames marked, refuses a newer one, and gets a project of version 3 back the same. For the size of projects, see 45.

### 25. The shift of a track is kept in whole milliseconds

- **Files:** `engine/src/main/java/app/avidmuxport/engine/Sound.kt`, `engine/src/main/java/app/avidmuxport/engine/Project.kt`, `engine/src/main/java/app/avidmuxport/engine/Edit.kt`, `app/src/main/java/app/avidmuxport/SoundSheet.kt`
- **Reason, and whether it holds:** The brief says "Time shift in milliseconds".
- **Strongest alternative:** Samples or nanoseconds. Gain: finer steps. Cost: numbers that nobody can type or hear; 1 ms is far below the 50 ms allowed for copies.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Inside the engine, times are in nanoseconds, so nothing is added up in milliseconds.

### 26. The app offers only the sound formats that Android's own reader finds in each file type

- **Files:** `engine/src/main/java/app/avidmuxport/engine/Edit.kt`, `engine/src/main/java/app/avidmuxport/engine/Sound.kt`, `app/src/main/java/app/avidmuxport/SoundSheet.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/SoundTracksTest.kt`, `engine/src/main/java/app/avidmuxport/engine/Container.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/OutputsTest.kt`
- **Reason, and whether it holds:** The brief requires a test for each pair. The first phone run of Phase 3 corrected the table (bug 8). FLV files are the exception, as Android finds nothing in them (see 47).
- **Strongest alternative:** Offer all that FFmpeg can write. Gain: more choice. Cost: files that this phone cannot play.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `SoundTracksTest.everyOfferedKindOfSound` and `whatThisPhoneReadsOfTheOthers`.

### 27. Sound can be saved as AC3 and E-AC3 files, with a warning

- **Files:** `engine/src/main/java/app/avidmuxport/engine/Edit.kt`, `app/src/main/java/app/avidmuxport/SoundSheet.kt`, `app/src/main/java/app/avidmuxport/ExportSheet.kt`
- **Reason, and whether it holds:** The user decided it (bug 9). Android has no reader for these files, but other players do.
- **Strongest alternative:** Put this sound into MKA files. Android's reader for Matroska does not know AC3 either (bug 8), so nothing is gained.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Bugs 8 and 9.

### 28. The engine holds a few functions that only tests use

- **Files:** `engine/src/main/java/app/avidmuxport/engine/Edit.kt`, `engine/src/main/java/app/avidmuxport/engine/FrameIndex.kt`, `engine/src/main/java/app/avidmuxport/engine/Native.kt`, `engine/src/main/cpp/jni.cpp`, `engine/src/main/cpp/remux.cpp`, `engine/src/main/cpp/soundwrite.cpp`, `engine/src/androidTest/java/app/avidmuxport/engine/Sync.kt`, `engine/src/main/java/app/avidmuxport/engine/HardwareDecoding.kt`, `engine/src/main/cpp/decoder.cpp`, `engine/src/main/cpp/decoder.h`
- **Reason, and whether it holds:** Tests of two modules use them: `Edit.exactTrim` and `losslessTrim` in `app/` and `engine/`. The hashes of packets and the reading of sound need the native library. New in Phase 4: `breakPhoneDecoder`, which makes the phone's decoder fail at one frame.
- **Strongest alternative:** A separate module or library for tests. Gain: a little less in the app. Cost: a third module and a second native library, or the same helper written twice.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** They are short: some helpers of a few lines, and four native functions. No phone here has a broken decoder, so without `breakPhoneDecoder` the brief's "forced failure" could not be tested. Nothing in the app calls it.

### 29. One view model holds one state that never changes

- **Files:** `app/src/main/java/app/avidmuxport/EditorViewModel.kt`, `app/src/main/java/app/avidmuxport/EditorScreen.kt`, `app/src/main/java/app/avidmuxport/SoundSheet.kt`, `app/src/main/java/app/avidmuxport/ExportSheet.kt`, `app/src/main/java/app/avidmuxport/TimelineView.kt`, `app/src/main/java/app/avidmuxport/Viewport.kt`, `app/src/main/java/app/avidmuxport/Format.kt`, `app/src/main/java/app/avidmuxport/Settings.kt`, `app/src/main/java/app/avidmuxport/GoToPanel.kt`, `app/src/main/java/app/avidmuxport/Messages.kt`, `app/src/main/java/app/avidmuxport/SubtitleSheet.kt`, `app/src/main/java/app/avidmuxport/EncoderSettings.kt`
- **Reason, and whether it holds:** The brief requires a single activity, a view model and `StateFlow`. Timeline, sound, subtitles, playing and files depend on each other: undo must reach all of them. `EditorViewModel.kt` has about 900 lines now.
- **Strongest alternative:** Several view models, for example one for sound. Gain: smaller files. Cost: two owners of one undo history.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** All changes to the edit pass through one function (`edit`), which closes files that nothing needs any more. The screens of Phase 4 are in files of their own and get only the state and the view model.

### 30. ExoPlayer plays one item per segment; its sound is a WAV file that does not exist

- **Files:** `app/src/main/java/app/avidmuxport/EditPlayer.kt`, `app/src/main/java/app/avidmuxport/PlayedSound.kt`
- **Reason, and whether it holds:** The brief asks to hand the engine's samples to ExoPlayer through a media source of our own. A WAV file is the simplest form that ExoPlayer reads and can seek in. Lengths above 4 GB use RF64. `StopAfterPlay` works around a fault of Media3 1.11.2: sound that fits into the buffer completely never started (bug 18).
- **Strongest alternative:** `CompositionPlayer` of Media3. Gain: made for edits with cuts. Cost: it decodes the sound with the phone, so the preview would differ from the export, and a new dependency.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `PlaybackTest`, `PlayTest` and `SoundScreenTest.thePlayerGetsTheSamplesOfTheExport`. `PlaybackTest.aStopWaitsUntilTheSoundPlays` guards the workaround. Check it again when the version of Media3 changes.

### 31. Still pictures come from one thread, with at most two decoders and a store of decoded frames

- **Files:** `app/src/main/java/app/avidmuxport/Stills.kt`, `app/src/main/java/app/avidmuxport/EditorViewModel.kt`, `engine/src/main/cpp/decoder.cpp`, `engine/src/main/cpp/jni.cpp`
- **Reason, and whether it holds:** The comment says why there are two: each decoder keeps many frames. The size of the store, 160 MB each, has no written reason.
- **Strongest alternative:** A smaller store, or one that depends on the memory of the phone. Gain: less memory, so Android stops the app less often. Cost: stepping backwards decodes again.
- **Verdict:** `measure first`
- **What happened:** Nothing changed. The memory was not measured in this phase.
- **Evidence:** The time is good: on the phone, one step in a 4K video took 26 ms and a jump 170 ms (`TimelineSpeedTest`). How much memory the app needs at most, and whether a smaller store makes steps back slower, is not measured.

### 32. Exports run apart from the screens, one at a time, with a foreground service

- **Files:** `app/src/main/java/app/avidmuxport/ExportManager.kt`, `app/src/main/java/app/avidmuxport/ExportService.kt`, `app/src/main/java/app/avidmuxport/App.kt`, `app/src/main/AndroidManifest.xml`
- **Reason, and whether it holds:** Android stops work in the background without such a service. `ServiceCompat` is not used, because version 1.20.0 drops the service type (comment in the code, and the table in `BUGS_FIXED.md`). No reason is written down for one export at a time.
- **Strongest alternative:** WorkManager. Gain: Android would restart the work. Cost: an export cannot continue from the middle, and it needs the same service for long work.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Bugs 4 and 5 show the cases that are now handled.

### 33. Results are written as hidden files in the shared storage, and left-over ones are deleted at the start

- **Files:** `app/src/main/java/app/avidmuxport/ExportManager.kt`, `app/src/main/java/app/avidmuxport/App.kt`
- **Reason, and whether it holds:** A half-finished file must not be seen. Android deletes hidden files only after a week, and one was left behind when Android stopped the app (95aae63). With access to all videos, Android also shows the unfinished files of other apps, so the clean-up asks only for the app's own.
- **Strongest alternative:** Write to the app's own folder and copy at the end. Gain: nothing to clean up. Cost: twice the space and time for large videos.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `ExportTest.startingAgainRemovesOnlyUnfinishedFiles`, `MediaPickerTest.onlyOwnRestsAreRemoved`, and `EncoderTest.notesFromAnExportThatWasKilledAreDeleted` for the notes of two passes.

### 34. The edit is kept in a session file shortly after each change

- **Files:** `app/src/main/java/app/avidmuxport/ProjectStore.kt`, `app/src/main/java/app/avidmuxport/EditorViewModel.kt`
- **Reason, and whether it holds:** An edit must survive a crash or a stop by Android. The user is asked only if something would be lost (bug 2).
- **Strongest alternative:** The saved state that Android offers. Gain: less code. Cost: it is lost when the app crashes or is swiped away.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `ProjectsTest`, and bug 2.

### 35. The app takes lasting permission to read chosen files and never gives it back

- **Files:** `app/src/main/java/app/avidmuxport/Videos.kt`, `app/src/main/java/app/avidmuxport/ProjectStore.kt`, `app/src/main/java/app/avidmuxport/MediaPicker.kt`, `app/src/main/java/app/avidmuxport/ImageSeries.kt`
- **Reason, and whether it holds:** Projects, recent files and the session must open the files again later.
- **Strongest alternative:** Give a permission back when nothing refers to the file. Gain: the limit of 512 per app is reached later. Cost: the app cannot know every project the user saved elsewhere.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `ROADMAP.md` plans this for Phase 7, where files are used in larger numbers. Nothing here blocks it.

### 36. The activity handles turning by itself

- **Files:** `app/src/main/AndroidManifest.xml`, `app/src/main/java/app/avidmuxport/MainActivity.kt`, `app/src/main/java/app/avidmuxport/EditorScreen.kt`, `app/src/main/res/values/themes.xml`, `app/src/main/res/values/strings.xml`
- **Reason, and whether it holds:** Open sheets, typed text and a file being chosen were lost when Android started the screen again (bug 11).
- **Strongest alternative:** Save the state of each sheet and field. Gain: it also survives a stop by Android. Cost: every new control has to save its own state.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Bugs 2, 11 and 13, `SoundScreenTest.turningThePhoneKeepsTheSheetOpen` and `MediaPickerTest.theListStaysWhenThePhoneTurns`.

### 37. The diagnostic log never holds names, and nothing is sent

- **Files:** `app/src/main/java/app/avidmuxport/DiagnosticLog.kt`, `app/src/main/java/app/avidmuxport/AboutScreen.kt`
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

- **Files:** `engine/src/hostTest/run.sh`, `engine/src/hostTest/cpp/animation_test.cpp`, `engine/src/hostTest/cpp/barcode.h`, `engine/src/hostTest/cpp/black_test.cpp`, `engine/src/hostTest/cpp/copy_test.cpp`, `engine/src/hostTest/cpp/decoder_test.cpp`, `engine/src/hostTest/cpp/encoder_test.cpp`, `engine/src/hostTest/cpp/extras_test.cpp`, `engine/src/hostTest/cpp/grab_test.cpp`, `engine/src/hostTest/cpp/helpers.h`, `engine/src/hostTest/cpp/images_test.cpp`, `engine/src/hostTest/cpp/index_test.cpp`, `engine/src/hostTest/cpp/join_test.cpp`, `engine/src/hostTest/cpp/output_test.cpp`, `engine/src/hostTest/cpp/pair_test.cpp`, `engine/src/hostTest/cpp/reencode_test.cpp`, `engine/src/hostTest/cpp/sample_test.cpp`, `engine/src/hostTest/cpp/smart_test.cpp`, `engine/src/hostTest/cpp/sound_test.cpp`, `engine/src/hostTest/cpp/sync.h`, `engine/src/hostTest/jni/android/bitmap.h`, `engine/src/hostTest/jni/android/log.h`, `engine/src/hostTest/jni/host_jni.cpp`, `app/src/test/java/app/avidmuxport/CompareTest.kt`, `app/src/test/java/app/avidmuxport/DecoderTest.kt`, `app/src/test/java/app/avidmuxport/EditingTest.kt`, `app/src/test/java/app/avidmuxport/EncoderTest.kt`, `app/src/test/java/app/avidmuxport/ExportingTest.kt`, `app/src/test/java/app/avidmuxport/FileSizeTest.kt`, `app/src/test/java/app/avidmuxport/FormatTest.kt`, `app/src/test/java/app/avidmuxport/Host.kt`, `app/src/test/java/app/avidmuxport/ImageSeriesTest.kt`, `app/src/test/java/app/avidmuxport/LayoutTest.kt`, `app/src/test/java/app/avidmuxport/MediaPickerTest.kt`, `app/src/test/java/app/avidmuxport/MoreExportsTest.kt`, `app/src/test/java/app/avidmuxport/NamedMarkerTest.kt`, `app/src/test/java/app/avidmuxport/PictureSizeTest.kt`, `app/src/test/java/app/avidmuxport/PictureViewTest.kt`, `app/src/test/java/app/avidmuxport/PlaybackTest.kt`, `app/src/test/java/app/avidmuxport/PrivateDataTest.kt`, `app/src/test/java/app/avidmuxport/ProjectsTest.kt`, `app/src/test/java/app/avidmuxport/ScreenTest.kt`, `app/src/test/java/app/avidmuxport/SoundScreenTest.kt`, `app/src/test/java/app/avidmuxport/SubtitleTest.kt`, `app/src/test/java/app/avidmuxport/TimelineArtTest.kt`, `app/src/test/resources/robolectric.properties`, `engine/src/main/cpp/reencode.cpp`, `engine/src/main/cpp/encoder.cpp`, `engine/src/main/cpp/decoder.cpp`
- **Reason, and whether it holds:** Most faults can be found without a phone. The brief requires both kinds of test.
- **Strongest alternative:** Test on a phone only. Gain: no `#ifndef __ANDROID__` in the engine. Cost: each test needs the phone, which is often not connected.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Bugs 1, 10, 23 and 25 have desktop tests. In `decoder_test`, FFmpeg's decoder lays out its pictures as phones do, so every way from the decoder to the encoder is tested without a phone. What differs from the phone is written in `docs/design-check.md`.

### 41. A script runs the phone tests and proves which tests ran on which build

- **Files:** `testclips/phone_tests.py`, `testclips/shipping_tests.py`, `testclips/push.sh`, `app/src/androidTest/java/app/avidmuxport/ExportTest.kt`, `app/src/androidTest/java/app/avidmuxport/PlayTest.kt`, `app/src/androidTest/java/app/avidmuxport/ReceiveTest.kt`, `app/src/androidTest/java/app/avidmuxport/ReopenTest.kt`, `app/src/androidTest/java/app/avidmuxport/TimelineSpeedTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/AnimationTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/BlackFramesTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/Clips.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/CopyTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/EncoderTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/GrabTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/HardwareDecodingTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/ImagesTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/IndexTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/JoinTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/ManyCutsTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/OutputsTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/PhoneDecoder.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/ReencodeTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/SmartCutTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/SoundTracksTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/Sync.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/VersionTest.kt`
- **Reason, and whether it holds:** Earlier phone results could not be tied to a commit. The script compares the lists of tests and the content of the files (4a5b5a9, 1a25454).
- **Strongest alternative:** `./gradlew connectedAndroidTest`. Gain: no script. Cost: it removes the app at the end, and with it the user's data, and it does not compare clips and APKs.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** The history of commits 4a5b5a9 to c434076 gives the gaps that it closes. It ran on a real phone in the phase check of Phase 3. Now it also compares the checksums of the FFmpeg libraries in the APK.

### 42. Test clips are made by a script, with the frame number in each picture and a beep each second

- **Files:** `testclips/make.py`, `engine/src/hostTest/cpp/barcode.h`, `engine/src/hostTest/cpp/sync.h`, `engine/src/androidTest/java/app/avidmuxport/engine/Clips.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/Sync.kt`, `.gitignore`, `.gitattributes`
- **Reason, and whether it holds:** A test can then read from the result which frame it sees and where each beep is.
- **Strongest alternative:** Real videos. Gain: closer to use. Cost: no exact answer to compare with, large files and unclear rights.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** All suites depend on it. `make.py --check` finds old clips.

### 43. A folder of numbered pictures is read as if it were one MOV file

- **Files:** `engine/src/main/cpp/images.cpp`, `engine/src/main/cpp/images.h`, `engine/src/main/java/app/avidmuxport/engine/Images.kt`, `app/src/main/java/app/avidmuxport/ImageSeries.kt`, `app/src/main/java/app/avidmuxport/ImagePicker.kt`, `engine/src/main/cpp/source.cpp`, `engine/src/main/cpp/jni.cpp`, `engine/src/hostTest/cpp/images_test.cpp`, `app/src/test/java/app/avidmuxport/ImageSeriesTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/ImagesTest.kt`
- **Reason, and whether it holds:** `images.h`: "so that the rest of the engine needs to know little about them". Stepping, cutting, joining and exporting then work as with any video. One picture is open at a time. In the app, the address of a series is that of its folder with a note at its end, so it fits wherever that of a video fits, also in projects.
- **Strongest alternative:** Turn the pictures into a real video file first. Gain: no code for a file that does not exist. Cost: time and storage before the user sees anything, and a loss of quality or a very large file.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `images_test` and `ImageSeriesTest`. A picture that is missing or damaged is named and does not stop the others. Only 10 other lines of the engine ask whether a source is made of images.

### 44. Subtitles made of text are read completely when a video opens, and the engine writes them anew for each cut

- **Files:** `engine/src/main/cpp/subtitles.cpp`, `engine/src/main/cpp/subtitles.h`, `engine/src/main/java/app/avidmuxport/engine/Subtitles.kt`, `engine/src/main/cpp/source.cpp`, `engine/src/hostTest/cpp/extras_test.cpp`, `engine/src/test/java/app/avidmuxport/engine/SubtitlesTest.kt`, `app/src/test/java/app/avidmuxport/SubtitleTest.kt`, `app/src/main/java/app/avidmuxport/SubtitleSheet.kt`
- **Reason, and whether it holds:** Text is small. A line that a cut goes through must be shortened, and one that began before the cut must still be shown. That is only possible if all lines are known.
- **Strongest alternative:** Copy the packets, as with sound. Gain: less code. Cost: lines at cuts start or end at the wrong time, and MKV and MP4 write them differently.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `extras_test` reads the lines of the results again, after cuts and in all three file types. `SubtitlesTest` checks which tracks a result has.

### 45. The text of added subtitle files is kept in the project, but only reading a project has a largest size

- **Files:** `app/src/main/java/app/avidmuxport/ProjectStore.kt`, `engine/src/main/java/app/avidmuxport/engine/Project.kt`, `engine/src/main/java/app/avidmuxport/engine/Subtitles.kt`, `app/src/main/java/app/avidmuxport/EditorViewModel.kt`
- **Reason, and whether it holds:** The text is in the project, so that it cannot get lost and needs no permission. That reason holds. Reading stops at 10 MB (`MAX_PROJECT`), so that the app does not load a huge file that is no project. Saving does not know this limit. Before Phase 4, a project held only a few numbers and could not get so large.
- **Strongest alternative:** Saving checks the same limit. If the project is too large, the app says so, names the subtitle files as the cause, and saves nothing. Reading says "This project is too large" instead of "This is not a video file".
- **Verdict:** `change`
- **Gain:** reliability. The user learns it while the edit is still open, not when they need the project again.
- **Risk:** low. Only projects above 10 MB are affected. Usual subtitle files have less than 0.5 MB.
- **Behavior affected:** saving a project above 10 MB gives a message. Nothing else.
- **Files to change:** `ProjectStore.kt`, `EditorViewModel.kt` (its error message for saving), a new test in `ProjectsTest.kt`, and bug 27 in `BUGS.md` and `BUGS_FIXED.md`.
- **What happened:** Waits for the choice of the user.
- **Evidence:** Shown by a trial at `06df435` (desktop, temporary test, not committed). Three added SRT files of 3.9 MB each, which the app allows, gave a project of 12,218,237 bytes. The app said "Saved as much.avidmux." and had no unsaved changes. Opening it again gave "This is not a video file that this app can read, or it is damaged."

### 46. A new file says nothing about the original unless the app knows the kind of fact, and the place is left out by default

- **Files:** `engine/src/main/java/app/avidmuxport/engine/Details.kt`, `engine/src/main/java/app/avidmuxport/engine/Edit.kt`, `engine/src/main/cpp/describe.cpp`, `engine/src/main/cpp/describe.h`, `engine/src/main/cpp/output.cpp`, `engine/src/main/cpp/output.h`, `app/src/main/java/app/avidmuxport/FactSettings.kt`, `app/src/main/java/app/avidmuxport/InfoSheet.kt`, `engine/src/hostTest/cpp/extras_test.cpp`, `engine/src/test/java/app/avidmuxport/engine/DetailsTest.kt`, `app/src/test/java/app/avidmuxport/PrivateDataTest.kt`
- **Reason, and whether it holds:** `ROADMAP.md` asks that private data does not leave the phone by accident. A list of what is kept is safer than a list of what is removed: a new kind of tag that nobody knows stays out. The place is private for most users, also in subtitles of drones.
- **Strongest alternative:** Copy all tags and remove the known private ones. Gain: nothing gets lost. Cost: what the app does not know leaks.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `PrivateDataTest.thePlaceIsLeftOutUnlessTheUserWantsIt`, and `extras_test`, which searches the finished files for the place. The list of what each file type can store is checked by `extras_test`.

### 47. The app also offers file types in which Android's own reader does not find everything, and says so before

- **Files:** `engine/src/main/java/app/avidmuxport/engine/Container.kt`, `engine/src/main/java/app/avidmuxport/engine/Edit.kt`, `app/src/main/java/app/avidmuxport/ExportSheet.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/OutputsTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/SoundTracksTest.kt`
- **Reason, and whether it holds:** The user decided it ("offer the warning"). Other players read these files. What Android finds is a table in `Container.kt`.
- **Strongest alternative:** Offer only what Android finds. Gain: no table and no warnings. Cost: no FLV at all and no HEVC in TS files, although the brief asks for these file types.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `OutputsTest` compares the table with what the phone finds, for each pair.

### 48. Four encoders in the app stand beside the phone's, and two of them always look at the whole video first if there is a bitrate

- **Files:** `engine/src/main/cpp/encoder.cpp`, `engine/src/main/cpp/encoder.h`, `engine/src/main/java/app/avidmuxport/engine/VideoSettings.kt`, `app/src/main/java/app/avidmuxport/EncoderSettings.kt`, `engine/ffmpeg/build.sh`, `engine/src/hostTest/cpp/encoder_test.cpp`, `app/src/test/java/app/avidmuxport/EncoderTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/EncoderTest.kt`
- **Reason, and whether it holds:** The brief asks for x264, x265, SVT-AV1 and libvpx: the same result on every phone, 10 bits and HDR, and AV1 and VP9 on phones without a chip for them. `encoder.h` gives the reason for two passes: with one, x265 made a video of 12 seconds 22 % too large, and libvpx 12 % too small.
- **Strongest alternative:** x264 and the phone's encoders only. Gain: smaller libraries and fewer settings. Cost: it breaks the brief, and phones without a chip for AV1 or VP9 could not make them.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `encoder_test` and `EncoderTest` on desktop and phone. Bitrates are at most 6.2 % off. The four encoders add 13 MB to the libraries.

### 49. A file of a chosen size is made by trying again with fewer bits, at most three times

- **Files:** `engine/src/main/java/app/avidmuxport/engine/FileSize.kt`, `app/src/main/java/app/avidmuxport/ExportManager.kt`, `app/src/main/java/app/avidmuxport/EncoderSettings.kt`, `app/src/test/java/app/avidmuxport/FileSizeTest.kt`
- **Reason, and whether it holds:** No encoder meets a size exactly, and the user must never get a larger file than chosen. If the third try is too large as well, nothing is saved and the app says why.
- **Strongest alternative:** One try with a large reserve. Gain: never a second export. Cost: every file is much smaller, and so worse, than it could be.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `FileSizeTest`: 81 to 99 % of the chosen size, with every encoder and file type. On the phone 94 to 99 % in the first try.

### 50. Before an export with the phone's decoder, the app compares some frames with software, and a wrong decoder is not used again

- **Files:** `engine/src/main/cpp/decoder.cpp`, `engine/src/main/cpp/decoder.h`, `engine/src/main/java/app/avidmuxport/engine/HardwareDecoding.kt`, `app/src/main/java/app/avidmuxport/PhoneDecoders.kt`, `app/src/main/java/app/avidmuxport/ExportManager.kt`, `app/src/test/java/app/avidmuxport/DecoderTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/HardwareDecodingTest.kt`
- **Reason, and whether it holds:** Decoders differ between phones, and the app was tested on two only. Up to 48 frames of each video are compared. If the decoder fails, no file stays and the app offers the same export with software. It never switches without a word, so the user knows what made the file.
- **Strongest alternative:** Trust the decoder. Gain: exports start a moment earlier. Cost: a wrong picture in the file that nobody notices.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `DecoderTest.aDecoderThatShowsSomethingWrongIsNotUsedAgain`, `.aDecoderThatFailsLeavesNoFileAndSoftwareIsOffered`, and `HardwareDecodingTest.whatGoesWrongIsNoticed` on both phones.

### 51. A picture that keeps its size, bits and colors goes from the decoder to the encoder without a copy

- **Files:** `engine/src/main/cpp/reencode.cpp`, `engine/src/main/cpp/decoder.cpp`, `engine/src/main/cpp/decoder.h`, `engine/src/hostTest/cpp/decoder_test.cpp`, `engine/src/androidTest/java/app/avidmuxport/engine/HardwareDecodingTest.kt`
- **Reason, and whether it holds:** The first version brought every picture into the layout of software and back. That cost much of the energy that the phone's decoder saves.
- **Strongest alternative:** One layout for all pictures. Gain: one way instead of several. Cost: see the evidence.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `docs/phase-4-checks.md`, Part D: HEVC in 4K needed 0.065 J per frame before and 0.038 J after, with 10 bits 0.137 and 0.051 J. These are means of two long runs in alternating order, not 7 short ones, as the rule for battery asks. `decoder_test` checks every way with 115 videos.

### 52. The engine writes GIF and WebP files and tells their size beforehand from a few frames

- **Files:** `engine/src/main/cpp/animation.cpp`, `engine/src/main/cpp/animation.h`, `engine/src/main/java/app/avidmuxport/engine/Animation.kt`, `app/src/main/java/app/avidmuxport/MoreExports.kt`, `engine/src/hostTest/cpp/animation_test.cpp`, `engine/src/androidTest/java/app/avidmuxport/engine/AnimationTest.kt`, `app/src/test/java/app/avidmuxport/MoreExportsTest.kt`
- **Reason, and whether it holds:** A GIF file gets large quickly, so the user has to know the size before. FFmpeg does the encoding. Each frame is shown as long as in the video.
- **Strongest alternative:** Android's own classes. They cannot write GIF or animated WebP files. For the size: make the whole file first. Cost: the user waits after each change of a setting.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `animation_test`: the expected size is 0.96 to 1.03 times the real one, and each of 124 clips shows the right frame at each moment.

### 53. Small pictures and the waveform are made for the visible part only, on a slow thread of their own, and kept in at most 64 MB of files

- **Files:** `app/src/main/java/app/avidmuxport/TimelineArt.kt`, `app/src/main/java/app/avidmuxport/ArtCache.kt`, `app/src/main/java/app/avidmuxport/TimelineView.kt`, `engine/src/main/cpp/decoder.cpp`, `engine/src/main/java/app/avidmuxport/engine/Loudness.kt`, `app/src/test/java/app/avidmuxport/TimelineArtTest.kt`, `app/src/androidTest/java/app/avidmuxport/TimelineSpeedTest.kt`
- **Reason, and whether it holds:** Playing and stepping come first. A small picture is always the nearest keyframe, which needs no other frames. Files in the cache folder survive a restart, and Android may delete them. Their names say nothing about the video.
- **Strongest alternative:** Make everything when a video opens. Gain: simpler code. Cost: minutes of work for long videos, most of it never seen.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `TimelineSpeedTest` on the phone, 4K video of 20 minutes: a step took 26 ms with them and 23.5 ms without, a jump 170 and 178 ms, and no picture was dropped while playing.

### 54. Markers are points between frames, and markers with a name are the chapters of the file

- **Files:** `engine/src/main/java/app/avidmuxport/engine/Draft.kt`, `engine/src/main/java/app/avidmuxport/engine/Timeline.kt`, `engine/src/main/java/app/avidmuxport/engine/Project.kt`, `app/src/main/java/app/avidmuxport/GoToPanel.kt`, `app/src/main/java/app/avidmuxport/Snapping.kt`, `engine/src/test/java/app/avidmuxport/engine/DraftTest.kt`, `app/src/test/java/app/avidmuxport/NamedMarkerTest.kt`
- **Reason, and whether it holds:** The user decided the first part, as in Avidemux: "Set end" does not take the frame that is shown. Two markers at one place can then mark nothing. One kind of marker serves for finding places and for chapters, so that a cut moves both in the same way.
- **Strongest alternative:** The end marker belongs to the marked part, as in Phase 3. Gain: no new project version. Cost: against the decision of the user.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `DraftTest.namedMarkersMoveWithTheirSegment` compares the frame of each name after every possible move. `ProjectTest` opens older projects with the same frames marked.

### 55. The app has its own list of the videos on the phone, beside the pickers of Android

- **Files:** `app/src/main/java/app/avidmuxport/MediaPicker.kt`, `app/src/main/AndroidManifest.xml`, `app/src/test/java/app/avidmuxport/MediaPickerTest.kt`, `testclips/shipping_tests.py`
- **Reason, and whether it holds:** The user asked for it, with the choice between all videos, some, or none. The pickers of Android stay and need no permission. A version without the list only has to leave out the permissions in the manifest.
- **Strongest alternative:** Only the photo picker of Android. Gain: no permission and one file less. Cost: against the wish of the user.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `MediaPickerTest`, 12 tests for Android 10 to 17, and `shipping_tests.py` with Android's own questions on the phone.

### 56. What the user chooses for the app is in its settings, and what belongs to one edit is in the edit

- **Files:** `app/src/main/java/app/avidmuxport/Settings.kt`, `engine/src/main/java/app/avidmuxport/engine/Draft.kt`, `engine/src/main/java/app/avidmuxport/engine/Project.kt`, `app/src/main/java/app/avidmuxport/EditorViewModel.kt`, `app/src/main/java/app/avidmuxport/PhoneDecoders.kt`
- **Reason, and whether it holds:** `Settings.kt`: "What belongs to an edit is in its draft instead". The way to encode can be both: the settings hold the usual way, and an edit can have its own. The phone's decoder is a matter of the phone, so projects do not hold it.
- **Strongest alternative:** Everything in the settings. Gain: one place. Cost: opening an old project would export it in another way than before.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `EncoderTest.settingsCanBeKeptForEveryVideo`, `.aProjectKeepsItsSettings` and `DecoderTest.theChoiceIsRememberedAndTheResultIsTheSame`.

### 57. Comparing an export with its original uses a second store of still pictures, which keeps the original open afterwards

- **Files:** `app/src/main/java/app/avidmuxport/Comparison.kt`, `app/src/main/java/app/avidmuxport/CompareScreen.kt`, `app/src/main/java/app/avidmuxport/Stills.kt`, `app/src/main/java/app/avidmuxport/EditorViewModel.kt`, `app/src/test/java/app/avidmuxport/CompareTest.kt`
- **Reason, and whether it holds:** A second store is right: the editor keeps its pictures while the user compares, and both videos have a decoder. But when the comparison ends, only the decoder of the new file is closed (`endComparison`). That of the original stays, with up to 160 MB of pictures, until its video is closed. No reason is written down. Not necessary.
- **Strongest alternative:** Close both decoders when the comparison ends.
- **Verdict:** `change`
- **Gain:** resources. Up to 160 MB of pictures, and what the decoder itself needs. With less free memory, Android stops the app sooner, and encoders such as SVT-AV1 may not get enough.
- **Risk:** low. The next comparison opens the original again, for one frame.
- **Behavior affected:** none that the user can see.
- **Files to change:** `Stills.kt`, `EditorViewModel.kt`, and a new test in `CompareTest.kt`.
- **What happened:** Waits for the choice of the user.
- **Evidence:** Shown in the code, and by a trial at `06df435` (temporary test, not committed) with a 1080p video of 50 frames: 0 decoders before comparing, 2 while comparing, 1 after it. The number does not vary and is the same on a phone, as the same Kotlin code runs there. Desktop only, one run: the app had 980 MB in use after the comparison, and 704 MB when that decoder was closed too.

### 58. The app asks before it starts an encoder that needs more memory than is free

- **Files:** `engine/src/main/java/app/avidmuxport/engine/VideoSettings.kt`, `app/src/main/java/app/avidmuxport/EncoderSettings.kt`, `app/src/test/java/app/avidmuxport/EncoderTest.kt`, `app/src/test/java/app/avidmuxport/FormatTest.kt`
- **Reason, and whether it holds:** Android stops an app that takes too much memory, and the export is lost. How much each encoder needs for each pixel was measured on a phone.
- **Strongest alternative:** Refuse such an export. Gain: it never fails in this way. Cost: the numbers are only about right, and Android can often free memory.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `EncoderTest.anEncoderThatNeedsTooMuchMemoryIsNotStartedWithoutAsking`, `FormatTest.encodersThatNeedMuchMemory`.

### 59. Messages and panels lie over the controls and never change the place or size of the picture

- **Files:** `app/src/main/java/app/avidmuxport/Messages.kt`, `app/src/main/java/app/avidmuxport/GoToPanel.kt`, `app/src/main/java/app/avidmuxport/EditorScreen.kt`, `app/src/main/java/app/avidmuxport/Picture.kt`, `app/src/main/java/app/avidmuxport/PictureSize.kt`, `app/src/test/java/app/avidmuxport/LayoutTest.kt`, `app/src/test/java/app/avidmuxport/PictureSizeTest.kt`
- **Reason, and whether it holds:** The brief asks for more room for the picture. In 0.3.0 a message pushed it and made it smaller, while the user was looking at it.
- **Strongest alternative:** The snackbar of Material. Gain: no code of our own. Cost: it shows one message at a time, but the progress of an export and a warning can be there together.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `LayoutTest.nothingMovesThePictureInPortrait` and `…InLandscape`.

### 60. A few small rules exist in C++ and in Kotlin

- **Files:** `engine/src/main/cpp/output.h`, `engine/src/main/cpp/encoder.h`, `engine/src/main/java/app/avidmuxport/engine/Container.kt`, `engine/src/main/java/app/avidmuxport/engine/VideoSettings.kt`, `engine/src/main/java/app/avidmuxport/engine/HardwareDecoding.kt`, `engine/src/main/cpp/decoder.cpp`, `engine/src/androidTest/java/app/avidmuxport/engine/OutputsTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/HardwareDecodingTest.kt`
- **Reason, and whether it holds:** They are `isRaw` and `storesLook` (one line each), `takesTwoPasses`, and which decoder of the phone FFmpeg takes. The engine decides what is done. The screen needs the answer without waiting, or before a file is open. For the decoder, FFmpeg gives only an error, but the user has to read the reason.
- **Strongest alternative:** Ask the engine through JNI each time, as in decision 17. Gain: each rule exists once. Cost: a native function for each line, and FFmpeg has none that tells which decoder it would take.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Unlike decision 17, both copies are used, and the tests hold them against what the engine does: `OutputsTest` holds `storesLook` against the finished files, and `HardwareDecodingTest` runs each decoder that Kotlin promises. For two passes each copy has a test of its own (`encoder_test` and `EncoderTest`); there, Kotlin only writes the text.

### Seen, but not proposed

- Seven places in the engine make an empty picture with the same four lines. That is how a file is split into helpers, and no fault came from it.
- Pictures are fitted between black borders in four places (exports, images, GIF and WebP, contact sheets). Each has another layout of the pixels and rounds in its own way, so one function would not be simpler.
- The folders for exports and the names of the APKs still say "AvidmuxPort". The change to the new name is a task of its own.

## 4. Questions for the user

1. **What should the app do if a file cannot be read to its end while it is being opened?** (decision 8, Phase 3)
   - Answer (24 December 2026): if the storage fails, do not open the file and say why. If the file itself is cut off or damaged, open what can be read.
2. **Should a later version be a small release build?** (decision 38, Phase 3)
   - Answer (24 December 2026): yes, in Phase 4. From then on, each release on GitHub has both the debug and the shipping APK.
3. **Should decisions 20 and 31 be measured on a phone in this phase?** Both need a trial version of the app on the phone, for about one hour each.
   - No answer yet.

The list of tests in `README.md` misses no test of the project. `smart_test` and `SmartCutTest` are named as experiments.

## 5. Test commands and results

The review changed no code and ran none of the project's tests. Its trial ran on `06df435` in a temporary worktree, which has been removed:

| Trial | Result |
|---|---|
| `./gradlew :app:testDebugUnitTest --tests 'app.avidmuxport.Trial*' -PrequireHostTests`, two temporary tests | Decisions 45 and 57 |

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
| `app/src/androidTest/java/app/avidmuxport/ExportTest.kt` | read |
| `app/src/androidTest/java/app/avidmuxport/PlayTest.kt` | read |
| `app/src/androidTest/java/app/avidmuxport/ReceiveTest.kt` | read |
| `app/src/androidTest/java/app/avidmuxport/ReopenTest.kt` | read |
| `app/src/androidTest/java/app/avidmuxport/TimelineSpeedTest.kt` | read |
| `app/src/check/res/drawable/ic_launcher_background.xml` | read |
| `app/src/check/res/values/strings.xml` | read |
| `app/src/main/AndroidManifest.xml` | read |
| `app/src/main/java/app/avidmuxport/AboutScreen.kt` | read |
| `app/src/main/java/app/avidmuxport/App.kt` | read |
| `app/src/main/java/app/avidmuxport/ArtCache.kt` | read |
| `app/src/main/java/app/avidmuxport/CompareScreen.kt` | read |
| `app/src/main/java/app/avidmuxport/Comparison.kt` | read |
| `app/src/main/java/app/avidmuxport/ContactSheet.kt` | read |
| `app/src/main/java/app/avidmuxport/DiagnosticLog.kt` | read |
| `app/src/main/java/app/avidmuxport/EditPlayer.kt` | read |
| `app/src/main/java/app/avidmuxport/EditorScreen.kt` | read |
| `app/src/main/java/app/avidmuxport/EditorViewModel.kt` | read |
| `app/src/main/java/app/avidmuxport/EncoderSettings.kt` | read |
| `app/src/main/java/app/avidmuxport/ExportManager.kt` | read |
| `app/src/main/java/app/avidmuxport/ExportService.kt` | read |
| `app/src/main/java/app/avidmuxport/ExportSheet.kt` | read |
| `app/src/main/java/app/avidmuxport/FactSettings.kt` | read |
| `app/src/main/java/app/avidmuxport/Format.kt` | read |
| `app/src/main/java/app/avidmuxport/FullScreen.kt` | read |
| `app/src/main/java/app/avidmuxport/GoToPanel.kt` | read |
| `app/src/main/java/app/avidmuxport/ImagePicker.kt` | read |
| `app/src/main/java/app/avidmuxport/ImageSeries.kt` | read |
| `app/src/main/java/app/avidmuxport/InfoSheet.kt` | read |
| `app/src/main/java/app/avidmuxport/LookSettings.kt` | read |
| `app/src/main/java/app/avidmuxport/MainActivity.kt` | read |
| `app/src/main/java/app/avidmuxport/MediaPicker.kt` | read |
| `app/src/main/java/app/avidmuxport/Messages.kt` | read |
| `app/src/main/java/app/avidmuxport/MoreExports.kt` | read |
| `app/src/main/java/app/avidmuxport/PhoneDecoders.kt` | read |
| `app/src/main/java/app/avidmuxport/Picture.kt` | read |
| `app/src/main/java/app/avidmuxport/PictureSize.kt` | read |
| `app/src/main/java/app/avidmuxport/PictureZoom.kt` | read |
| `app/src/main/java/app/avidmuxport/PlayedSound.kt` | read |
| `app/src/main/java/app/avidmuxport/ProjectStore.kt` | read |
| `app/src/main/java/app/avidmuxport/Settings.kt` | read |
| `app/src/main/java/app/avidmuxport/Snapping.kt` | read |
| `app/src/main/java/app/avidmuxport/SoundSheet.kt` | read |
| `app/src/main/java/app/avidmuxport/Stills.kt` | read |
| `app/src/main/java/app/avidmuxport/SubtitleSheet.kt` | read |
| `app/src/main/java/app/avidmuxport/Theme.kt` | read |
| `app/src/main/java/app/avidmuxport/TimelineArt.kt` | read |
| `app/src/main/java/app/avidmuxport/TimelineView.kt` | read |
| `app/src/main/java/app/avidmuxport/Videos.kt` | read |
| `app/src/main/java/app/avidmuxport/Viewport.kt` | read |
| `app/src/main/res/values/strings.xml` | read |
| `app/src/main/res/values/themes.xml` | read |
| `app/src/test/java/app/avidmuxport/CompareTest.kt` | read |
| `app/src/test/java/app/avidmuxport/DecoderTest.kt` | read |
| `app/src/test/java/app/avidmuxport/EditingTest.kt` | read |
| `app/src/test/java/app/avidmuxport/EncoderTest.kt` | read |
| `app/src/test/java/app/avidmuxport/ExportingTest.kt` | read |
| `app/src/test/java/app/avidmuxport/FileSizeTest.kt` | read |
| `app/src/test/java/app/avidmuxport/FormatTest.kt` | read |
| `app/src/test/java/app/avidmuxport/Host.kt` | read |
| `app/src/test/java/app/avidmuxport/ImageSeriesTest.kt` | read |
| `app/src/test/java/app/avidmuxport/LayoutTest.kt` | read |
| `app/src/test/java/app/avidmuxport/MediaPickerTest.kt` | read |
| `app/src/test/java/app/avidmuxport/MoreExportsTest.kt` | read |
| `app/src/test/java/app/avidmuxport/NamedMarkerTest.kt` | read |
| `app/src/test/java/app/avidmuxport/PictureSizeTest.kt` | read |
| `app/src/test/java/app/avidmuxport/PictureViewTest.kt` | read |
| `app/src/test/java/app/avidmuxport/PlaybackTest.kt` | read |
| `app/src/test/java/app/avidmuxport/PrivateDataTest.kt` | read |
| `app/src/test/java/app/avidmuxport/ProjectsTest.kt` | read |
| `app/src/test/java/app/avidmuxport/ScreenTest.kt` | read |
| `app/src/test/java/app/avidmuxport/SoundScreenTest.kt` | read |
| `app/src/test/java/app/avidmuxport/SubtitleTest.kt` | read |
| `app/src/test/java/app/avidmuxport/TimelineArtTest.kt` | read |
| `app/src/test/resources/robolectric.properties` | read |
| `build.gradle.kts` | read |
| `engine/build.gradle.kts` | read |
| `engine/consumer-rules.pro` | read |
| `engine/ffmpeg/build.sh` | read |
| `engine/ffmpeg/patches/0001-mediacodecenc-input-layout.patch` | read |
| `engine/ffmpeg/patches/0002-mediacodec-av1-ten-bits.patch` | read |
| `engine/ffmpeg/patches/0003-mediacodecenc-keep-keyframes.patch` | read |
| `engine/ffmpeg/patches/0004-mediacodecdec-ten-bits.patch` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/AnimationTest.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/BlackFramesTest.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/Clips.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/CopyTest.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/EncoderTest.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/GrabTest.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/HardwareDecodingTest.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/ImagesTest.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/IndexTest.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/JoinTest.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/ManyCutsTest.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/OutputsTest.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/PhoneDecoder.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/ReencodeTest.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/SmartCutTest.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/SoundTracksTest.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/Sync.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/VersionTest.kt` | read |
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
| `engine/src/main/java/app/avidmuxport/engine/Animation.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/BlackFrames.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/Container.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/CopyPlan.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/Details.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/Draft.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/Edit.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/FileSize.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/FrameIndex.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/HardwareDecoding.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/Images.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/Languages.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/Loudness.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/Native.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/Project.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/Sound.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/Subtitles.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/Timeline.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/VideoSettings.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/VideoSource.kt` | read |
| `engine/src/test/java/app/avidmuxport/engine/CopyPlanTest.kt` | read |
| `engine/src/test/java/app/avidmuxport/engine/DetailsTest.kt` | read |
| `engine/src/test/java/app/avidmuxport/engine/DraftTest.kt` | read |
| `engine/src/test/java/app/avidmuxport/engine/FakeFootage.kt` | read |
| `engine/src/test/java/app/avidmuxport/engine/FrameIndexTest.kt` | read |
| `engine/src/test/java/app/avidmuxport/engine/FrameRateTest.kt` | read |
| `engine/src/test/java/app/avidmuxport/engine/ProjectTest.kt` | read |
| `engine/src/test/java/app/avidmuxport/engine/SoundTest.kt` | read |
| `engine/src/test/java/app/avidmuxport/engine/SubtitlesTest.kt` | read |
| `engine/src/test/java/app/avidmuxport/engine/TimelineTest.kt` | read |
| `gradle.properties` | read |
| `gradle/libs.versions.toml` | read |
| `gradle/wrapper/gradle-wrapper.properties` | read |
| `settings.gradle.kts` | read |
| `testclips/make.py` | read |
| `testclips/phone_tests.py` | read |
| `testclips/push.sh` | read |
| `testclips/shipping_tests.py` | read |
| `tools/release.py` | read |
