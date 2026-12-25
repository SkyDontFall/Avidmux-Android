# Code review

A review of the whole project for correctness, clean code and speed. Code: commit `c2d5226`, 25 December 2026. All line numbers are those of that
commit. The review changed no code.

## Verdict

**The code is clean, and most of it is fast.** One fault costs much memory and time (1), one breaks a promise about privacy (2), and one can replace
the user's project with another one (3). Fix these three first, then 4 to 14.

What is good and should stay as it is:

- Memory and files of the engine have clear owners, and all C++ errors reach Kotlin in one way.
- A file that can no longer be read stops an export, instead of giving a shorter result that looks finished.
- Long jobs can be cancelled, and half-finished files are deleted (one exception is in 15).
- The edit is data that never changes, so undo, saving and drawing are simple.
- `Stage` is one place for all effects, so the still picture and the export get the same ones. Its pictures come from a pool, and it uses up to eight
  cores.
- Comments say why, not what. The tests check frames by the number drawn in each picture, and sound by beep times, to 5 ms in most checks and 50 ms in
  others.

## How each finding is known

- **Measured:** a small program or a test ran the project's own code on a desktop computer. Times on a phone are different.
- **Read:** follows from the code, but nobody has seen it happen.

| # | Finding | Weight | Known |
|---|---|---|---|
| 1 | A sound track that starts late fills the memory with silence | High | Measured |
| 2 | Names of pictures get into the diagnostic log | High (privacy) | Read |
| 3 | After a slow save, the next save can replace the wrong project | High | Measured |
| 4 | The app crashes if the user edits while several files are opening | Medium | Measured |
| 5 | A project that cannot be saved completely destroys the one saved before | Medium | Read |
| 6 | The end of a sound that is shorter than the picture is not found | Medium | Measured |
| 7 | A marked part from an HDR video stays HDR in an edit that is not | Medium | Measured |
| 8 | A marked part of a second video exports at that video's size, not the edit's | Medium | Measured |
| 9 | A normalized audio file keeps the volume of another part of it | Medium | Measured |
| 10 | A saved picture of an HDR video loses its colors if the edit has an effect | Medium | Measured |
| 11 | The app crashes if its screen ends while a second file is opening | Medium | Measured |
| 12 | One playback error blocks playing until the video is closed | Medium | Read |
| 13 | One failed try of the phone's encoder counts until the app restarts | Medium | Read |
| 14 | Turning a picture is about two to five times slower than necessary | Medium | Measured |
| 15 | Smaller faults | Low | Read |
| 16 | Slow parts that may matter | Low | Read |
| 17 | Repeated code and large classes | Clean code | Read |

## Fix first

### 1. A sound track that starts late fills the memory with silence

**Where:** `engine/src/main/cpp/audio.cpp:153` (`feedSilence(gap)`) and `:166`–`:178` (`read`).

When sound begins later than the reader, the whole gap goes into `buffer_` as silence at once. "Move by" allows up to 24 hours (`Sound.kt:170`). For
an added file, the length of the edit is no limit: moved by 30 minutes in an edit of 10 seconds, by the code (`audio.cpp:153`, not measured) it would
take the same 1.3 GB, although nothing of it is heard. A long hole in the sound of a file, or a wrong time in a damaged one, does the same. `read`
then removes about 65,536 samples at a time from the front of the buffer, which moves all the rest, so the time grows with the square of the gap.

Measured with `beep.mp3` in an edit of 31 minutes, 48 kHz stereo:

| Moved by | First 4,096 samples | All of it | Highest memory |
|---|---|---|---|
| 0 min | 1 ms | under 0.1 s | +0 MB |
| 5 min | 173 ms | 2.0 s | +158 MB |
| 15 min | 532 ms | 21.5 s | +641 MB |
| 30 min | 1,467 ms | 102 s | +1,283 MB |

Android can stop the app for that. It affects playing, "Normalize" and exports that convert the sound. It also breaks a rule of `BUILD_PROMPT.md`:
"Memory use must not grow with the length of the video or the number of effects."

**Fix:** keep the decoded frame and the number of silent samples that must come before it. Each call of `decodeMore` then feeds one small piece of
silence, and the frame after the last piece. `restart` must forget both. Handle a format change when the frame arrives (`audio.cpp:136`–`:146`),
before the pending silence is fed. The silence must still go through the resampler, so that the samples stay the same. In `read`, remove the used
front of the buffer only when it is at least half of the buffer.
**Test:** `sound_test` unchanged, and a new test with a limit for the memory, using a test-only accessor `AudioReader::bufferedSamples()` (held
samples, at most 2 × 65,536): a file moved by 30 minutes in a long edit, and one moved by 24 hours in a short one.

### 2. Names of pictures get into the diagnostic log

**Where:** `DiagnosticLog.kt:34` (`error`). The messages are made in `decoder.cpp:242`, `images.cpp:235` and `:251`, and `source.cpp:127`.

The log promises that it "never holds names, paths or addresses of files" (decision 37), because the engine only sees file descriptors. Image
sequences break that: `ImageFiles` gives the names to the engine, and messages such as `The picture “…” is damaged` contain them. `log.error` writes
the message of every `EngineException`, for example at `EditorViewModel.kt:187`, `:330` and `:912`, and `ExportManager.kt:184`. The user can share
that log.

**Fix:** all four messages have the name between “ and ”. In `DiagnosticLog.error`, replace everything from the first “ to the last ” by `“…”` (use
`indexOf` and `lastIndexOf`, as a name can contain a line break). The screen still shows the name. As the log of older versions can hold names, write
to a file with a new name and delete `log.txt`. Correct the comment of the class, and say at `Images::name` (`images.h`) that names in messages need
these quotes.
**Test:** open a sequence and delete one of its pictures. Its name must be on the screen, but not in the log.
`ImageSeriesTest.aMissingPictureIsNamedAndTheOthersStay` already does the first half.

### 3. After a slow save, the next save can replace the wrong project

**Where:** `EditorViewModel.kt:473`–`:479` (`saveProject`).

When the file is written, `saveProject` always sets `projectFile` and `saved`. It does not check that the same edit is still open, and opening another
file does not wait for it. In a slow folder, such as one in the cloud, the user can open another video meanwhile. A test that holds the file back
shows it: the new edit then has the file of the old project. "Save project" replaces the old project with the new edit, without a question.

**Fix:** remember `state.origin` before writing, and set the two values only if it is still the same object (`===`). Write one project after the other
(a `Mutex`), as two saves can now write into one file at once. **Test:** the one described above; also, the next save must not write into the old file.

### 4. The app crashes if the user edits while several files are opening

**Where:** `EditorViewModel.kt:364` (`closeUnused`), called by `edit` (`:572`) and `keepInClipboard` (`:783`).

Files are opened one after the other, and the edit gets them only after the last one. Until then nothing needs the ones that are ready, so any edit in
between closes them. The closed files are then put into the edit, and `getValue` (`:206` or `:462`) throws. Two tests show this crash, one with videos
and one with audio files; without the edit in between there is none. The audio sheet, the panel for effects and the full screen can be used while
files open. Example: add two audio files, and while the second is read, go to frame 20 and name it (test `EditWhileOpeningTest.addedSounds`). Making
another track the default is the same kind of edit, but it is not measured.

**Fix:** `closeUnused` does nothing while `opening` is not null. `whileOpening` sets it to null and then calls `closeUnused` itself (`:313`). Do not
lock the controls, as the audio sheet stays open on purpose.
**Test:** the two described above.

### 5. A project that cannot be saved completely destroys the one saved before

**Where:** `ProjectStore.kt:56`. The mode `wt` empties the user's file before the new text is written. If the storage is full or a network folder goes
away, the earlier project is lost, too. The session file still holds the edit, but only until another one is opened.
**Fix:** other apps' folders offer no safe exchange of files, so this can only make the loss much less likely. Read the old content first, before
`openOutputStream` empties the file (at most `MAX_PROJECT` bytes; if that is not possible, save as now), and write it back if writing fails. Do this
only if the stream was opened, as nothing is lost before. If writing back fails, too, say in the message that the file is damaged and that the project
must be saved elsewhere. **Test:** a provider whose stream fails half-way, once with and once without a working second write.

### 6. The end of a sound that is shorter than the picture is not found

**Where:** `sound.cpp:246` (`Source::extent`).

To find where a track ends, this reads from about 3 s before the last frame. If the sound ended earlier, it finds nothing, and the end of the first
packet counts as the end. Measured with a picture of 30 s and a sound of 10 s, in MP4 and in MKV: the sound "ends" at 0.0 s, and the waveform is flat
although there is sound. With a sound of 30 s, both are right. `gapProblem` (`soundwrite.cpp:430`) uses the same value, so it can refuse to copy sound
into files without times for a false reason, or not mention a real gap. Playing and converted sound are correct.

**Fix:** if nothing is found, start further before the end, twice as far each time, and at last at the start of the file. Give `readFrom`
(`source.cpp:559`) a margin parameter (now 3 s, `:560`), find the frame with `upper_bound` as `sound.cpp:43` does, and retry with 3, 6, 12 s and so
on. Change the text in `TimelineArt.kt:237`, too, or the wrong waveforms stay in the cache.
**Test:** such clips in MP4 and MKV, in `sound_test`: the extent, the loudness in the middle, and a copy of a part that has sound throughout into a
file type without times, such as MP3 or AC3.

### 7. A marked part from an HDR video stays HDR in an edit that is not

**Where:** `ExportSheet.kt:96`–`:98` and `:137`, `Edit.kt:69`.

If the main video is a normal one, the app shows all of the edit in normal colors. But if only a part from an HDR video is marked, the export takes
that video as its main video, while `output` still belongs to the main video of the whole edit. `Edit.encoding` passes on only the size and whether
`conversion` is `Video`, which it is not. So the engine converts nothing. A test shows it: the export sheet says "HDR parts are converted to normal
colors", and the file is HDR. If the whole edit is exported, the file is right.

**Fix:** in `Edit.encoding`, ask for the conversion if `output != null && !output.isHdr && main.info.isHdr`. The last condition is needed, as the
engine makes 8 bits when it converts (`reencode.cpp:211`). In `colorText` (`ExportSheet.kt:516`), name the video of `output.main`: it is a `Footage`,
which has no name, so look it up in `state.videos`, as `ExportSheet.kt:420` does. **Test:** the one described above.

### 8. A marked part of a second video exports at that video's size, not the edit's

**Where:** `ExportSheet.kt:96`–`:98` and `:137`, `reencode.cpp:192`–`:202` (`canvasFor`).

The export takes the main video of the exported part (`ExportSheet.kt:96`), but `output` belongs to the main video of the whole edit
(`EditorViewModel.kt:143`). Without effects, `output` is null (`Draft.kt:78`), so the engine gets size 0 (`VideoSettings.kt:95`), and `canvasFor`
takes the size and turn from the part's own video. A test with `h264_bf.mp4` and `rot90.mp4` shows it: the whole edit is 640×360, and the marked part
of the second video is 360×640. With an effect on an unrelated segment, `output` exists and the size changes. `BUILD_PROMPT.md:64` says that the size
belongs to the edit.

**Fix:** in `ExportSheet.kt`, give the frame-exact `Edit` (`:137`), its settings (`:144`) and its text (`:149`–`:158`) an output also when `output` is
null, but only if `draft.usualSize(state.main!!.source)` is not `Effects.NONE.sizeOf(info)`: an `OutputPicture` with the edit's main video and that
size. `Stage` then turns and fits the part as in the whole edit. The test passes with this change of the `Edit`, with the same black bars. In all
other cases `output` must stay null, so that frames of the right size still go to the encoder without a copy (decision 51) and lossless copies are not
affected. Do not only pass another size to `canvasFor`: without `Stage`, `Fitter` stretches the exported part's main video to the canvas
(`reencode.cpp:138`), and its turn is still copied into the file (`:381`).
**Test:** the one described above, and a part of a second video of the same size, for which `output` stays null.

### 9. A normalized audio file keeps the volume of another part of it

**Where:** `Sound.kt:31` (`Peak`) and `:166` (`needsMeasuring`).

A measured peak counts as long as the exported segments are the same. But for an added audio file, it also matters when in the edit they begin
(`sound.cpp:269`). Example: mark the second half of a video, normalize the added music, and choose "Keep only the marked part". Now the beginning of
the music plays, with the volume for its middle. A test shows that the app does not measure again. The sound can be too quiet, or so loud that it is
distorted.

**Fix:** `Peak(db, part, startUs = 0)` also stores the start of the edit, and `needsMeasuring(part, startUs)` compares it for `SoundFrom.Added` only.
`Project.kt:80` and `:213` give the project's own start. `Exporter.measure` and `Project` make a `Peak`; `Edit.kt:299`, `ExportSheet.kt:338`,
`SoundSheet.kt:235` and `:239`, and `Project.kt:127` ask `needsMeasuring`. Project files need no new value, as they hold a peak only if it is right
for their own marked part. Tracks of the videos must not depend on the start. **Test:** in `SoundTest`, an added file must need measuring after
`keepMarked`, and a track of the videos must not.

### 10. A saved picture of an HDR video loses its colors if the edit has an effect

**Where:** `stage.cpp:260` (`Stage::get`); `grab.cpp:127`–`:133` and `:151` read what is missing.

`Stage` gives its pictures a matrix, a range and a curve, but no color primaries, light level or mastering data. `encodePng` takes these from the
picture. Measured with frame 5 of `hdr10.mkv`: as it is, the PNG says primaries 9 (BT.2020) and has a `cLLI` and a `cHRM` chunk. Only mirrored, it
says primaries 2 (unknown) and has neither. Programs must then guess the colors, and most take the smaller range of normal video. Exported videos are
not affected, as `reencode.cpp:471` sets the primaries again.

**Fix:** give `Colors` the primaries, too, by the same rule as the export (`reencode.cpp:315`–`:321`): those of the main video's first frame, BT.709
when the main video is images or RGB and the picture is not HDR (`usual && !hdr`, `reencode.cpp:318`), and BT.709 in `Colors::converted`. `Stage::get`
sets them like the curve. Add the field after `curve`, and update the brace initializer in `Colors::converted` (`stage.cpp:166`); give the field a
default, so that `jni.cpp` still compiles. Do not take them from the decoded frame: a normal video in an HDR edit gets the colors of the main video.
Copy the light level and mastering data from decoded frame n (for deinterlacing, n + 1 is decoded last), but only if both it and the output are HDR.
**Test:** the check in `grab_test.cpp:120`–`:127`, also with an effect, and with a normal video in an HDR edit. Check `cLLI`, too. The clips `hdr10`
are made without mastering data, so add some to the frame that `FrameDecoder::get` returns: `Stage` gets the same one from the decoder's store.

### 11. The app crashes if its screen ends while a second file is opening

**Where:** `EditorViewModel.kt:311`–`:314` (`whileOpening`) and `:1008` (`onCleared`); `TimelineArt.kt:146` and `:163`.

`onCleared` shuts the thread of `TimelineArt` down. The cancelled job of `whileOpening` runs its `finally` after that: `closeUnused` closes the files
that were opened already, which gives work to that thread. That throws `RejectedExecutionException`, and nothing catches it. A test that opens two
files and ends the screen during the second one shows this crash; without the second file there is none. It also happens with projects of several
files. The crash stops an export in the background. Android ends the screen with "Back" up to version 11, or if another app opened this one.

**Fix:** let the thread of `TimelineArt` end by itself when it has had no work for some seconds (a `ThreadPoolExecutor` with
`allowCoreThreadTimeOut`), instead of shutting it down. `Stills.close` (`Stills.kt:40`, which shuts the thread at `:42`) comes one step later in the
same chain, so change it in the same way. `onCleared` and `closeUnused` then both close the same file, which is harmless, as closing sets the number
of the file to 0. **Test:** the one described above.

### 12. One playback error blocks playing until the video is closed

**Where:** `EditPlayer.kt:58`, `EditorViewModel.kt:208`–`:212`.

Every error of the player, except one of the sound, marks the video as one that the phone cannot play. Nothing removes the mark, and choosing the same
video again does not help while it is open (`EditorViewModel.kt:340`). But an error can also pass: a read that failed once, or a decoder that another
app uses or that Android took away in the background.

**Fix:** when the user presses Play, take the marks away, except for image sequences, and let `playFrom` try again: it already calls `prepare`. A
lasting fault sets the mark again. The buttons in `EditorScreen.kt:446` and `FullScreen.kt:140` must then be usable for a marked video, but not if any
segment is an image sequence, for which the player has nothing to play (`playbackProblem` names only the first problem, so check all segments, in
`togglePlay`, too), and the message must appear each time that Play fails, not only once. Do not sort errors by their code: a video that is too large
for the phone and a decoder in use can give the same one. **Test:** in `PlaybackTest`, report an error, press Play, and check that the player prepares
again and that the mark comes back with a second error.

### 13. One failed try of the phone's encoder counts until the app restarts

**Where:** `encoder.cpp:173` (`canEncode`). A failure is remembered like a success, also if another app only used the encoder at that moment. Another
exception than `Error`, such as `std::bad_alloc`, leaves the entry at `false` for good. After that, the app makes 8-bit files from 10-bit and HDR
video and says that the phone cannot do better (`reencode.cpp:216`), or it refuses a size (`:573`).
**Fix:** remember successes for good, but a failure only for 5 seconds: a constant `FAILURE_SECONDS` in `encoder.h`, and `canEncode(..., int
failureSeconds = FAILURE_SECONDS)`, so that tests can pass 0. Store the time of each failure (`encoder.cpp:177`), and as one screen asks several
times, keep the rest. **Test:** on the desktop, x264 and x265 stand in for the phone's encoders, and the variable `PRESET` sets their preset
(`encoder.cpp:147`). Set `PRESET` to an unknown name: the first call returns false. Unset it, call with a window of 0: it must return true.

### 14. Turning a picture is about two to five times slower than necessary

**Where:** `render.cpp:29` (`rotatePixels`), used at `render.cpp:62`, `grab.cpp:120` and `reencode.cpp:146`.

It copies each pixel with a `memcpy` whose size is known only when running, and writes whole columns, which the processor's cache handles badly. It
runs for each still picture of an upright phone video. Measured for 3840×2160, turned by 90°:

| Bytes for each pixel | Now | In tiles of 32×32 |
|---|---|---|
| 1 (8-bit plane) | 25 ms | 5 ms |
| 2 (10-bit plane) | 35 ms | 9 ms |
| 3 (PNG, 8 bits) | 48 ms | 12 ms |
| 4 (still picture) | 43 ms | 12 ms |
| 6 (PNG, 16 bits) | 49 ms | 20 ms |

The results were identical byte for byte. **Fix:** make the size of a pixel a template parameter, choose it with a `switch` over 1, 2, 3, 4 and 6, and
go over the picture in tiles. `turnPlane` in `stage.cpp:83` works like this, but only for planes of 1 or 2 bytes, so it cannot replace `rotatePixels`
as it is. The new signature must keep the call in `output_test.cpp:23` working, or change it too, as it is. The second buffer in `renderRgba` must
stay, also when nothing is turned: libswscale can write a few bytes after the last row (see `FramePool::get`), and Android's bitmap has no room for
them.
**Test:** compare the new function with a simple loop for all five sizes of a pixel, all angles, and pictures whose sides are no multiple of 32. This
guards the result; it also passes before the change.

## Fix when the files are open anyway

### 15. Smaller faults

- `tools/release.py:117` checks that all code is committed, but not that the FFmpeg libraries, which Git ignores, were made from the committed script
  and patches. `testclips/phone_tests.py:162` has that check. Move it into a file that both scripts use.
- `EditorViewModel.kt:270` (`startWith`) keeps `scenes`. If another app sends a video while the dialog with the scene changes is open, "Set markers"
  puts them into the new video, or crashes the app if it is shorter (`Draft.kt:65`). A test shows that they are kept. Forget them in `startWith`, and
  also `adjusting` and `unreadSubtitles`.
- `EditorViewModel.kt:712` (`tryToAdd`): nothing stops this job when another video is opened, so a subtitle file that is read slowly gets into the
  next edit. As in 3, remember `state.origin` before reading, and add the file or ask for its letters only if it is still the same.
- `EditorViewModel.kt:130` (`isOpen`) does not check the main video of the edit, `edit.output?.main`. If only the clipboard keeps the exported video
  open, "Compare it with the original" uses a closed video, and the app crashes. Check it, too, and the added audio files of `edit.tracks`.
- `sound.cpp:46` and `:55` expect sound in the file at most 3 s before (`source.cpp:560`) and 5 s after (`sound.cpp:49`) its picture. In MKV and TS
  files where it lies further away, it is lost without a message. Such files are rare. Indexing leaves out all sound (`source.cpp:269`). For these
  files, let it through, note the largest distance, and use it if it is more than 3 s and 5 s. Check also whether the app itself writes such files
  from image sequences with less than one picture per second.
- `EditorViewModel.kt:616`: black borders are searched without the angle of the segment (`borders.cpp:43`), but a crop counts after it. So parts of
  the borders or empty corners stay. Leave out segments with an angle, and say so.
- `Effects.kt:180` (`straightened`) fits the crop into the whole picture, not into the crop that was there. If the user cuts off black borders and
  then straightens the picture, parts of the borders come back. Example: 1920×800 inside 1920×1080, turned by 2°, gives 1890×788, whose corners lie 27
  pixels in the border. The crop itself cannot be the limit: each change of the angle replaces it, so the picture would get smaller with every step,
  and a crop that the user drew inside the picture needs no limit. Keep the part without borders as a value of its own in `Effects`: `removeBorders`
  sets it, `turnedBy` and `swapped` turn it, too, and projects store it as an optional value. `within` and `showsCorners` use it, around its own
  middle, instead of the whole picture. Test in `EffectsTest`: this example, another angle after it, and back to 0° (1920×800 again).
- `InfoSheet.kt:83` divides by the number of keyframes. A cut-out stream can have none (`source.cpp:444`), and then the app crashes. Say "none".
- `ExportService.kt:46`: the lock that keeps the phone awake ends after 6 hours. Before Android 15 an export can take longer, and can then stand still
  while the screen is off. Call `setReferenceCounted(false)`, as one `release` must be enough, and then `acquire` again at each new percent.
- `ExportManager.kt:181`–`:183`: if deleting a half-finished file throws, the exception leaves the job, and the app crashes. Catch and log it for each
  file, so that the others are still deleted.
- `copy_test.cpp:139` compares the beep count only for ranges of 50 frames or more, because `(b - a + 1) / 25 - 1` is 0 or -1 below that, so `n < 0`
  never holds. A cut of 30 frames without sound passes. Require one beep for each range that has one in the source.
- `OutputsTest.kt:50` and `:57`: when the phone cannot decode the source clip, the phone's decoder is not compared for any output, and the test still
  passes. Count the outputs that were compared and assert a minimum.
- `ExportManager.kt:239`, `:252`, `:281` and `:298` use `!!` on `openFileDescriptor`. If a provider returns null, the `NullPointerException` goes to
  `else -> throw e` (`:193`), the app crashes, and the new file stays. Assumption: providers may return null. Throw `EngineException` instead.
- `ProjectStore.kt:42` decides whether a file is a video from its first read alone. A short first read of whitespace or a byte order mark can make a
  valid project look like a video. Read at least 16 bytes first. Assumption: short reads happen.
- `EditorViewModel.kt:244`: "Replace" deletes the last session before the new file is open. If that file is damaged, both are gone. Move
  `discardSession()` into `replaceWith`, to where `startWith` is called inside the opening work (`:270`). If the open fails, keep the session.
- `FileSize.kt:58` counts the frames of the source, not those after a new frame rate. The planned size is then wrong, and the export may need another
  try. Count the frames of the result.
- Several desktop tests (`copy_test.cpp:101`, `output_test.cpp:164`) skip a file type if the engine refuses it, and still say "ok". So a wrong refusal
  can pass unnoticed. Compare the refusals with a fixed table.
- `EditorViewModel.kt:929`: pausing and playing again within 33 ms leaves two loops that follow the player. Keep the job and cancel it.
- `EditorViewModel.kt:621`, `:852` and `:875`: a failed search for borders, black frames or scene changes is not written to the log, unlike other
  failures.
- `reencode.cpp:158` and `stage.cpp:306`: the scaler is made again for another size or format, but not if only the color matrix or range changes
  within a file. The same is true for `tone.cpp:90`. Such files are rare. Compare those values too.
- `VideoSource.kt:50` and the same place in `SoundSource`: if describing the opened file fails, the engine's object is never freed. In `open`, close
  the number that the engine returned if making the object throws.
- `ExportSheet.kt:437`: after a change of the edit, the old plan stays until the new one is ready, so the button works for a moment with old warnings.
  Set `value = null` first, as `kept` does at `:451`.

### 16. Slow parts that may matter

Measure each one on a phone before changing it.

- `EditorViewModel.kt:503` (`keepSession`), `ProjectStore.kt:82`: 300 ms after the last change, the whole project is written, also when only the
  position moved. Usually it is small, but it holds the text of added subtitles, which can have many megabytes. If only the position moved since the
  last writing, wait some seconds instead, and write when the app goes to the background. Compare with what was written, not with the state before, or
  an edit just before a move is kept late. Work must still be kept shortly after each change (decision 34).
- `EditorViewModel.kt:224`: the session is read and parsed on the main thread at the start. Read it on `Dispatchers.IO`. Until it is there,
  `keepSession` must not write, and `begin` and `open` must wait: both decide from the last edit what to do, and `begin` runs only once. Two tests in
  `ProjectsTest` (`theUserDecidesAboutTheLastSession`, `turningThePhoneDoesNotAnswerForTheUser`) read the session at once and must then wait for it.
- `Subtitles.kt:19`: the subtitles of an opened project are parsed when first needed, which can be on the main thread. Parse them while the project
  opens.
- `ExportSheet.kt:402`: for raw streams, `rawLimits` looks at every frame each time the sheet is drawn. Wrap the call at `ExportSheet.kt:107` in
  `remember(segments) { rawLimits(segments) }`.
- `reencode.cpp:445`: every segment opens and examines its file again, also when the one before came from the same file. With two passes it happens
  twice. If that matters for many short segments, keep the decoder while the source stays the same.
- `resample.cpp:97`: `tilted` calculates its table of weights again for each run of rows, plane and frame. Make it in `Stage` before the rows are
  shared among the threads, and keep it while the angle and size stay the same.
- `tone.cpp:74`: HLG needs a `std::pow` for each pixel. A table would avoid it.
- `DiagnosticLog.kt:24`: each line reads and writes the whole file, often on the main thread. It has 400 lines at most.

## 17. Clean code

- **`EditorViewModel` has 1,015 lines.** Move helpers without state of their own out of it, such as following the player, and the jobs with progress.
  There must still be one view model that owns the state and the undo steps (decision 29).
- **Sending to an encoder and taking its packets** is written three times: `reencode.cpp:496`, `soundwrite.cpp:395`, `animation.cpp:276`. One helper
  is enough.
- **Making an empty frame** is written in several files, such as `reencode.cpp`, `images.cpp`, `grab.cpp` and `animation.cpp`. One function can
  replace them.
- **`jni.cpp:223`** and `Edit.flat` and `class Flat` in Kotlin (`engine/src/main/java/app/avidmuxport/engine/Edit.kt:343`) must agree on the order of
  3 long and 15 int values for each track. The flat arrays stay (decision 6), but give the places names on both sides, and add a desktop test in which
  every value is different.
- **`source.cpp:342`** has `~3` where `~(Clean | Open)` is meant.

## Looked at, and no problem

- **Another track could get the measured volume** if the user undoes while measuring: the dialog covers the screen, so they cannot.
- **Texts from files in JSON** cannot break JNI, as they are escaped.
- **Comparing whole edits 30 times a second** while playing is cheap, as unchanged parts are the same objects.
- **`shownIn` in `subtitles.cpp`** compares each subtitle with all before it. Files have too few of them for this to matter.
- **Engine in debug builds** is optimized on purpose (decision 4).
- **Cuts and joins without re-encoding, times of sound and picture, old projects, damaged projects, and left-over files** were followed through the
  code without a finding.

## What this review did not do

- No phone was used, so nothing says how the phone's encoders and decoders behave. Speed on a phone was not measured.
- The project's tests and lint were not run; only the programs and the tests described above.
- It is no security audit.
