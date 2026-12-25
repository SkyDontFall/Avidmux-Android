# Code review

A review of the whole project for correctness, clean code and speed. Date: 25 December 2026. Code: branch `phase-5`, commit `c304fd3`; all line
numbers are those of that commit. Files that were not committed then (scene changes) are not part of it. The review changed no code.

## Verdict

**The code is clean and most of it is fast. It is not finished in that sense:** one fault costs much memory and time (1), one breaks a
promise about privacy (2), and one loop is two to five times slower than it has to be (3). Fix these three first. The others are small.

What is good and should stay as it is:

- Memory and files of the engine have clear owners, and all C++ errors reach Kotlin in one way.
- A file that can no longer be read stops an export, instead of giving a shorter result that looks finished.
- Long jobs can be cancelled, and half-finished files are deleted.
- The edit is data that never changes, so undo, saving and drawing are simple.
- `Stage` is one place for all effects, so the still picture and the export cannot differ. Its pictures come from a pool, and it uses all cores.
- Comments say why, not what. There are no forgotten "to do" notes. The tests compare exact frames and samples.

## How each finding is known

- **Measured:** a small program ran the engine's own code on a desktop computer (x86, `-O2`). A phone gives other times.
- **Read:** follows from the code, but nobody has seen it happen.

| # | Finding | Weight | Known |
|---|---|---|---|
| 1 | A sound track that starts late fills the memory with silence | High | Measured |
| 2 | Names of pictures get into the diagnostic log | High (privacy) | Read |
| 3 | Turning a picture is two to five times slower than necessary | Medium | Measured |
| 4 | One failed try of the phone's encoder counts until the app restarts | Medium | Read |
| 5 | The whole project is written again after each move of the position | Medium | Read |
| 6 | The session is read on the main thread when the app starts | Low | Read |
| 7 | Each segment opens and examines its file again | Low | Read |
| 8 | Slow parts of the new effects | Low | Read |
| 9 | Small faults | Low | Read |
| 10 | Repeated code and large classes | Clean code | Read |

## Fix first

### 1. A sound track that starts late fills the memory with silence

**Where:** `engine/src/main/cpp/audio.cpp:153` (`feedSilence(gap)`) and `:166`–`:178` (`read`).

When sound begins later than the reader, the whole gap goes into `buffer_` as silence at once. "Move by" allows up to 24 hours
(`Sound.kt:170`), limited by the length of the edit. `read` then removes 65,536 samples at a time from the front of the buffer, which moves all the
rest each time, so the time grows with the square of the gap.

Measured with `beep.mp3` in an edit of 31 minutes, 48 kHz stereo:

| Moved by | First 4,096 samples | All of it | Memory |
|---|---|---|---|
| 0 min | 2 ms | under 0.1 s | +1 MB |
| 5 min | 121 ms | 1.6 s | +124 MB |
| 15 min | 316 ms | 16.6 s | +384 MB |
| 30 min | 1,309 ms | 43.2 s | +781 MB |

A phone can stop the app for that. It affects playing, "Normalize" and exports that convert the sound. It also does not agree with
`BUILD_PROMPT.md`: "Memory use must not grow with the length of the video".

**Fix:** remember how many silent samples are still to come and feed them in small pieces as `read` needs them. Remove from the front of the buffer
only when most of it is used. The resampler must still get the silence, so that the samples stay the same as now.
**Test:** the measurement above with a limit for memory, and `sound_test` unchanged. Do this before Part D and the change of speed in Part E, as both build on
this reader.

### 2. Names of pictures get into the diagnostic log

**Where:** `app/src/main/java/app/avidmuxport/DiagnosticLog.kt` (`error`); the messages are made in `engine/src/main/cpp/decoder.cpp`, `images.cpp` and
`source.cpp`.

The log promises that it "never holds names, paths or addresses of files", because the engine only sees file descriptors. Since image sequences exist, that is not
true: `ImageFiles` hands the names to the engine, and messages such as `The picture “…” is damaged` contain them. `log.error` writes the message
of every `EngineException`, for example at `EditorViewModel.kt:879`. The user can then share that log.

**Fix:** give `EngineException` a second text without names for the log, or number the pictures in the message and let the app add the name on
the screen only. **Test:** open a sequence with a damaged picture, and check that its name is on the screen but not in the log.

### 3. Turning a picture is two to five times slower than necessary

**Where:** `engine/src/main/cpp/render.cpp:29` (`rotatePixels`), used by `renderRgba`, `grab.cpp:120` and `reencode.cpp:146`.

It copies each pixel with a `memcpy` of a size known only when running, and writes down whole columns, which the processor's cache handles badly.
It runs for each still picture of an upright phone video. Measured for 3840×2160:

| Bytes for each pixel | Turned by | Now | In tiles of 32×32 |
|---|---|---|---|
| 4 (still picture) | 90° | 30.2 ms | 6.5 ms |
| 4 | 180° | 10.9 ms | 4.2 ms |
| 1 (8-bit plane) | 90° | 15.6 ms | 4.0 ms |
| 2 (10-bit plane) | 90° | 27.2 ms | 5.5 ms |

The results were identical byte for byte. **Fix:** `turnPlane` in `stage.cpp` already works in tiles. Move it to `render.cpp`, and use it for both. That
also removes one of two pieces of code that do the same. In `renderRgba`, also draw directly into the target when nothing is turned; now it always
makes a second buffer.

## Fix when the files are open anyway

### 4. One failed try of the phone's encoder counts until the app restarts

**Where:** `engine/src/main/cpp/encoder.cpp:173` (`canEncode`). A failure is remembered like a success. If another app uses the encoder at that moment, the
app says that the phone does not take this size until it is started again. **Fix:** remember only successes, or try a failure again after some seconds.

### 5. The whole project is written again after each move of the position

**Where:** `EditorViewModel.kt:499` (`keepSession`), `ProjectStore.kt:82`. 300 ms after the last change, all of the project is made into JSON
and written, also when only the position moved. With added subtitles, that can be several megabytes each time. **Fix:** store the position on its own, and
the project only when it changed.

### 6. The session is read on the main thread when the app starts

**Where:** `EditorViewModel.kt:220`. `loadSession()` reads and parses the same file before the first picture of the app. With a large project, the start
stops for that time. **Fix:** read it on `Dispatchers.IO`, and show the question about the last edit when it is there.

### 7. Each segment opens and examines its file again

**Where:** `reencode.cpp:445`. Every segment gets a new `FrameDecoder`, which opens the file and calls `avformat_find_stream_info`, also when the segment before came from
the same file. With two passes it happens twice. This matters for edits with very many short segments. **Fix:** keep the decoder while the source
stays the same. Measure first: opening may be too short to matter.

### 8. Slow parts of the new effects

- `resample.cpp:98`: `tilted` calculates its table of weights again for each run of rows, plane and frame, with one allocation for each of 257 steps. The
  angle rarely changes, so keep the table as `Weights` does.
- `tone.cpp:74`: HLG needs a `std::pow` for each pixel. A table, like the ones for the two curves, would avoid it.
- Measure both on a phone, together with the limit of 125 ms for a 1080p frame in part G3.

### 9. Small faults

- `EditorViewModel.kt:896`: pausing and playing again within 33 ms leaves two loops that follow the player. Keep the job and cancel it.
- `EditorViewModel.kt:617` and `:848`: a failed search for black borders or black frames is not written to the log, unlike other failures.
- `reencode.cpp:158` and the same check in `stage.cpp` (`inColors`): the scaler is made again for another size or format, but not if only the color matrix or range
  changes within a file. Such files are rare.
- `VideoSource.kt:50`: if describing the opened file fails, the engine's object is never freed.
- `ExportManager.kt:183`: if deleting a half-finished file fails, the state stays "Running", and no other export can start.
- `ExportSheet.kt:402`: for raw streams, `rawLimits` looks at every frame again each time the sheet is drawn, for example for each letter typed into the name.
  Use `remember(segments)`.
- `DiagnosticLog.kt` (`add`): each line reads and writes the whole file, often on the main thread. It has 400 lines at most, so this is small.

## 10. Clean code

- **`EditorViewModel` has 982 lines** and does opening, projects, the session, sound, subtitles, effects, playing, searching, comparing and exporting. Move
  the session, playing and the jobs with progress (measuring, searching) into classes of their own.
- **Sending to an encoder and taking its packets** is written three times: `reencode.cpp:496`, `soundwrite.cpp:395`, `animation.cpp:276`. One helper is enough.
- **Making an empty frame** is written in `reencode.cpp`, `images.cpp`, `grab.cpp` and `animation.cpp`. `FramePool` or one function can replace them.
- **`jni.cpp:222`** passes a track as 3 long and 15 int values whose order both languages must know. A mistake there gives wrong sound, not an error. The
  effects already use named text lines, which is the better way.
- **`source.cpp:342`** has `~3` where `~(Clean | Open)` is meant.

**When:** Phase 4 is still being tested on its own branch, and any change of code there starts its tests again. So change nothing on `phase-4`. Do the
large moves only after both branches are together, as they would make merging hard. Do not mix them with changes of behavior.

## Looked at, and no problem

- **Another track could get the measured volume** if the user undoes while measuring: the dialog covers the screen, so they cannot.
- **Texts from files that go to Kotlin** cannot break JNI, as they are escaped.
- **Comparing whole edits 30 times a second** while playing is cheap, as unchanged parts are the same objects.
- **`shownIn` in `subtitles.cpp`** compares each subtitle with all before it. Files have too few of them for this to matter.
- **Engine in debug builds** is optimized on purpose (`docs/design-decisions.md`, 4).

## What this review did not do

- No phone was used, and the app's tests and lint were not run, as two other sessions were testing at the time.
- Not read, or only in part: `CompareScreen.kt`, `FullScreen.kt`, `InfoSheet.kt`, `EncoderSettings.kt`, `FactSettings.kt`, `SubtitleSheet.kt`, `GoToPanel.kt`, `LookSettings.kt`,
  `Adjust.kt`, `VideoSettings.kt`, the second half of `describe.cpp`, the test scripts, FFmpeg's patches and the tests themselves.
- It is no security audit.
