# Design decisions

Written by the [design check](design-check.md).

## 1. State

- **Date:** 23 December 2026
- **Phase:** 3, audio, version 0.3.0
- **Last commit examined:** `e5ecc87`
- **Start of the improvement:** `d957354`
- **Review:** complete. It was the first one, so it read every file.
- **Whole check:** complete on 24 December 2026. The user chose decisions 4, 8 and 17, and all three are done. No question is open. Decisions 20 and 31 stay `measure first`: each needs a trial version of its own on a phone, and none was built in this phase.

The review found 42 decisions: 37 `keep`, 2 `change`, 3 `measure first`, 0 `removed`. After the measurement on the phone it is 37 `keep`, 3 `change`, 2 `measure first`.

## 2. Decisions

| # | Decision | Location | Verdict | Outcome | Notes |
|---|---|---|---|---|---|
| 1 | The engine is C++ over the FFmpeg libraries, behind JNI | `jni.cpp`, `common.h` and others | `keep` |  |  |
| 2 | FFmpeg, dav1d, Opus and LAME come from one pinned script, with one patch | `build.sh`, `0001-mediacodecenc-input-layout.patch` | `keep` |  | `docs/phase-check.md` asks for hashes in `BUILD_INFO.txt` when `build.sh` next changes. It did not change. |
| 3 | libavfilter is built and shipped, but nothing uses it | `build.sh`, `CMakeLists.txt` and others | `keep` |  |  |
| 4 | The C++ code in the APK is compiled without optimization | `engine/build.gradle.kts`, `CMakeLists.txt` and others | `change` | done | Commit `6e63d37`. Was `measure first`. The phone showed 28 to 72% less time for four of six jobs. |
| 5 | Kotlin holds a number for each open file, and work in progress shares ownership of it | `jni.cpp`, `source.h` and others | `keep` |  |  |
| 6 | An edit crosses JNI as flat arrays, and file information comes back as JSON | `jni.cpp`, `Edit.kt` and others | `keep` |  |  |
| 7 | Opening reads the whole file and inspects every video packet | `source.cpp`, `source.h` and others | `keep` |  |  |
| 8 | When a file cannot be read to its end, the engine takes that as the end of the video or sound | `source.cpp`, `source.h` and others | `change` | done | Commit `2a1414d`. It was also a bug, 14. A crash found on the way, bug 15, is fixed in `0e39364`. |
| 9 | A lossless export cuts only at clean places and keeps parameter sets inside the stream | `remux.cpp`, `remux.h` and others | `keep` |  |  |
| 10 | Copied sound is lined up with the picture again at every cut | `soundwrite.cpp`, `sound.cpp` and others | `keep` |  |  |
| 11 | The engine reads and writes through file descriptors, and moves the MP4 index to the front itself | `fd_io.cpp`, `fd_io.h` and others | `keep` |  |  |
| 12 | One place turns cuts, shifts and added files into times | `sound.cpp`, `sound.h` and others | `keep` |  |  |
| 13 | The preview, the search for the peak and every conversion read the same finished sound | `audio.cpp`, `audio.h` and others | `keep` |  |  |
| 14 | Picture and sound are planned separately, and both exporters drive the same sound writers | `soundwrite.cpp`, `soundwrite.h` and others | `keep` |  |  |
| 15 | An added audio file is read once in full to note its real times | `sound.cpp`, `sound.h` and others | `keep` |  |  |
| 16 | Cut FLAC sound is numbered anew by our own code | `flac.cpp`, `flac.h` and others | `keep` |  |  |
| 17 | The rule "which file type fits this sound" exists twice, and the desktop test checks the copy that the app does not use | `soundwrite.cpp`, `soundwrite.h` and others | `change` | done | Commit `14208e5`. |
| 18 | The engine decodes pictures in software, by frame number | `decoder.cpp`, `decoder.h` and others | `keep` |  |  |
| 19 | Re-encoding uses the phone's encoder: constant bitrate, 1.3 times the source, no B-frames | `reencode.cpp`, `reencode.h` and others | `keep` |  |  |
| 20 | Re-encoding does its steps one after the other on one thread | `reencode.cpp`, `render.cpp` and others | `measure first` |  | Needs a phone. Measure first how long each step takes. |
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
| 31 | Still pictures come from one thread, with at most two decoders and a store of decoded frames | `Stills.kt`, `EditorViewModel.kt` and others | `measure first` |  | Needs a phone. Measure the memory and the time of single steps. |
| 32 | Exports run apart from the screens, one at a time, with a foreground service | `ExportManager.kt`, `ExportService.kt` and others | `keep` |  |  |
| 33 | Results are written as hidden files in the shared storage, and left-over ones are deleted at the start | `ExportManager.kt`, `App.kt` | `keep` |  | Phase 7 plans to continue after a restart. It has to order this clean-up after that; it does not have to undo it. |
| 34 | The edit is kept in a session file shortly after each change | `ProjectStore.kt`, `EditorViewModel.kt` | `keep` |  |  |
| 35 | The app takes lasting permission to read chosen files and never gives it back | `Videos.kt`, `ProjectStore.kt` | `keep` |  |  |
| 36 | The activity handles turning by itself | `AndroidManifest.xml`, `MainActivity.kt` and others | `keep` |  |  |
| 37 | The diagnostic log never holds names, and nothing is sent | `DiagnosticLog.kt`, `AboutScreen.kt` | `keep` |  |  |
| 38 | The app is delivered as a debug build | `app/build.gradle.kts`, `engine/build.gradle.kts` and others | `keep` |  | See question 2. |
| 39 | Versions of all libraries are fixed in one list, and no library wires the parts together | `libs.versions.toml`, `gradle.properties` and others | `keep` |  |  |
| 40 | Desktop tests use the same engine code, with x264 and x265 in place of the phone's encoder | `run.sh`, `host_jni.cpp` and others | `keep` |  |  |
| 41 | A script runs the phone tests and proves which tests ran on which build | `phone_tests.py`, `push.sh` and others | `keep` |  | It has never run on a real phone. The phase check does that. |
| 42 | Test clips are made by a script, with the frame number in each picture and a beep each second | `make.py`, `barcode.h` and others | `keep` |  |  |

## 3. Each decision

### 1. The engine is C++ over the FFmpeg libraries, behind JNI

- **Files:** `engine/src/main/cpp/jni.cpp`, `engine/src/main/cpp/common.h`, `engine/src/main/cpp/CMakeLists.txt`, `engine/src/main/java/app/avidmuxport/engine/Native.kt`
- **Reason, and whether it holds:** `BUILD_PROMPT.md`, "Stack", requires it: "FFmpeg libraries through a small C/C++ JNI layer. Never run an ffmpeg binary." Frame-exact work needs single packets and frames. Still necessary.
- **Strongest alternative:** Android's own `MediaExtractor`, `MediaCodec` and `MediaMuxer`. Gain: a much smaller app and no native build. Cost: fewer file types, and results that differ between phones.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Android's reader does not find `avc3` video (bug 6), AC3 in MKV (bug 8) or AC3 files (bug 9). FFmpeg handles all three.

### 2. FFmpeg, dav1d, Opus and LAME come from one pinned script, with one patch

- **Files:** `engine/ffmpeg/build.sh`, `engine/ffmpeg/patches/0001-mediacodecenc-input-layout.patch`
- **Reason, and whether it holds:** The brief requires official sources, pinned versions, checksums and a check that each component is present. The patch fixes shifted colors: FFmpeg ignored the stride and slice height of the phone's encoder (commit bc674b0).
- **Strongest alternative:** A ready-made FFmpeg package. Gain: no build of our own. Cost: no control of components, license and patch, and the brief rules it out.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `build.sh` fails if a component is missing, as `configure` ignores unknown names silently. The color fault is in the table at the end of `BUGS_FIXED.md`.

### 3. libavfilter is built and shipped, but nothing uses it

- **Files:** `engine/ffmpeg/build.sh`, `engine/src/main/cpp/CMakeLists.txt`, `engine/src/hostTest/run.sh`
- **Reason, and whether it holds:** No reason is written down for shipping it before it is used. Not necessary today.
- **Strongest alternative:** Leave it out. Gain: 214,800 bytes. Cost: Phase 5 ("video filters") in `ROADMAP.md` needs it, so the change would have to be undone, and FFmpeg would be built twice more.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** No source file calls an `avfilter_*` function. The library is 0.4% of the APK, far below the 10% that is worth a change.

### 4. The C++ code in the APK is compiled without optimization

- **Files:** `engine/build.gradle.kts`, `engine/src/main/cpp/CMakeLists.txt`, `engine/src/hostTest/run.sh`
- **Reason, and whether it holds:** Reason unknown. No build type is set for CMake, so the debug build gets none of the `-O` options. The desktop tests use `-O2`.
- **Strongest alternative:** Set `-DCMAKE_BUILD_TYPE=RelWithDebInfo` in `engine/build.gradle.kts`. Gain: less waiting where our own C++ does the work. Cost: native debugging is less exact, and all phone tests have to run on the new library (they are open anyway).
- **Verdict:** `change` (it was `measure first` in the review)
- **Gain:** speed, see the measurement on the phone.
- **Risk:** low. The desktop tests already used `-O2`. All phone tests have to run on the new library.
- **Behavior affected:** none but the time that jobs take.
- **Files to change:** `engine/build.gradle.kts`.
- **What happened:** The user agreed to measure on 24 December 2026, and after that to use it. Done in `6e63d37`, for debug and release builds.
- **Measurement on the phone:** Xiaomi 23049PCD8I, Android 17, not charging, screen on, thermal status 0 before every run. Both libraries were
  built from `02e1986` with the same settings but for the build type, and were in one APK (the test app of the engine). A temporary test ran the six jobs with one
  of them, alternated, in a new process each time. One warm-up and 7 counted runs each way, chosen gain 10%. An earlier attempt stopped when the
  Wi-Fi connection was lost; it is not counted. Median (lowest to highest), in ms:

| Job | `-O0` | `-O2` | Gain |
|---|---|---|---|
| Open a video of 10 minutes | 93 (80–94) | 67 (58–71) | 28% |
| Search 25 frames of a 4K video for black | 799 (718–839) | 498 (430–527) | 38% |
| Save one 10-bit picture as PNG, 1080p | 256 (243–363) | 171 (169–179) | 33% |
| Decode and draw 25 still pictures, 1080p | 730 (723–774) | 734 (712–740) | not proven |
| Highest peak of 10 minutes of sound | 1359 (1338–1360) | 386 (380–386) | 72% |
| Frame-exact export of a 1080p clip | 1166 (903–1328) | 1166 (883–1269) | not proven |

For the four proven jobs, the ranges are apart when the worst new and the best old result are left out. FFmpeg does the work of the other two, and it
was optimized before. All runs:

- Open a video of 10 minutes, `-O0`: warm-up 99; 94, 93, 93, 93, 80, 94, 93
- Open a video of 10 minutes, `-O2`: warm-up 68; 67, 71, 68, 67, 67, 67, 58
- Search 25 frames of a 4K video for black, `-O0`: warm-up 846; 796, 814, 718, 799, 764, 819, 839
- Search 25 frames of a 4K video for black, `-O2`: warm-up 501; 470, 430, 498, 500, 527, 501, 483
- Save one 10-bit picture as PNG, 1080p, `-O0`: warm-up 253; 243, 270, 256, 256, 363, 252, 269
- Save one 10-bit picture as PNG, 1080p, `-O2`: warm-up 171; 171, 179, 170, 169, 171, 177, 171
- Decode and draw 25 still pictures, 1080p, `-O0`: warm-up 736; 723, 725, 730, 733, 723, 774, 730
- Decode and draw 25 still pictures, 1080p, `-O2`: warm-up 705; 731, 735, 712, 734, 736, 740, 725
- Highest peak of 10 minutes of sound, `-O0`: warm-up 1357; 1360, 1338, 1357, 1359, 1360, 1360, 1358
- Highest peak of 10 minutes of sound, `-O2`: warm-up 385; 386, 380, 385, 386, 386, 386, 386
- Frame-exact export of a 1080p clip, `-O0`: warm-up 1171; 1166, 903, 1328, 1165, 1219, 1199, 1122
- Frame-exact export of a 1080p clip, `-O2`: warm-up 1195; 1092, 883, 1201, 1166, 1110, 1269, 1213

- **Evidence:** The debug flags in `build.ninja` have no `-O`; those of a release build have `-O2`. Desktop only, `-O0` against `-O2`, same machine and clips, alternated, one warm-up and 7 counted runs each way, chosen gain 10%. Median (lowest to highest), in ms:

| Job | `-O0` | `-O2` | Gain |
|---|---|---|---|
| Search 50 frames of a 4K video for black | 1537 (1495–1550) | 1184 (1179–1190) | 23% |
| Two 10-bit PNG pictures, 1080p | 266 (260–283) | 203 (200–208) | 24% |
| Highest peak of 240 s of sound | 215 (208–218) | 151 (149–158) | 30% |

Warm-up runs, not counted: 1541, 268 and 211 ms with `-O0`; 1175, 204 and 149 ms with `-O2`. FFmpeg itself was optimized in both. The ranges do not overlap, but a desktop result does not prove a gain on the phone.

All counted runs, in order:

- Black, `-O0`: 1530.1, 1531.4, 1495.1, 1540.5, 1550.3, 1537.4, 1543.6
- Black, `-O2`: 1190.4, 1187.4, 1184.3, 1181.3, 1179.3, 1185.6, 1181.3
- PNG, `-O0`: 266.4, 266.1, 266.4, 283.0, 260.4, 264.5, 261.9
- PNG, `-O2`: 207.5, 208.0, 206.4, 203.1, 201.4, 199.8, 202.9
- Peak, `-O0`: 218.3, 214.6, 217.0, 216.6, 208.7, 208.1, 213.5
- Peak, `-O2`: 157.9, 151.0, 153.5, 150.9, 152.1, 149.2, 149.6

### 5. Kotlin holds a number for each open file, and work in progress shares ownership of it

- **Files:** `engine/src/main/cpp/jni.cpp`, `engine/src/main/cpp/source.h`, `engine/src/main/java/app/avidmuxport/engine/Native.kt`, `engine/src/main/java/app/avidmuxport/engine/VideoSource.kt`
- **Reason, and whether it holds:** Closing a video during a search crashed the app (bug 1). Now the memory stays until the last work with it is done.
- **Strongest alternative:** A lock that makes closing wait for the work. Gain: no table of handles. Cost: closing blocks, on the main thread too.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Bug 1 and its tests `aSearchOutlivesItsVideo` and `anotherVideoDuringASearch`.

### 6. An edit crosses JNI as flat arrays, and file information comes back as JSON

- **Files:** `engine/src/main/cpp/jni.cpp`, `engine/src/main/java/app/avidmuxport/engine/Edit.kt`, `engine/src/main/java/app/avidmuxport/engine/Native.kt`, `engine/src/main/java/app/avidmuxport/engine/Sound.kt`, `engine/src/main/java/app/avidmuxport/engine/VideoSource.kt`
- **Reason, and whether it holds:** No reason is written down. Its present benefit: one call without looking up Kotlin classes and fields from C++, so names on the Kotlin side can change freely.
- **Strongest alternative:** Pass Kotlin objects and read their fields through JNI. Gain: no fixed order of numbers. Cost: many lookups by name that only fail at run time.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** The order is written in two places only: `Edit.flat` in Kotlin and `tracksFrom` in `jni.cpp`. The engine library runs in the desktop tests of `app/`, so a mistake shows there.

### 7. Opening reads the whole file and inspects every video packet

- **Files:** `engine/src/main/cpp/source.cpp`, `engine/src/main/cpp/source.h`, `engine/src/main/cpp/bitstream.cpp`, `engine/src/main/cpp/bitstream.h`, `engine/src/main/java/app/avidmuxport/engine/FrameIndex.kt`, `engine/src/main/java/app/avidmuxport/engine/VideoSource.kt`
- **Reason, and whether it holds:** Frame numbers have to be exact, and the marks for keyframes in a file can be wrong or miss open groups of pictures. `bitstream.h` says: "read from the bitstream itself, not from container flags".
- **Strongest alternative:** Trust the table of an MP4 file and read others in the background. Gain: long files open sooner. Cost: two ways to index, wrong cut points when the flags are wrong, and MKV, TS and AVI have no such table.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** A copy that started at a keyframe that needs earlier frames was a real fault (table in `BUGS_FIXED.md`, f2d2191). Opening shows progress and can be cancelled. The time on a phone was not measured.

### 8. When a file cannot be read to its end, the engine takes that as the end of the video or sound

- **Files:** `engine/src/main/cpp/source.cpp`, `engine/src/main/cpp/source.h`, `engine/src/main/cpp/remux.cpp`, `engine/src/main/cpp/sound.cpp`, `engine/src/main/cpp/sound.h`, `engine/src/main/cpp/soundwrite.cpp`, `engine/src/main/cpp/audio.cpp`, `engine/src/main/cpp/fd_io.cpp`, `engine/src/main/cpp/fd_io.h`, `engine/src/hostTest/cpp/helpers.h`
- **Reason, and whether it holds:** For a file that is cut off or damaged, what can be read stays usable. That reason holds for damage in the file, as opening then finds the same end. It does not hold when reading fails later, for example when a USB stick is pulled out, a network file stops or another app shortens the file.
- **Strongest alternative:** Tell the two apart. `FdIo` notes when the storage reports an error or the file is shorter than when it was opened. The readers then stop with a message. A lossless export also checks that it reached the last packet it wanted.
- **Verdict:** `change`
- **Gain:** reliability. An export that lost its end is no longer reported as finished, so the user does not delete the original by mistake.
- **Risk:** low to medium. A file that is damaged inside must still open and export as it does now, and sound that really ends before the picture must still become silence.
- **Behavior affected:** exports, saving sound, normalizing and playing stop with a message if the storage fails. Opening depends on question 1.
- **Files to change:** the files above; a new test in `engine/src/hostTest/cpp/copy_test.cpp` and `engine/src/hostTest/cpp/sound_test.cpp`, with reads that fail (`FdIo::onRead` exists); `BUGS.md` and `BUGS_FIXED.md` (bug 14); `docs/phase-3-checks.md` (a row for the test).
- **What happened:** Done on 24 December 2026.
  - `2a1414d`: `FdIo` remembers a failed read, and a file that is shorter than when it was opened. All readers stop then (`Format::read`). A
    copy checks that it reached its last packet. Files that are cut off or damaged still open as before, as the user chose in question 1.
    New tests: a part of `copy_test` for every clip, `sound_test failing_storage`, `ExportingTest.aVideoThatCanNoLongerBeReadIsNotExported`.
    With the old engine, the new part of `copy_test` failed for all 55 clips: 54 exports said "success". `soundwrite.cpp` and `audio.cpp`
    did not need a change, as an error now passes through them.
  - `0e39364`, bug 15: the export sheet did not catch errors of the engine, so the app crashed if a file could not be read when the sheet
    opened. This was in the app before. The user agreed to change `ExportSheet.kt` too.
  - Tests after the changes: `index_test` 55, `copy_test` 55, `sound_test` 14, `:app:testDebugUnitTest` 55. All passed, none skipped.
- **Evidence:** Failure shown by a trial at `e5ecc87` (desktop, libavcodec 63.24.100; temporary test, not committed). Reads of the source failed from half of the file on; for MP4 and MOV between 50% and 90%, as their index is at the end. Every clip has 150 frames and 6 s.

| Clip | Lossless export | Frame-exact export | Copied sound | Converted sound |
|---|---|---|---|---|
| `h264_bf.mp4` | "success", 94 frames | error message | "success", 3.7 s | "success", rest silent |
| `hevc_nobf.mov` | "success", 85 frames | error message | "success", 3.4 s | "success", rest silent |
| `two_audio.mp4` | "success", 83 frames | error message | "success", 3.2 s | "success", rest silent |
| `h264_bf.mkv` | "success", 93 frames | error message | "success", 3.6 s | "success", rest silent |
| `h264_bf.ts` | "success", 90 frames | error message | "success", 3.2 s | "success", rest silent |
| `xvid.avi` | "success", 76 frames | error message | "success", 3.0 s | "success", rest silent |

With MKV, TS and AVI, a file that ends too early gave the same result as a read error. Opening such a file shows a shorter video without a message. If all reads from half on failed, MP4 and MOV did not open and gave a message.

### 9. A lossless export cuts only at clean places and keeps parameter sets inside the stream

- **Files:** `engine/src/main/cpp/remux.cpp`, `engine/src/main/cpp/remux.h`, `engine/src/main/cpp/join.cpp`, `engine/src/main/cpp/join.h`, `engine/src/main/cpp/bitstream.cpp`, `engine/src/main/cpp/source.cpp`, `engine/src/main/java/app/avidmuxport/engine/CopyPlan.kt`, `engine/src/main/java/app/avidmuxport/engine/FrameIndex.kt`, `engine/src/main/java/app/avidmuxport/engine/Edit.kt`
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

- **Files:** `engine/src/main/cpp/fd_io.cpp`, `engine/src/main/cpp/fd_io.h`, `engine/src/main/cpp/output.cpp`, `engine/src/main/cpp/output.h`
- **Reason, and whether it holds:** Android gives apps descriptors, not paths. FFmpeg opens the finished file again by name to move the index, which needs our own function here. This also gives progress, cancel and a check for free space.
- **Strongest alternative:** Fragmented MP4. Gain: no move at the end. Cost: some players show no length or cannot seek.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** The index was written after the media data until f2d2191 (`checkIndexFirst`).

### 12. One place turns cuts, shifts and added files into times

- **Files:** `engine/src/main/cpp/sound.cpp`, `engine/src/main/cpp/sound.h`, `engine/src/main/java/app/avidmuxport/engine/Edit.kt`
- **Reason, and whether it holds:** The brief requires one time mapping for preview, normalizing and all exports (`piecesOf` and `Layout`).
- **Strongest alternative:** None known.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** The preview has the samples of the export: `sound_test preview`, `SoundScreenTest.thePlayerGetsTheSamplesOfTheExport`.

### 13. The preview, the search for the peak and every conversion read the same finished sound

- **Files:** `engine/src/main/cpp/audio.cpp`, `engine/src/main/cpp/audio.h`, `engine/src/main/cpp/soundwrite.cpp`, `engine/src/main/cpp/jni.cpp`, `app/src/main/java/app/avidmuxport/PlayedSound.kt`
- **Reason, and whether it holds:** The brief prefers one implementation. What the user hears is then what is exported.
- **Strongest alternative:** Audio processors of ExoPlayer for the preview. Gain: less data through JNI. Cost: gain, mixing, shift and added files would exist twice, and sound that the phone cannot decode would stay silent.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** The tests named above, and `PlayTest.everyKindOfSoundPlays` on the phone.

### 14. Picture and sound are planned separately, and both exporters drive the same sound writers

- **Files:** `engine/src/main/cpp/soundwrite.cpp`, `engine/src/main/cpp/soundwrite.h`, `engine/src/main/cpp/remux.cpp`, `engine/src/main/cpp/reencode.cpp`, `engine/src/main/java/app/avidmuxport/engine/Edit.kt`, `engine/src/main/java/app/avidmuxport/engine/Sound.kt`
- **Reason, and whether it holds:** The brief requires it, so that each combination of copied and converted needs no exporter of its own.
- **Strongest alternative:** None known.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Two picture loops (`remux.cpp`, `reencode.cpp`) and one `SoundTracks` cover all four combinations.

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

### 17. The rule "which file type fits this sound" exists twice, and the desktop test checks the copy that the app does not use

- **Files:** `engine/src/main/cpp/soundwrite.cpp`, `engine/src/main/cpp/soundwrite.h`, `engine/src/main/cpp/jni.cpp`, `engine/src/main/java/app/avidmuxport/engine/Edit.kt`, `engine/src/main/java/app/avidmuxport/engine/Native.kt`, `engine/src/hostTest/cpp/sound_test.cpp`
- **Reason, and whether it holds:** Reason unknown. Not necessary.
- **Strongest alternative:** Keep one rule. `SoundContainer.forCopyOf` in Kotlin asks the engine's `soundFileFor`, and its own copy of the rule goes away.
- **Verdict:** `change`
- **Gain:** simplicity. One rule, and the desktop test checks the one that the app uses.
- **Risk:** low. The two rules give the same type for all 12 kinds of sound in the test.
- **Behavior affected:** none that the user can see.
- **Files to change:** `soundwrite.cpp`, `soundwrite.h`, `jni.cpp`, `Edit.kt`, `Native.kt`. The test in `sound_test.cpp` stays as it is.
- **What happened:** Done on 24 December 2026 in `14208e5`. `SoundContainer.forCopyOf` asks the engine. A new test,
  `SoundScreenTest.eachKindOfSoundHasItsFileType`, checks 14 kinds of sound; it passed with the old rule and with the new one. After the
  change, `:app:testDebugUnitTest` 56 and `sound_test copied_files` passed.
- **Evidence:** Shown in the code: `soundFileFor` (`soundwrite.cpp:455`) is called only by `sound_test.cpp:646`. The app calls `SoundContainer.forCopyOf` (`Edit.kt`), which holds the same list in Kotlin. A change to one would not be noticed by the test of the other.

### 18. The engine decodes pictures in software, by frame number

- **Files:** `engine/src/main/cpp/decoder.cpp`, `engine/src/main/cpp/decoder.h`, `engine/src/main/cpp/black.cpp`, `engine/src/main/cpp/black.h`, `engine/src/main/cpp/render.cpp`, `engine/src/main/cpp/render.h`, `engine/src/main/java/app/avidmuxport/engine/BlackFrames.kt`, `engine/src/main/java/app/avidmuxport/engine/VideoSource.kt`
- **Reason, and whether it holds:** Stills are the exact reference, so they must be the same on every phone. `ROADMAP.md`, Phase 4 Part D, keeps software as the default and adds the phone's decoder as a choice for exports.
- **Strongest alternative:** The phone's decoder. Gain: probably faster and less battery. Cost: results depend on the phone. It is planned with its own tests for Phase 4.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** The plan and its reasons are in `ROADMAP.md`. Nothing here blocks it: `FrameDecoder` is one class.

### 19. Re-encoding uses the phone's encoder: constant bitrate, 1.3 times the source, no B-frames

- **Files:** `engine/src/main/cpp/reencode.cpp`, `engine/src/main/cpp/reencode.h`, `engine/ffmpeg/patches/0001-mediacodecenc-input-layout.patch`
- **Reason, and whether it holds:** The brief of this phase says "No x264 or x265 yet". The comments give the reason for the rate: phone encoders tend to stay below the one they are given. The encoder must return every frame, otherwise the export fails.
- **Strongest alternative:** x264 and x265. Gain: better quality for the same size, and the same on every phone. Cost: slower. `ROADMAP.md` plans them for Phase 4.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `ReencodeTest` measures the picture error on the phone. Quality settings are a feature of Phase 4.

### 20. Re-encoding does its steps one after the other on one thread

- **Files:** `engine/src/main/cpp/reencode.cpp`, `engine/src/main/cpp/render.cpp`, `engine/src/main/cpp/decoder.cpp`
- **Reason, and whether it holds:** No reason is written down. Its benefit is simple code: no queues, and cancel stops at once.
- **Strongest alternative:** Decode, scale and encode at the same time, or let FFmpeg scale with several threads. Gain: possibly shorter exports. Cost: queues, more memory, harder cancelling.
- **Verdict:** `measure first`
- **What happened:** Nothing changed. Needs a phone. Measure first how long each step takes.
- **Evidence:** Not measured. FFmpeg's decoders already use several threads. Whether scaling or the encoder is the limit depends on the phone's encoder, which the desktop does not have.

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

- **Files:** `engine/src/main/java/app/avidmuxport/engine/Project.kt`, `app/src/main/java/app/avidmuxport/ProjectStore.kt`, `app/src/main/java/app/avidmuxport/EditorViewModel.kt`
- **Reason, and whether it holds:** The brief requires version 2, opening version 1 and finding moved files again by URI, name, size and length. A newer version is refused, because unknown settings would be lost without a word.
- **Strongest alternative:** A database or a copy of the videos inside the project. Gain: files cannot go missing. Cost: the size of the videos.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `ProjectTest` opens a version 1 file and refuses a newer one.

### 25. The shift of a track is kept in whole milliseconds

- **Files:** `engine/src/main/java/app/avidmuxport/engine/Sound.kt`, `engine/src/main/java/app/avidmuxport/engine/Project.kt`, `engine/src/main/java/app/avidmuxport/engine/Edit.kt`, `app/src/main/java/app/avidmuxport/SoundSheet.kt`
- **Reason, and whether it holds:** The brief says "Time shift in milliseconds".
- **Strongest alternative:** Samples or nanoseconds. Gain: finer steps. Cost: numbers that nobody can type or hear; 1 ms is far below the 50 ms allowed for copies.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Inside the engine, times are in nanoseconds, so nothing is added up in milliseconds.

### 26. The app offers only the sound formats that Android's own reader finds in each file type

- **Files:** `engine/src/main/java/app/avidmuxport/engine/Edit.kt`, `engine/src/main/java/app/avidmuxport/engine/Sound.kt`, `app/src/main/java/app/avidmuxport/SoundSheet.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/SoundTracksTest.kt`
- **Reason, and whether it holds:** The brief requires a test for each pair. The first phone run corrected the table (bug 8).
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

- **Files:** `engine/src/main/java/app/avidmuxport/engine/Edit.kt`, `engine/src/main/java/app/avidmuxport/engine/FrameIndex.kt`, `engine/src/main/java/app/avidmuxport/engine/Native.kt`, `engine/src/main/cpp/jni.cpp`, `engine/src/main/cpp/remux.cpp`, `engine/src/main/cpp/soundwrite.cpp`, `engine/src/androidTest/java/app/avidmuxport/engine/Sync.kt`
- **Reason, and whether it holds:** Tests of two modules use them: `Edit.exactTrim` and `losslessTrim` in `app/` and `engine/`. The hashes of packets and the reading of sound need the native library.
- **Strongest alternative:** A separate module or library for tests. Gain: a little less in the app. Cost: a third module and a second native library, or the same helper written twice.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** They are short: some helpers of a few lines, and three native functions.

### 29. One view model holds one state that never changes

- **Files:** `app/src/main/java/app/avidmuxport/EditorViewModel.kt`, `app/src/main/java/app/avidmuxport/EditorScreen.kt`, `app/src/main/java/app/avidmuxport/SoundSheet.kt`, `app/src/main/java/app/avidmuxport/ExportSheet.kt`, `app/src/main/java/app/avidmuxport/TimelineView.kt`, `app/src/main/java/app/avidmuxport/Viewport.kt`, `app/src/main/java/app/avidmuxport/Format.kt`
- **Reason, and whether it holds:** The brief requires a single activity, a view model and `StateFlow`. Timeline, sound, playing and files depend on each other: undo must reach all of them.
- **Strongest alternative:** Several view models, for example one for sound. Gain: smaller files. Cost: two owners of one undo history.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** All changes to the edit pass through one function (`edit`), which closes files that nothing needs any more.

### 30. ExoPlayer plays one item per segment; its sound is a WAV file that does not exist

- **Files:** `app/src/main/java/app/avidmuxport/EditPlayer.kt`, `app/src/main/java/app/avidmuxport/PlayedSound.kt`
- **Reason, and whether it holds:** The brief asks to hand the engine's samples to ExoPlayer through a media source of our own. A WAV file is the simplest form that ExoPlayer reads and can seek in. Lengths above 4 GB use RF64.
- **Strongest alternative:** `CompositionPlayer` of Media3. Gain: made for edits with cuts. Cost: it decodes the sound with the phone, so the preview would differ from the export, and a new dependency.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `PlaybackTest`, `PlayTest` and `SoundScreenTest.thePlayerGetsTheSamplesOfTheExport`. The judgment by ear and eye is part of the phase check.

### 31. Still pictures come from one thread, with at most two decoders and a store of decoded frames

- **Files:** `app/src/main/java/app/avidmuxport/Stills.kt`, `app/src/main/java/app/avidmuxport/EditorViewModel.kt`, `engine/src/main/cpp/decoder.cpp`, `engine/src/main/cpp/jni.cpp`
- **Reason, and whether it holds:** The comment says why there are two: each decoder keeps many frames. The size of the store, 160 MB each, has no written reason.
- **Strongest alternative:** A smaller store, or one that depends on the memory of the phone. Gain: less memory, so Android stops the app less often. Cost: stepping backwards decodes again.
- **Verdict:** `measure first`
- **What happened:** Nothing changed. Needs a phone. Measure the memory and the time of single steps.
- **Evidence:** Not measured. Both the memory in use and the time per step have to be measured on a phone.

### 32. Exports run apart from the screens, one at a time, with a foreground service

- **Files:** `app/src/main/java/app/avidmuxport/ExportManager.kt`, `app/src/main/java/app/avidmuxport/ExportService.kt`, `app/src/main/java/app/avidmuxport/App.kt`, `app/src/main/AndroidManifest.xml`
- **Reason, and whether it holds:** Android stops work in the background without such a service. `ServiceCompat` is not used, because version 1.20.0 drops the service type (comment in the code, and the table in `BUGS_FIXED.md`). No reason is written down for one export at a time.
- **Strongest alternative:** WorkManager. Gain: Android would restart the work. Cost: an export cannot continue from the middle, and it needs the same service for long work.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Bugs 4 and 5 show the cases that are now handled.

### 33. Results are written as hidden files in the shared storage, and left-over ones are deleted at the start

- **Files:** `app/src/main/java/app/avidmuxport/ExportManager.kt`, `app/src/main/java/app/avidmuxport/App.kt`
- **Reason, and whether it holds:** A half-finished file must not be seen. Android deletes hidden files only after a week, and one was left behind when Android stopped the app (62881bb).
- **Strongest alternative:** Write to the app's own folder and copy at the end. Gain: nothing to clean up. Cost: twice the space and time for large videos.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `ExportTest.startingAgainRemovesOnlyUnfinishedFiles`.

### 34. The edit is kept in a session file shortly after each change

- **Files:** `app/src/main/java/app/avidmuxport/ProjectStore.kt`, `app/src/main/java/app/avidmuxport/EditorViewModel.kt`
- **Reason, and whether it holds:** An edit must survive a crash or a stop by Android. The user is asked only if something would be lost (bug 2).
- **Strongest alternative:** The saved state that Android offers. Gain: less code. Cost: it is lost when the app crashes or is swiped away.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** `ProjectsTest`, and bug 2.

### 35. The app takes lasting permission to read chosen files and never gives it back

- **Files:** `app/src/main/java/app/avidmuxport/Videos.kt`, `app/src/main/java/app/avidmuxport/ProjectStore.kt`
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
- **Evidence:** Bugs 2, 11 and 13, and `SoundScreenTest.turningThePhoneKeepsTheSheetOpen`.

### 37. The diagnostic log never holds names, and nothing is sent

- **Files:** `app/src/main/java/app/avidmuxport/DiagnosticLog.kt`, `app/src/main/java/app/avidmuxport/AboutScreen.kt`
- **Reason, and whether it holds:** The brief rules out network access and analytics. The user reads the log and decides whether to share it.
- **Strongest alternative:** A crash service. Gain: reports come by themselves. Cost: needs the network, against the brief.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** The log holds only the kind of an unknown error, not its text, as that could hold a path.

### 38. The app is delivered as a debug build

- **Files:** `app/build.gradle.kts`, `engine/build.gradle.kts`, `gradle.properties`, `testclips/phone_tests.py`
- **Reason, and whether it holds:** `BUILD_PROMPT.md` requires it for this phase: "Deliver a debug APK as version 0.3.0". The phone tests install and check this same build.
- **Strongest alternative:** A release build that leaves out unused code. Gain: a much smaller APK. Cost: it breaks the requirement; it needs a signing key that is kept safe; an APK with another key cannot replace the installed app without deleting its data; all phone tests have to run on it.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Size, built from `e5ecc87` in the same place, one run each: debug 51,992,929 bytes; release 42,018,324; release without unused code (R8) 14,267,076, which is 73% smaller. The release builds were only built, never started. It is not known whether they work.

### 39. Versions of all libraries are fixed in one list, and no library wires the parts together

- **Files:** `gradle/libs.versions.toml`, `gradle.properties`, `build.gradle.kts`, `settings.gradle.kts`, `app/build.gradle.kts`, `engine/build.gradle.kts`, `gradle/wrapper/gradle-wrapper.properties`
- **Reason, and whether it holds:** Fixed versions make builds repeatable. The app has few long-lived parts, made in `App.kt`.
- **Strongest alternative:** Hilt or Koin for wiring. Gain: none at this size. Cost: a plugin and generated code.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** The parts that live as long as the app are created in one file.

### 40. Desktop tests use the same engine code, with x264 and x265 in place of the phone's encoder

- **Files:** `engine/src/hostTest/run.sh`, `engine/src/hostTest/jni/host_jni.cpp`, `engine/src/hostTest/jni/android/bitmap.h`, `engine/src/hostTest/jni/android/log.h`, `engine/src/hostTest/cpp/barcode.h`, `engine/src/hostTest/cpp/helpers.h`, `engine/src/hostTest/cpp/sync.h`, `engine/src/hostTest/cpp/black_test.cpp`, `engine/src/hostTest/cpp/copy_test.cpp`, `engine/src/hostTest/cpp/grab_test.cpp`, `engine/src/hostTest/cpp/index_test.cpp`, `engine/src/hostTest/cpp/join_test.cpp`, `engine/src/hostTest/cpp/pair_test.cpp`, `engine/src/hostTest/cpp/reencode_test.cpp`, `engine/src/hostTest/cpp/smart_test.cpp`, `engine/src/hostTest/cpp/sound_test.cpp`, `engine/src/main/cpp/reencode.cpp`, `app/src/test/java/app/avidmuxport/EditingTest.kt`, `app/src/test/java/app/avidmuxport/ExportingTest.kt`, `app/src/test/java/app/avidmuxport/FormatTest.kt`, `app/src/test/java/app/avidmuxport/Host.kt`, `app/src/test/java/app/avidmuxport/PlaybackTest.kt`, `app/src/test/java/app/avidmuxport/ProjectsTest.kt`, `app/src/test/java/app/avidmuxport/ScreenTest.kt`, `app/src/test/java/app/avidmuxport/SoundScreenTest.kt`, `app/src/test/resources/robolectric.properties`, `engine/src/test/java/app/avidmuxport/engine/CopyPlanTest.kt`, `engine/src/test/java/app/avidmuxport/engine/DraftTest.kt`, `engine/src/test/java/app/avidmuxport/engine/FakeFootage.kt`, `engine/src/test/java/app/avidmuxport/engine/FrameIndexTest.kt`, `engine/src/test/java/app/avidmuxport/engine/ProjectTest.kt`, `engine/src/test/java/app/avidmuxport/engine/SoundTest.kt`, `engine/src/test/java/app/avidmuxport/engine/TimelineTest.kt`
- **Reason, and whether it holds:** Most faults can be found without a phone. The brief requires both kinds of test.
- **Strongest alternative:** Test on a phone only. Gain: no `#ifndef __ANDROID__` in `reencode.cpp`. Cost: each test needs the phone, which is often not connected.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** Bugs 1 and 10 have desktop tests. What differs from the phone (FFmpeg version, encoder) is written in `docs/design-check.md`.

### 41. A script runs the phone tests and proves which tests ran on which build

- **Files:** `testclips/phone_tests.py`, `testclips/push.sh`, `app/src/androidTest/java/app/avidmuxport/ExportTest.kt`, `app/src/androidTest/java/app/avidmuxport/PlayTest.kt`, `app/src/androidTest/java/app/avidmuxport/ReceiveTest.kt`, `app/src/androidTest/java/app/avidmuxport/ReopenTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/BlackFramesTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/Clips.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/CopyTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/GrabTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/IndexTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/JoinTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/ManyCutsTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/PhoneDecoder.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/ReencodeTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/SmartCutTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/SoundTracksTest.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/Sync.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/VersionTest.kt`
- **Reason, and whether it holds:** Earlier phone results could not be tied to a commit. The script compares the lists of tests and the content of the files (c663027, b60be99).
- **Strongest alternative:** `./gradlew connectedAndroidTest`. Gain: no script. Cost: it removes the app at the end, and with it the user's data, and it does not compare clips and APKs.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** The history of commits c663027 to 36299d2 gives the gaps that it closes.

### 42. Test clips are made by a script, with the frame number in each picture and a beep each second

- **Files:** `testclips/make.py`, `engine/src/hostTest/cpp/barcode.h`, `engine/src/hostTest/cpp/sync.h`, `engine/src/androidTest/java/app/avidmuxport/engine/Clips.kt`, `engine/src/androidTest/java/app/avidmuxport/engine/Sync.kt`, `.gitignore`, `.gitattributes`
- **Reason, and whether it holds:** A test can then read from the result which frame it sees and where each beep is.
- **Strongest alternative:** Real videos. Gain: closer to use. Cost: no exact answer to compare with, large files and unclear rights.
- **Verdict:** `keep`
- **What happened:** Nothing changed.
- **Evidence:** All suites depend on it. `make.py --check` finds old clips.

## 4. Questions for the user

1. **What should the app do if a file cannot be read to its end while it is being opened?** Today it opens a shorter video without a
   message. This belongs to decision 8. Proposed: if the storage fails, do not open the file and say why. If the file itself is cut off
   or damaged, open what can be read, as today.
   - Answer (24 December 2026): as proposed.
2. **Should a later version be a small release build?** This belongs to decision 38. It would be about 14 MB instead of 52 MB. It needs a
   signing key, and the switch can delete the data of the installed app. Proposed: not in Phase 3, whose brief asks for a debug APK.
   - Answer (24 December 2026): later, not in Phase 3. The phase that does it has to plan the signing key and protect the data of the app.
   - Added by the user on 24 December 2026: this is Phase 4. From then on, each release on GitHub has both the debug and the shipping APK.
     See `ROADMAP.md`.

The list of tests in `README.md` misses no test of the project. `smart_test` and `SmartCutTest` are named as experiments.

## 5. Test commands and results

The review changed no code and ran none of the project's tests. Its trials ran on `e5ecc87` in a temporary worktree, which has been removed:

| Trial | Result |
|---|---|
| Exports with reads that fail, 6 clips, temporary test | Decision 8 |
| `./gradlew :app:assembleDebug :app:assembleRelease`, then the release build with R8 | All built; sizes in decision 38 |
| Three jobs with `-O0` and `-O2`, 7 counted runs each way | Decision 4 |

### Final results (step 8)

On commit `6e63d37`, the last one that changed code, on 24 December 2026. No file in the scope had uncommitted edits; `ROADMAP.md` had some that are not
from this check. Desktop: Windows 11, MSYS2 UCRT64, libavcodec 63.24.100. The `run.sh` suites ran side by side, each with an `OUT` of its own.

| Command | Expected | Passed | Failed | Skipped or blocked | Not applicable |
|---|---|---|---|---|---|
| `./gradlew :app:assembleDebug` | | built | 0 | 0 | |
| `python testclips/make.py --check` | 103 clips | 103 | 0 | 0 | |
| `run.sh index_test` | 55 | 55 | 0 | 0 | 0 |
| `run.sh copy_test` | 55 | 55 | 0 | 0 | 0 |
| `run.sh grab_test` | 55 | 55 | 0 | 0 | 0 |
| `run.sh reencode_test` | 55 | 55 | 0 | 0 | 0 |
| `run.sh join_test` | 55 | 47 | 0 | 0 | 8 |
| `run.sh pair_test` | 26 | 24 | 0 | 0 | 2 |
| `run.sh black_test` | 3 | 3 | 0 | 0 | 0 |
| `run.sh sound_test` | 14 | 14 | 0 | 0 | 0 |
| `run.sh library`, then `./gradlew :app:testDebugUnitTest --rerun -PrequireHostTests` | 56 | 56 | 0 | 0 | |
| `./gradlew :engine:testDebugUnitTest --rerun` | 52 | 52 | 0 | 0 | |

Earlier phone results count no longer, as the C++ and Kotlin code and a build setting changed. The phase check runs every phone test again.

## 6. Files read

The scope command gives 129 files. To read: 129. Read: 129. Not read: 0.

`Languages.kt` (a searchable list of language names and codes) and `Theme.kt` (always dark, as a bright surround makes it harder to judge a picture) hold no decision of their own.

No untracked files were left out, as there were none. No file in the scope had uncommitted edits.

| File | |
|---|---|
| `.gitattributes` | read |
| `.gitignore` | read |
| `app/build.gradle.kts` | read |
| `app/src/androidTest/java/app/avidmuxport/ExportTest.kt` | read |
| `app/src/androidTest/java/app/avidmuxport/PlayTest.kt` | read |
| `app/src/androidTest/java/app/avidmuxport/ReceiveTest.kt` | read |
| `app/src/androidTest/java/app/avidmuxport/ReopenTest.kt` | read |
| `app/src/main/AndroidManifest.xml` | read |
| `app/src/main/java/app/avidmuxport/AboutScreen.kt` | read |
| `app/src/main/java/app/avidmuxport/App.kt` | read |
| `app/src/main/java/app/avidmuxport/DiagnosticLog.kt` | read |
| `app/src/main/java/app/avidmuxport/EditPlayer.kt` | read |
| `app/src/main/java/app/avidmuxport/EditorScreen.kt` | read |
| `app/src/main/java/app/avidmuxport/EditorViewModel.kt` | read |
| `app/src/main/java/app/avidmuxport/ExportManager.kt` | read |
| `app/src/main/java/app/avidmuxport/ExportService.kt` | read |
| `app/src/main/java/app/avidmuxport/ExportSheet.kt` | read |
| `app/src/main/java/app/avidmuxport/Format.kt` | read |
| `app/src/main/java/app/avidmuxport/MainActivity.kt` | read |
| `app/src/main/java/app/avidmuxport/PlayedSound.kt` | read |
| `app/src/main/java/app/avidmuxport/ProjectStore.kt` | read |
| `app/src/main/java/app/avidmuxport/SoundSheet.kt` | read |
| `app/src/main/java/app/avidmuxport/Stills.kt` | read |
| `app/src/main/java/app/avidmuxport/Theme.kt` | read |
| `app/src/main/java/app/avidmuxport/TimelineView.kt` | read |
| `app/src/main/java/app/avidmuxport/Videos.kt` | read |
| `app/src/main/java/app/avidmuxport/Viewport.kt` | read |
| `app/src/main/res/values/strings.xml` | read |
| `app/src/main/res/values/themes.xml` | read |
| `app/src/test/java/app/avidmuxport/EditingTest.kt` | read |
| `app/src/test/java/app/avidmuxport/ExportingTest.kt` | read |
| `app/src/test/java/app/avidmuxport/FormatTest.kt` | read |
| `app/src/test/java/app/avidmuxport/Host.kt` | read |
| `app/src/test/java/app/avidmuxport/PlaybackTest.kt` | read |
| `app/src/test/java/app/avidmuxport/ProjectsTest.kt` | read |
| `app/src/test/java/app/avidmuxport/ScreenTest.kt` | read |
| `app/src/test/java/app/avidmuxport/SoundScreenTest.kt` | read |
| `app/src/test/resources/robolectric.properties` | read |
| `build.gradle.kts` | read |
| `engine/build.gradle.kts` | read |
| `engine/ffmpeg/build.sh` | read |
| `engine/ffmpeg/patches/0001-mediacodecenc-input-layout.patch` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/BlackFramesTest.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/Clips.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/CopyTest.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/GrabTest.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/IndexTest.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/JoinTest.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/ManyCutsTest.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/PhoneDecoder.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/ReencodeTest.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/SmartCutTest.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/SoundTracksTest.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/Sync.kt` | read |
| `engine/src/androidTest/java/app/avidmuxport/engine/VersionTest.kt` | read |
| `engine/src/hostTest/cpp/barcode.h` | read |
| `engine/src/hostTest/cpp/black_test.cpp` | read |
| `engine/src/hostTest/cpp/copy_test.cpp` | read |
| `engine/src/hostTest/cpp/grab_test.cpp` | read |
| `engine/src/hostTest/cpp/helpers.h` | read |
| `engine/src/hostTest/cpp/index_test.cpp` | read |
| `engine/src/hostTest/cpp/join_test.cpp` | read |
| `engine/src/hostTest/cpp/pair_test.cpp` | read |
| `engine/src/hostTest/cpp/reencode_test.cpp` | read |
| `engine/src/hostTest/cpp/smart_test.cpp` | read |
| `engine/src/hostTest/cpp/sound_test.cpp` | read |
| `engine/src/hostTest/cpp/sync.h` | read |
| `engine/src/hostTest/jni/android/bitmap.h` | read |
| `engine/src/hostTest/jni/android/log.h` | read |
| `engine/src/hostTest/jni/host_jni.cpp` | read |
| `engine/src/hostTest/run.sh` | read |
| `engine/src/main/cpp/CMakeLists.txt` | read |
| `engine/src/main/cpp/audio.cpp` | read |
| `engine/src/main/cpp/audio.h` | read |
| `engine/src/main/cpp/bitstream.cpp` | read |
| `engine/src/main/cpp/bitstream.h` | read |
| `engine/src/main/cpp/black.cpp` | read |
| `engine/src/main/cpp/black.h` | read |
| `engine/src/main/cpp/common.h` | read |
| `engine/src/main/cpp/decoder.cpp` | read |
| `engine/src/main/cpp/decoder.h` | read |
| `engine/src/main/cpp/fd_io.cpp` | read |
| `engine/src/main/cpp/fd_io.h` | read |
| `engine/src/main/cpp/flac.cpp` | read |
| `engine/src/main/cpp/flac.h` | read |
| `engine/src/main/cpp/grab.cpp` | read |
| `engine/src/main/cpp/grab.h` | read |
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
| `engine/src/main/java/app/avidmuxport/engine/BlackFrames.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/CopyPlan.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/Draft.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/Edit.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/FrameIndex.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/Languages.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/Native.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/Project.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/Sound.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/Timeline.kt` | read |
| `engine/src/main/java/app/avidmuxport/engine/VideoSource.kt` | read |
| `engine/src/test/java/app/avidmuxport/engine/CopyPlanTest.kt` | read |
| `engine/src/test/java/app/avidmuxport/engine/DraftTest.kt` | read |
| `engine/src/test/java/app/avidmuxport/engine/FakeFootage.kt` | read |
| `engine/src/test/java/app/avidmuxport/engine/FrameIndexTest.kt` | read |
| `engine/src/test/java/app/avidmuxport/engine/ProjectTest.kt` | read |
| `engine/src/test/java/app/avidmuxport/engine/SoundTest.kt` | read |
| `engine/src/test/java/app/avidmuxport/engine/TimelineTest.kt` | read |
| `gradle.properties` | read |
| `gradle/libs.versions.toml` | read |
| `gradle/wrapper/gradle-wrapper.properties` | read |
| `settings.gradle.kts` | read |
| `testclips/make.py` | read |
| `testclips/phone_tests.py` | read |
| `testclips/push.sh` | read |
