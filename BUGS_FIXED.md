# Fixed bugs

The full write-ups of fixed bugs. There is no need to read this file unless something similar happens again:
[BUGS.md](BUGS.md) has one line for each bug here. Look up only the entry you need.

Desktop tests are in `app/src/test`, phone tests in `app/src/androidTest` and `engine/src/androidTest`.

## Found while testing Phase 2

### 1. A search for black frames can crash the app when its video is closed

- **Status:** fixed
- **Requirement:** Sources stay open while something needs them. Black-frame search with cancel.
- **Steps:** Search for a black frame. While it runs, another app hands over a video, which replaces this one.
- **Expected:** The search stops, and the new video opens.
- **Actual:** If the old video is closed before the search has noticed the cancel, the native code reads freed
  memory and the process dies (0xC0000409 on the desktop). It depends on timing in the app, so the test closes
  the video in the middle of a search.
- **Cause:** The native code used the video through a pointer that closing it freed. It now holds a share of the
  video until the work is done (`jni.cpp`).
- **Test:** `EditingTest.aSearchOutlivesItsVideo`, `EditingTest.anotherVideoDuringASearch`

### 2. Turning the phone answers the question about the last edit

- **Status:** fixed
- **Requirement:** Recover the session after a crash. After a normal start the user decides.
- **Steps:** Make an edit, end the app, start it from the launcher. While it shows "Your last edit was not
  saved", turn the phone.
- **Expected:** The question stays.
- **Actual:** The app opens the last edit by itself.
- **Cause:** Turning the phone makes a new screen with a saved state, which the app took for a return after
  Android had stopped it. This is now decided once per start (`EditorViewModel.begin`).
- **Test:** `ProjectsTest.turningThePhoneDoesNotAnswerForTheUser`

### 3. The wrong still picture after stopping at the current frame

- **Status:** fixed
- **Requirement:** Still frames remain the exact reference.
- **Steps:** Play. Tap the timeline exactly at the current position, or press +1 s inside a frame that lasts
  longer than that.
- **Expected:** The picture of the frame it stopped at.
- **Actual:** The picture from before playing stays on screen, while the frame number is the new one.
- **Cause:** A new picture was only asked for when the frame number changed, and it had already changed while
  playing (`EditorViewModel.show`).
- **Test:** `PlaybackTest.goingToTheCurrentFrameWhilePlayingShowsThatFrame`

### 4. The app can crash when one short export follows another

- **Status:** fixed
- **Requirement:** Background export in a foreground service.
- **Steps:** Export a very short part again and again, each time as soon as the one before is done.
- **Expected:** Every export is saved.
- **Actual:** `ForegroundServiceDidNotStartInTimeException`, and Android stops the app.
- **Cause:** The service stopped itself without regard to a start that was still on its way. It now names the
  start it has answered (`ExportService.watch`). The same change ends the service when "Cancel" is tapped too late.
- **Test:** `ExportTest.theSameVideoCanBeExportedManyTimes`, `ExportTest.cancelFromTheNotification` (phone)

### 5. The app crashes and loses the export when many have the same name

- **Status:** fixed
- **Requirement:** Background export. Nothing half-finished is left behind, and a finished one is saved.
- **Steps:** Export the same video 33 times without deleting the results.
- **Expected:** Every export is saved.
- **Actual:** Android numbers files of the same name, but gives up after 32. The last step, making the finished
  file visible, throws `IllegalStateException: Failed to build unique file`. The app crashes.
- **Cause:** Nothing handled that Android refuses the name. The time is now added to it
  (`ExportManager.withFreeName`).
- **Test:** `ExportTest.theSameVideoCanBeExportedManyTimes` (phone)

### 6. Joined H.264 videos in MP4 have the tag `avc1`, not `avc3`

- **Status:** fixed, by changing the requirement and not the app
- **Requirement:** Section 4, joins with different parameter sets: "with the correct codec tag (`avc3`/`hev1` in MP4).
  Verify that the output decodes fully on the phone".
- **Steps:** Join `pairs/h264_first.mp4` and `pairs/h264_sets.mp4` without re-encoding, to MP4. Read the video's tag.
- **Expected:** `avc3`
- **Actual:** `avc1`. HEVC has `hev1`, as required.
- **Cause:** Commit 91d5c35 chose `avc1` on purpose. The two halves of the requirement exclude each other on the test
  phone. Tried on 23 December 2026: with `avc3`, `JoinTest.h264WithDifferentParameterSets` fails, because Android's
  `MediaExtractor` finds no video track. With `avc1` it passes, and only the test below fails.
- **Decision:** The owner of the project chose `avc1` on 23 December 2026, and `BUILD_PROMPT.md` now says so.
- **Test:** `JoinTest.setsInTheStreamHaveTheRightTag`, `JoinTest.h264WithDifferentParameterSets` (phone)

## Found while building Phase 3

### 7. In landscape, some channels cannot be reached when choosing each one

- **Status:** fixed, before any release
- **Requirement:** Everything works in landscape too (`ROADMAP.md`). Remapping chooses an input for each output channel.
- **Steps:** Hold the phone in landscape. Audio, Settings, Channels, "Choose each channel…", 5.1.
- **Expected:** All six channels can be set.
- **Actual:** On a screen 360 dp high only the first three are visible, and the list does not scroll.
- **Cause:** The dialog's content was a plain column. It scrolls now, as does that of "Save as audio file".
- **Test:** `SoundScreenTest.landscape`

## Found in the phase check of Phase 3

### 8. The app offers AC3 in MKV, which Android cannot read, and leaves out Opus and FLAC in MP4, which it can

- **Status:** fixed
- **Requirement:** "Offer a codec only in containers where it passes the test": Android's reader finds the track, and the
  phone's decoder reads it if it has one. The brief's table is to be corrected by the result.
- **Steps:** Set a track to AC3 and export as MKV. Open the file with Android's `MediaExtractor`.
- **Expected:** Android finds the audio track.
- **Actual:** It finds none, with 1, 2 and 6 channels. In MP4, Opus and FLAC pass but were not offered; PCM fails and was not.
- **Cause:** The offer followed the brief's first table. Android's reader for Matroska does not know AC3, and its MP4 reader does not know PCM. `Exporter.codecsFor` now follows the test, and the audio sheet says where a format is offered.
- **Test:** `SoundTracksTest.everyOfferedKindOfSound`, `whatThisPhoneReadsOfTheOthers` (phone), `SoundScreenTest.soundIsConvertedWhileThePictureIsCopied`

### 9. The app does not say that Android cannot open AC3 and E-AC3 files

- **Status:** fixed
- **Requirement:** Files with only the sound open in Android's reader. AC3 and E-AC3 are saved to files of their own.
- **Steps:** Save a track as an AC3 file. Open it with Android's `MediaExtractor`.
- **Expected:** It opens, or the app says beforehand that it may not.
- **Actual:** "Failed to instantiate extractor", as with any file of this kind, also those made by FFmpeg. The app says nothing.
- **Cause:** Android has no reader for these files. The user decided to keep them and have the app warn. It does so before saving (`SoundContainer.opensInAndroid`). The phone test checks these files with FFmpeg only.
- **Test:** `SoundScreenTest.filesThatAndroidCannotOpenAreAnnounced`, `SoundTracksTest.soundFiles` (phone)

### 10. A WAV file saved without conversion can be over 0.1 s too long

- **Status:** fixed
- **Requirement:** Copied sound: every track ends with the picture, within one packet. Files with only the sound have the right length.
- **Steps:** Add a WAV file, mark a part of 3.56 s that begins at 1.32 s, and save the added track as an audio file.
- **Expected:** About 3.56 s.
- **Actual:** 3.67 s.
- **Cause:** FFmpeg reads WAV files in pieces of 85 ms here, and copies consist of whole pieces. WAV files are now read in pieces of 20 ms (`SoundFile::open`).
- **Test:** `SoundTracksTest.soundFiles` (phone), `sound_test copied_files`

### 11. Turning the phone closes sheets and dialogs, and loses a file being chosen

- **Status:** fixed
- **Requirement:** Everything works properly in landscape as well as portrait.
- **Steps:** a) Open the audio sheet, its settings and the language dialog, then turn the phone. b) "Add video", "At the end,
  from files". Turn the phone while the file browser is open, then choose a video.
- **Expected:** a) The sheet and the dialog stay as they are. b) The video is added.
- **Actual:** a) Everything is closed, and what was typed is gone. b) Nothing happens, without a message.
- **Cause:** Android restarted the screen on every turn, and the state of open sheets is not kept. The activity now handles turns itself (`configChanges`), and both layouts use the same controls (`movableContentOf`), so that nothing in them is lost.
- **Test:** `SoundScreenTest.turningThePhoneKeepsTheSheetOpen`; choosing a file while turning by hand on the phone

### 12. The keyboard covers the end of the language dialog

- **Status:** fixed
- **Requirement:** The language is chosen from a searchable list.
- **Steps:** Open the language dialog and type a part of a name, so that the keyboard shows.
- **Expected:** All of the dialog can be reached.
- **Actual:** The keyboard covers "Cancel" and, with long lists, the last languages.
- **Cause:** The dialog did not know of the keyboard. It now takes up only the space above it, with "Cancel" beside the search field.
- **Test:** By hand on the phone, in portrait and landscape (the desktop tests have no keyboard)

### 13. Adding an audio file closes the audio sheet

- **Status:** fixed
- **Requirement:** Added files and their notes are shown in the audio sheet, with progress while they are read.
- **Steps:** Open the audio sheet, "Add audio file", choose a file.
- **Expected:** The sheet shows the progress, then the new track.
- **Actual:** The sheet closes. The file is added, but only the number of tracks on the button tells.
- **Cause:** The sheet was only shown while nothing was being opened, and an added file counts as that. It now stays, with the progress and a "Cancel" button in it.
- **Test:** `SoundScreenTest.theAudioSheetStaysOpenWhileAFileIsAdded`

## Found in the design check of Phase 3

### 14. An export can lose its end and still report success, if its file cannot be read any more

- **Status:** fixed
- **Requirement:** An export has every frame of the edit, and "every track ends with the picture, within one packet".
- **Steps:** Open a video from a storage that can fail: a USB stick, a network file, or a file that another app can shorten. Let it fail
  during a lossless export.
- **Expected:** The export stops with a message, and nothing is left behind.
- **Actual:** The app says that the export was saved. With reads failing from two thirds of the file on, this happened with 54 of 55 test clips.
  Copied sound became shorter and converted sound silent, also in frame-exact exports. A file that failed while it was opened became a
  shorter video without a message.
- **Cause:** FFmpeg reports a failed read as the end of the file, or skips it as damage. `FdIo` now remembers that a read failed or that the
  file is shorter than when it was opened, and everything that reads packets stops then (`Format::read`). A copy also checks that it reached
  its last packet. A file that is itself cut off or damaged still opens with what can be read, as the user decided on 24 December 2026.
- **Test:** `copy_test` (every clip), `sound_test failing_storage`, `ExportingTest.aVideoThatCanNoLongerBeReadIsNotExported`

### 15. The app crashes when "Export…" is tapped after a video can no longer be read

- **Status:** fixed
- **Requirement:** An export that is not possible is refused with the reason.
- **Steps:** Open a video from a storage that can fail, and make a cut. Let the storage fail. Tap "Export…".
- **Expected:** The sheet says why the video cannot be exported.
- **Actual:** The app crashes with an `EngineException`.
- **Cause:** The sheet asks the engine what will happen to the sound, which can read the files. Nothing caught its errors. Both ways to export
  now show the message (`CopyChoice`, `ReencodeChoice`).
- **Test:** `ExportingTest.theSheetSaysThatAVideoCanNoLongerBeRead`

## Found when the phase check of Phase 3 went on

### 16. In landscape, a tall keyboard covers what belongs to the field one types into

- **Status:** fixed
- **Requirement:** Everything works in landscape too (`ROADMAP.md`). In rows L6 and L11 of `docs/archive/phase-3-checks.md`, the fields and their
  buttons stay visible above the keyboard.
- **Steps:** Hold the phone in landscape and use a keyboard with a row for tools and a row of numbers. It leaves 93 dp free below the status
  bar. a) "Go to…", "Time…". b) The settings of an audio track, "Move by" or "Volume". c) The language of a track, type `ger`.
- **Expected:** Above the keyboard are a) the field, "Go" and "Cancel", b) the field and "Set", c) the field, "Cancel" and a language.
- **Actual:** a) "Go" and "Cancel" are covered. b) The lower part of the field and of "Set" is cut off. c) No language is visible.
- **Cause:** Title, hint, handle of the sheet and the row of buttons took the little height that is left. If the keyboard leaves less than
  280 dp, they are left out now or stand beside the field (`keyboardIsTight`). Bug 12 was tried with a lower keyboard.
- **Test:** `SoundScreenTest.aTallKeyboardLeavesRoomForWhatOneTypesInto` (failed before the fix), `dialogsForTypingFitAboveATallKeyboard`
  (what is in the two dialogs). The dialogs themselves by hand, rows L6 and L11

### 17. The sample rate in the description of a track is not the one in its menu

- **Status:** fixed
- **Requirement:** The audio sheet says what will happen to each track.
- **Steps:** In the settings of an audio track, choose the sample rate 44.1 kHz. Read the description of the track.
- **Expected:** "Converted to AAC, stereo, 44.1 kHz".
- **Actual:** "44.10 kHz". A track with 11025 Hz would be shown as "11.03 kHz", which is wrong.
- **Cause:** The description rounded to four digits, the menu did not. Both use `kilohertz` now.
- **Test:** `FormatTest.sampleRatesAreShownAsTheyAre` (failed before the fix)

### 18. The last half second of an edit has no sound when playing starts there

- **Status:** fixed. Reported by the user on 24 December 2026 as "the sound of a very short video sometimes does not play"
- **Requirement:** Playing the edit uses its sound, and changes are heard without exporting (`BUILD_PROMPT.md`, "Hearing the result").
- **Steps:** a) Cut a video with sound in the app until 4 frames are left (0.160 s) and play it several times. b) Go to the last 12 frames of
  any video, or closer to its end, and play from there.
- **Expected:** The sound is heard every time.
- **Actual:** a) No sound in 19 of 20 plays. b) No sound in 20 of 20 plays, with 0.48 s or less left. With 0.56 s or more it always played.
- **Cause:** Before ExoPlayer starts, it fills the buffer of the sound output, which holds half a second. If that is all there is, it says "play the
  rest and stop" before it says "play". In Media3 1.11.2, and in its main branch on that day, `AudioTrackAudioOutput.play()` does nothing after
  `stop()`, so Android's output never started. Which of the two came first was a race, therefore "sometimes". `StopAfterPlay` in `EditPlayer.kt`
  now lets such a stop wait until the output plays.
- **Test:** `PlayTest.veryShortSoundStartsEveryTime` (P, failed before the fix): Android itself says whether its output started, 40 times.
  `PlaybackTest.aStopWaitsUntilTheSoundPlays`: the order of the calls. That it is heard: by hand, "Very short sound" in `docs/archive/phase-3-checks.md`

### 20. When a frame cannot be decoded, the picture of another frame stays

- **Status:** fixed. Found while Phase 4 was built, also in version 0.3.0
- **Requirement:** The preview says which frame cannot be decoded, and never shows another one instead (`BUILD_PROMPT.md`, B1).
- **Steps:** Open a video with damage in the middle, for example a Motion JPEG file with zeros in place of frame 50. Go to frame 50.
- **Expected:** The preview says that frame 50 cannot be decoded.
- **Actual:** A message said so, but the picture of the frame before stayed, next to the number 50.
- **Cause:** After an error, only the message was set.
- **Test:** `EditingTest.aDamagedFrameIsNamedAndNotReplacedByAnother` (failed before the fix)

### 21. A video whose file states another shape of the pixels than the video itself cannot be copied

- **Status:** fixed. Found while Phase 4 was built, also in version 0.3.0
- **Requirement:** An export without re-encoding works for every video that the file type can hold (`BUILD_PROMPT.md`, "Copy").
- **Steps:** Open an MP4 file with a shape of the pixels in its header that is not the one in its H.264 stream. Export without re-encoding.
- **Expected:** The copy has the same shape as the original.
- **Actual:** "Starting the output file: Invalid argument".
- **Cause:** FFmpeg writes no header when the shape of the stream and that of its codec differ, and only one of the two was set.
- **Test:** `output_test` (its part "look" copies such files again)

### 22. Sound tracks that FFmpeg cannot read count as audio tracks

- **Status:** fixed. Found while Phase 4 was built
- **Requirement:** The app lists the audio tracks of a video, and what it cannot read is named, not offered (`BUILD_PROMPT.md`, B1).
- **Steps:** Open a TS file with DTS sound. Export it.
- **Expected:** The sound is copied, or the app says that it cannot be read.
- **Actual:** The file seemed to have a track with 0 channels, and the export failed.
- **Cause:** TS files do not name such sound. FFmpeg finds it out by trying its readers for DTS and TrueHD, which this build did not have.
- **Test:** `sound_test` (`empty_track`), `CopyTest.losslessTrimKeepsPacketsAndFrames` with `mpeg2_dts.ts` (P, failed before the fix)

### 23. The last frame of a VP9 video in MP4 can get a wrong length

- **Status:** fixed. Found while Phase 4 was built, also in version 0.3.0
- **Requirement:** Every frame has the time and the length that the file states (`BUILD_PROMPT.md`, B1).
- **Steps:** Open an MP4 file with VP9 video whose last frame is shown longer or shorter than the others.
- **Expected:** The last frame is as long as the file says.
- **Actual:** It was as long as a usual frame, so the video could end too early or too late.
- **Cause:** FFmpeg reads the packets of VP8, VP9, MPEG-1 and VC-1 with a parser that throws away the lengths, and guesses them again.
  The length of the last frame now comes from the length of the track.
- **Test:** `encoder_test` (`vpx_frames` failed before the fix)

### 24. A re-encoded video can be cut without re-encoding only at its start

- **Status:** fixed. Found while Phase 4 was built, also in version 0.3.0
- **Requirement:** The file has a keyframe at least as often as chosen (`BUILD_PROMPT.md`, C1), every 2 seconds if nothing is chosen.
- **Steps:** Export a video of 10 seconds frame-exact on a phone. Open the result and look for places for a cut without re-encoding.
- **Expected:** There is one every 2 seconds.
- **Actual:** On the test phone, only the start was one. Players could also only jump there, and had to decode everything after it.
- **Cause:** FFmpeg encodes a trial picture when it opens the phone's encoder, and flushes the encoder after it. After a flush, the test phone's
  encoders make no more keyframes where a decoder can start. The encoder is now stopped and started again instead (`0003-mediacodecenc-keep-keyframes.patch`).
- **Test:** `EncoderTest.everyEncoderInEveryFileType` (P, failed before the fix)

### 25. A re-encoded picture of another size can get slightly different colors

- **Status:** fixed. Found while Phase 4 was built, never released
- **Requirement:** The picture looks the same after an export (`BUILD_PROMPT.md`, "Color tags always come from the file").
- **Steps:** Take a video that does not say which colors its numbers mean, as many programs write them. Export it frame-exact with a
  smaller picture, from 1080p to 480p, or as TS where the app has to turn the picture itself.
- **Expected:** The same colors.
- **Actual:** Greens and yellows looked a little darker or lighter.
- **Cause:** Players guess colors that a video does not name from the size of its picture, and guess others for the new size. The file now
  names what the original was taken for if the size changes. Android guesses each of the three facts by itself, and MP4 files get none unless all
  are known, so all three are written.
- **Test:** `encoder_test` (`unnamed_colors`), `CompareTest.bothShowTheSameFrameAtTheSamePlace`, `EncoderTest.colorsThatNoOneNamesStayTheSame` (P).
  All failed before the fix

### 26. Some videos play without a picture and the app does not say why

- **Status:** fixed. In all versions before 0.4.0
- **Requirement:** If the phone cannot play a video, the app says so, and editing still works with still pictures.
- **Steps:** Open a ProRes, DNxHR or MJPEG video in MOV or MKV, MPEG-2 in MOV or AVI, or MPEG-1 in MPG. Press "Play".
- **Expected:** "This phone cannot play …".
- **Actual:** Only the sound plays. The picture stands still, without a message.
- **Cause:** The app asked whether the player had a picture track that it could not decode. ExoPlayer does not list a track at all if it does not
  know the format. The app now asks whether a picture is being played as soon as the player is ready.
- **Test:** `EditingTest.aPictureThatThePlayerDoesNotKnowIsSaid`, which failed before the fix. 15 of the 124 test clips were affected

### 27. A project with several large subtitle files is saved, but cannot be opened again

- **Status:** fixed. In no released version
- **Requirement:** An edit reopens exactly as it was.
- **Steps:** Add three subtitle files of 3.9 MB each to a video. Save the project. Open it again.
- **Expected:** The project opens, or the app says when saving that it cannot be saved.
- **Actual:** "Saved as …". When it is opened again: "This is not a video file that this app can read, or it is damaged."
- **Cause:** The text of added subtitle files is in the project. Reading a project stops at 10 MB, but saving did not check that. Saving now stops with a
  message and leaves an earlier file as it was, and opening says that the file is too large.
- **Test:** `ProjectsTest.aProjectThatWouldBeTooLargeToOpenIsNotSaved`, which failed before the fix

### 28. With large text on a small phone, buttons break inside words and texts are cut off

- **Status:** fixed. In no released version
- **Requirement:** Every function can be reached, and nothing is cut off (landscape list of the phase check).
- **Steps:** Set Android's text to 150 % on a phone with a screen of 339 dp. Open "From this phone's videos" and refuse the access. Open "Go to…".
- **Expected:** Whole words, and room for the list of videos.
- **Actual:** "Androi / d's / setting / s" in a tall button, and only a strip of the list. In "Go to…", the frame number, "−60s", "+60s", "Previous black frame"
  and "Name this frame…" were cut off.
- **Cause:** Rows with a fixed number of buttons, and texts held to one line. The explanation is now part of the list and moves with it, the buttons go to a second
  line, and so do the texts. With text above 120 %, the time jumps take two rows.
- **Test:** `LargeTextTest`, which failed before the fix. It opens the screens in both directions with text of 150 % and looks at every text on them

### 29. After saving an audio track, the audio sheet hides the progress and the outcome

- **Status:** fixed. Found while Phase 4 was built, also in version 0.3.0
- **Requirement:** While exporting, the app shows the progress and "Cancel", and then where the file is.
- **Steps:** Open "Audio", choose "Save as audio file…" for a track and tap "Save".
- **Expected:** The progress with "Cancel", then "Saved to Music/ReelSeam/…".
- **Actual:** The audio sheet stays open above both. The message closes itself after 6 seconds, so the user may never see where the file is.
- **Cause:** Only the dialog was closed when the export started. Now the sheet closes with it, like the export sheet.
- **Test:** `SoundScreenTest.onlyTheSoundIsSaved`, which failed before the fix, and L16 of the landscape list

### 30. The page "About and licenses" hides a video that another app hands over

- **Status:** fixed. Found while Phase 4 was built, also in version 0.3.0
- **Requirement:** Another app can hand over videos with "Open with" and "Share". With unsaved work, the app asks what to do with them.
- **Steps:** Open "About and licenses". Go to a gallery and open a video with this app.
- **Expected:** The video, or the question whether it replaces the edit.
- **Actual:** The page stays, as if nothing had happened. The video or the question is behind it.
- **Cause:** The page was drawn in place of the editor, whatever happened there. Now it closes when a video opens, or a question or message appears.
- **Test:** `LayoutTest.theInformationGivesWayToWhatOpens`, which failed before the fix

### 31. In landscape, the label of the language field loses its last word

- **Status:** fixed. Found while Phase 4 was built
- **Requirement:** No text is cut off (landscape list of the phase check).
- **Steps:** Set Android's text a little larger than normal and hold the phone in landscape. Open "Audio", "Settings", tap the language and type.
- **Expected:** The whole label "Language, by name or code".
- **Actual:** "Language, by name or". Nothing shows that a word is missing.
- **Cause:** Above the keyboard, the field shares one row with the languages that were found, and its label has only one line. `LargeTextTest` did not open this dialog, and
  did not notice a text that ends after its last allowed line. Now the label is "Language or code".
- **Test:** `LargeTextTest.typingInLandscape`, which failed before the fix, and L15 of the landscape list

### 32. In landscape, the end of a long question cannot be read

- **Status:** fixed. Found while Phase 4 was built
- **Requirement:** No text is cut off (landscape list of the phase check).
- **Steps:** Set Android's text larger than normal. Save a project, move its video to another folder, hold the phone in landscape and open the project.
- **Expected:** The whole question "Locate …", which ends with "Please choose the original file."
- **Actual:** The text stops in the middle of the reason, and cannot be scrolled. Both buttons can be used.
- **Cause:** The text of the questions had no scrolling, unlike the longer dialogs of the app. Now all three have it: "Locate …", "Open the new file?", and the one that
  asks before saving a JPEG picture and before an export whose result will differ.
- **Test:** `LargeTextTest.questionsInLandscape`, which failed before the fix, and L25 of the landscape list

### 33. Small pictures show a frame that is not there

- **Status:** fixed. The user found it on 26 December 2026
- **Requirement:** The small pictures help to find cuts by eye.
- **Steps:** Open `flash.mp4`, mark frames 125 to 128 and choose "Keep only the marked part".
- **Expected:** Four white pictures, as all four frames are white.
- **Actual:** The second half is dark.
- **Cause:** Every small picture was the nearest keyframe, however far away. Here it was one outside the edit. Now it is a keyframe of the edit only.
  With fewer than 8 frames in each small picture, or without a keyframe in the part, the frame itself is shown, and pictures begin and end with their frames.
- **Test:** `TimelineArtTest.zoomedInEveryFrameIsShown`

### 34. The position line cannot reach the end

- **Status:** fixed. The user found it on 26 December 2026
- **Requirement:** The position line shows how far the video was played.
- **Steps:** Play a very short edit to its end.
- **Expected:** The line is at the end, and the time is that of the end.
- **Actual:** Both stay at the start of the last frame, as if it had not been played.
- **Cause:** The position was only a frame number, and the line was where that frame starts. Now it can also be behind the last frame, after playing and with
  the finger. The last frame stays on screen. "Set end" marks up to the end, as before, and "Set start" marks from the start of the last frame.
- **Test:** `DraftTest.thePositionCanBeBehindTheLastFrame`, `TimelineArtTest.theFingerReachesTheEnd`, `PlaybackTest.playsAcrossCutsAndFiles`

## Found in Phase 4, repaired in Phase 5

### 35. Hidden lines of a video from the phone's encoder can hold old bytes from memory

- **Status:** fixed in Phase 5. Found on 26 December 2026, when the check of the phone's encoder skipped itself on a phone with Android 16. The user decided to release 0.4.0 with it
- **Requirement:** The phone's encoder gets exactly the pictures of the edit (Phase 4, Part D). The same export makes the same file, if the encoder can do that.
- **Steps:** Export `size_1920x1080.mp4` several times with the phone's HEVC encoder at 6000 kbit/s and compare the packets. Then do it with a shorter side of 180.
- **Expected:** The same packets each time, except for what the encoder itself does: measured alone, with the same bytes in the whole buffer, this phone's encoder made another
  file in 6 of 1442 runs. That is not this bug.
- **Actual:** At 1080 lines, 4 of 4 exports differed in one run, and 1 of 6 in another. At 180 lines, 4 of 4. With 720 and 144 lines, all 35 of the same runs were alike.
  The frames, their number and their times are right. Two exports of 180 lines differed in the visible picture by 58 to 67 dB, at most 7 of 255 steps in the frames that were
  looked at, which nobody sees. Below the picture, in lines that players cut off, one file had values up to 255 that belong to no frame. Where they come from is not known.
- **Cause:** FFmpeg's `mediacodecenc.c` rounds the size up to a multiple of 16 and tells the encoder to encode all of it, so 1080 lines become 1088 and 180 become 192.
  `copy_frame_to_buffer` fills only the lines of the picture (also with our patch `0001`). The rest keeps what was in the buffer before, and the encoder encodes it and spends bits on it.
  With the encoder alone, 8 exports of 180 lines had 8 different contents there and made 8 different files. When these lines were cleared, all 8 were the same.
  From the code, columns have the same problem if the width is not a multiple of 16, and so does the phone's H.264 encoder. Neither was measured.
- **Repair:** Patch `0001` now repeats the last row and column of each plane up to the size that the encoder was given, for NV12, P010 and YUV420P.
- **Test:** `HardwareDecodingTest.theSameExportMakesTheSameFile` makes the same export four times with the phone's H.264 and HEVC encoders, at 1080, 180
  and 200 lines (200 lines are 356 pixels wide). It failed on that phone without the repair. `thePhonesEncoderMakesTheSameFile` no longer skips itself there.

## Fixed before this list began

From the git history. Each has a test that would fail if the bug came back.

| Bug | Fixed in | Test |
|---|---|---|
| Colors shifted when re-encoding, as FFmpeg ignored the encoder's stride and slice height | 1569aa7 | `ReencodeTest.exactTrimKeepsExactlyTheChosenFrames` (picture error) |
| Exports did not start in the background, as `ServiceCompat` dropped the service type | 95aae63 | `ExportTest.exportRunsInTheForegroundServiceAndIsSaved` |
| Hidden files stayed behind when Android killed the app during an export | 95aae63 | `ExportTest.startingAgainRemovesOnlyUnfinishedFiles` |
| The MP4 index was written after the media data | c1ad4a8 | `ManyCutsTest.copiesOfManyGroups` (`checkIndexFirst`) |
| Frame-exact exports always converted the sound | c1ad4a8 | `ManyCutsTest.reencodingWithTheOriginalSound` |
| Markers set in the wrong order shrank the range to one frame | c1ad4a8 | `DraftTest.markersSetInTheWrongOrderSwap` |
| Later parts of a copy could start on a keyframe that needs earlier frames | c1ad4a8 | `ManyCutsTest.copiesOfManyGroups` (open groups) |
| Android's reader found no video in joined H.264 MP4 files (`avc3`) | 91d5c35 | `JoinTest.h264WithDifferentParameterSets` (phone's decoder) |

## 37. Mixing channels could damage memory and crash the app

- **Status:** fixed, 28 December 2026.
- **Requirement:** an export or playing never crashes.
- **Steps:** mix a mono track with a stereo one (new in Phase 6). Or choose each channel of a track, with a video that has another number of channels than the main one (older versions too).
- **Expected:** the sound is mixed.
- **Actual:** on the desktop, 5 to 12 of 100 runs of `sound_test mixes` crashed.
- **Cause:** if a mix has to be made quieter, FFmpeg's `swr_build_matrix2` divides 64 rows of 64 numbers, but it got only as much memory as there are channels. So it changed memory of something else. Now `mixingMatrix()` gives it enough.
- **Test:** `sound_test mixes`, 200 times.

## 36. With large text, the Effects panel broke words and cut off buttons

- **Status:** fixed, 28 December 2026.
- **Requirement:** no text or control is cut off (`docs/phase-check.md`, the landscape list, rule 2, also for portrait).
- **Steps:** set Android's font size to large (1.45). Open Effects, hide an area, choose "Done".
- **Expected:** each label is whole.
- **Actual:** "Follows something" and "Direction" showed one letter on each line. "Stabilize", "Brightness", "Saturation" and
  "Done" broke inside the word. "Turn right", "By hand, straighten" and "Remove black borders" ended in "…".
- **Cause:** rows with a fixed line: the controls took the room, and the name got the rest.
- **Test:** `LargeTextTest.effectsInPortrait` and `effectsInLandscape`.

### 38. A search for black frames can find the wrong frame in a reversed part with several black frames

- **Status:** fixed (Phase 6, milestone 10).
- **Requirement:** the search for black frames finds each black frame at its own time.
- **Steps:** make an edit with several black frames, reverse the part that holds them, and search for black frames.
- **Expected:** each black frame is found at its time in the edit.
- **Actual:** a wrong frame was found.
- **Cause:** in a part that runs backwards, the search went through the source in the order of the edit reversed: it took the first match of the source, which is the last one in the edit.
- **Test:** `EditingTest#blackFramesInAReversedPart`.

### 39. On a phone, a GIF layer shows almost nothing

- **Status:** fixed (Phase 6, milestone 10).
- **Requirement:** a GIF layer shows the pictures of its file at their times.
- **Steps:** on a phone, add a GIF as a layer.
- **Expected:** each picture of the GIF, as on the desktop.
- **Actual:** only a few lines of it, and its length is wrong (29.3 s for a GIF of 4 s).
- **Cause:** the phone's FFmpeg was built without the GIF parser, so the reader handed out blocks of 1,024 bytes instead of pictures. The desktop's FFmpeg has all parsers, so no desktop test could see it.
- **Test:** `LayersPhoneTest#animationsAreReadAndExported`.

### 40. The APKs hold the name of the user who built them

- **Status:** fixed (after Phase 6, before the release of 0.6.0). Versions 0.4.0 and 0.5.0 have it.
- **Requirement:** a release says nothing about the computer that built it.
- **Steps:** build FFmpeg on Windows, then search `libavcodec.so` for the user's folder.
- **Actual:** 58 full source paths, with the name of the user in them.
- **Cause:** CMake hands the compiler full paths, and `__FILE__` keeps them in the library.
- **Test:** `engine/ffmpeg/build.sh` stops on Windows if a library names the user's folder.

## Found in the audit after version 0.8.0

### 41. Names of pictures and projects get into the diagnostic log

- **Status:** fixed (after version 0.8.0). Not provoked on a phone.
- **Requirement:** the log never holds names, paths or addresses of files (decision 37).
- **Steps:** open a sequence of pictures, delete one of them, and go to it. Or open a collected project with a
  problem. Then read the log.
- **Expected:** the message on the screen has the name, the log does not.
- **Actual:** the name was in the log, which the user can share.
- **Cause:** the log took the text of each error as it is. Now it leaves out what is between “ and ”, and two messages
  about collected projects put the name there, too. The log has a new file, and the old one is deleted.
- **Test:** `ImageSeriesTest#aMissingPictureIsNamedAndTheOthersStay`, `ProjectsTest#theLogOfOlderVersionsIsDeleted`,
  `CollectTest`.

### 42. A voice recording ends without a word when the microphone gives no more sound

- **Status:** fixed (after version 0.8.0). Not provoked on a phone.
- **Requirement:** a recording that ends early says so.
- **Steps:** record a voice while the microphone stops giving sound, such as when another app takes it.
- **Expected:** the recording stops, keeps what it has, and a message says why.
- **Actual:** playing went on as if it was still recording, and the rest of the voice was missing.
- **Cause:** an error from reading the microphone ended the loop like a normal stop.
- **Test:** `SoundToolsScreenTest#aMicrophoneThatEndsEndsTheRecording`.

### 43. The app crashes if its screen ends while a second file is opening

- **Status:** fixed (after version 0.8.0). Not provoked on a phone.
- **Requirement:** ending the screen never stops an export in the background.
- **Steps:** open two files and end the screen while the second one is read.
- **Expected:** the files are closed.
- **Actual:** the app crashed with a `RejectedExecutionException`.
- **Cause:** the threads for small pictures and stills were shut down before the last files were closed on them. Now
  they end by themselves when they have had no work for 5 seconds.
- **Test:** `ClosingTest#endingTheScreenWhileOpening`.

### 44. A marked part from an HDR video stays HDR in an edit that is not

- **Status:** fixed (after version 0.8.0). Not provoked on a phone.
- **Requirement:** the whole edit decides about the colors of the result.
- **Steps:** open a normal video and an HDR video, mark the second one and export it with re-encoding.
- **Expected:** normal colors, as the export sheet says.
- **Actual:** the file was HDR.
- **Cause:** the export compared the colors of the edit with those of its own main video only in one direction.
- **Test:** `MarkedPartTest#anHdrPartOfANormalEditIsNormal`.

### 45. A marked part of a second video has the size and the frame rate of that video

- **Status:** fixed (after version 0.8.0). Not provoked on a phone.
- **Requirement:** size and frame rate belong to the edit.
- **Steps:** open two videos of different shape, mark the second one and export it with re-encoding. For the rate,
  play the marked part faster first.
- **Expected:** the size, turn and rate of the first video, with black bars.
- **Actual:** those of the second video.
- **Cause:** without effects, the engine was told no size, and took that of the exported part. The rate was taken from
  the exported part, too.
- **Test:** `MarkedPartTest#aPartHasTheSizeOfTheEdit`, `aFasterPartHasTheRateOfTheEdit` and
  `aPartOfTheSameSizeNeedsNoOutput`.

### 46. A normalized audio file keeps the volume of another part of it

- **Status:** fixed (after version 0.8.0). Not provoked on a phone.
- **Requirement:** a normalized track has the chosen loudness in the exported part.
- **Steps:** mark the second half of a video, normalize the added music, and choose "Keep only the marked part".
- **Expected:** the music is measured again, as its beginning plays now.
- **Actual:** the volume for its middle stayed.
- **Cause:** a measured peak was kept with the exported segments, but not with the place where the edit starts.
- **Test:** `MarkedPartTest#aNormalizedFileIsMeasuredAgainIfAnotherPartOfItPlays`, `SoundTest`.

### 47. The end of a sound that is shorter than the picture is not found

- **Status:** fixed (after version 0.8.0). Not provoked on a phone.
- **Requirement:** the waveform and the warnings about gaps agree with the sound in the file.
- **Steps:** open a video of 30 s whose sound ends after 10 s.
- **Expected:** a waveform for 10 s.
- **Actual:** a flat line, as the sound "ended" at 0 s.
- **Cause:** the engine looked for the end of the sound only near the end of the picture. Now it starts further before
  it each time, up to the start of the file.
- **Test:** `sound_test` `short_sound`.

### 48. The details of a video without keyframes crash the app

- **Status:** fixed (after version 0.8.0). Not provoked on a phone.
- **Requirement:** details are shown for each video that opens.
- **Steps:** open a cut-out stream that has no keyframe, and choose "Details".
- **Expected:** "none" for the distance between keyframes.
- **Actual:** the app crashed.
- **Cause:** a division by the number of keyframes.
- **Test:** `EditingTest#aVideoWithoutKeyframesHasDetails`.

### 49. A fade that is copied to another part is at the wrong place

- **Status:** fixed (after version 0.8.0). Not provoked on a phone.
- **Requirement:** a fade that is copied to another part looks there as it did where it was copied.
- **Steps:** copy the effects of a part that fades out and paste them to another part, or to one that runs backwards.
- **Expected:** the last frame is only the color. In a part that runs the other way, the fade is at the same end of what
  is seen.
- **Actual:** the last frame still showed some of the picture, and a fade-out became a fade-in in a part that runs
  backwards.
- **Cause:** the fade ended at the end of the last frame instead of its start, and the directions were not compared.
- **Test:** `EffectsTest` of the engine.

### 50. Scene changes that were found stay when another video is opened

- **Status:** fixed (after version 0.8.0). Not provoked on a phone.
- **Requirement:** what was found in one video is never used for another one.
- **Steps:** search for scene changes, and while the answer is open, open a video from another app. Then choose "Set
  markers".
- **Expected:** the new video has no markers.
- **Actual:** it got those of the old one, or the app crashed if it was shorter.
- **Cause:** opening a video did not forget them. It also forgot neither the open adjustment nor subtitles whose
  letters were not known yet.
- **Test:** `EditingTest#whatWasFoundBelongsToItsVideo`.

### 51. One playback error blocks playing until the video is closed

- **Status:** fixed (after version 0.8.0). Not provoked on a phone.
- **Requirement:** a problem that passes can be tried again.
- **Steps:** let the phone's decoder fail once, such as when another app uses it. Press Play again.
- **Expected:** the app tries again, and says so if it fails again.
- **Actual:** Play could not be used.
- **Cause:** the mark "this phone cannot play it" was never taken away. Edits that the app draws itself also gave
  their pictures up for good.
- **Test:** `PlaybackTest#playTriesAgainAfterAnError` and `playTriesToDrawAgain`.

### 52. One failed try of the phone's encoder counts until the app restarts

- **Status:** fixed (after version 0.8.0). Not provoked on a phone.
- **Requirement:** the app uses 10 bits and HDR if the phone can.
- **Steps:** let another app use the encoder while the export sheet opens. Then close that app.
- **Expected:** the encoder is offered again.
- **Actual:** the app said that the phone cannot do it, until it was started again.
- **Cause:** a failure was remembered for good, like a success. Now it counts for 5 seconds.
- **Test:** `encoder_test` `busy_encoder`.

### 53. A saved picture of an HDR video loses its colors if the edit has an effect

- **Status:** fixed (after version 0.8.0). Not provoked on a phone.
- **Requirement:** a saved picture says which colors it has.
- **Steps:** open an HDR video, mirror it, and save a frame as PNG.
- **Expected:** the color primaries and the light levels of the video, as without the effect.
- **Actual:** neither of them.
- **Cause:** pictures with effects got a matrix, a range and a curve, but not the rest.
- **Test:** `effects_test` with the HDR clips.

### 54. A copy of a project that could not be kept leaves a file behind

- **Status:** fixed (after version 0.8.0). Not provoked on a phone.
- **Requirement:** nothing half-finished stays behind.
- **Steps:** let the storage run full while the app keeps a version of a project.
- **Expected:** the unfinished file is deleted.
- **Actual:** a file with the ending `.new` stayed for good.
- **Cause:** only a copy that was finished was renamed, and no later one looked for the others.
- **Test:** `VersionsTest#aVersionThatCannotBeKeptLeavesNothing`.

### 55. Effect files are never deleted

- **Status:** fixed (after version 0.8.0). Not provoked on a phone.
- **Requirement:** the app keeps only files that something still needs.
- **Steps:** add an effect file (such as a LUT) to an edit, remove it, and discard the edit.
- **Expected:** the app's copy of the file is deleted when nothing needs it any more.
- **Actual:** it stays until the app is uninstalled.
- **Cause:** a project file that the user saved elsewhere holds only the name of the effect file. The app cannot look
  into all those files, so it cannot know that a copy is not needed. Deleting a needed one would damage the user's work.
- **Fix:** the user decides (1 January 2027): nothing is deleted by itself. "About and licenses" > "Stored effect files" lists
  the copies, what is known to use each, and deletes those that the user selects. What the open edit, its undo steps or a
  waiting export needs cannot be selected. An edit that opens without its files names them.
- **Test:** `StoredFilesTest`.

### 56. Opening a collected project can leave an unfinished effect file

- **Status:** fixed (after version 0.8.0). Not provoked on a phone.
- **Requirement:** nothing half-finished stays behind.
- **Steps:** open a collected project whose effect file cannot be read to its end.
- **Expected:** the app says so and deletes its unfinished copy.
- **Actual:** a file with the ending `.new` stayed in the app.
- **Cause:** only a finished copy was renamed, and nobody deleted another one.
- **Test:** `CollectTest#aCollectedProjectOpensWithoutTheOldFilesAndExportsTheSame`.

### 57. The app does not say that a project file was damaged while it was saved

- **Status:** fixed (after version 0.8.0). Not provoked on a phone.
- **Requirement:** the user knows when a saved file can no longer be used.
- **Steps:** save a project into full storage, so that what was in the file before cannot be put back either.
- **Expected:** a message that the file is damaged, and that the edit must be saved elsewhere.
- **Actual:** the same message as if nothing had happened to the file.
- **Cause:** the second failure was only noted in the log.
- **Test:** `ProjectsTest#aFullStorageKeepsTheOldProjectOrSaysThatItIsDamaged`.

### 58. Version 0.4.0 opens projects whose sound settings it does not know

- **Status:** fixed (after version 0.8.0). Not provoked on a phone.
- **Requirement:** an older version refuses a project of which it would lose something (decision 24).
- **Steps:** change bass, pitch, tempo, fades or the volume curve of an audio track, save the project without any
  effect on the picture, and open it with 0.4.0.
- **Expected:** the older version says that a newer one is needed.
- **Actual:** it opened the project and lost these settings without a word.
- **Cause:** the version number of the file depended only on the picture.
- **Test:** `ProjectTest#whatOlderVersionsWouldLoseOfTheSoundNeedsVersion4`.

### 59. A subtitle file that is read slowly gets into the next edit

- **Status:** fixed (after version 0.8.0). Not provoked on a phone.
- **Requirement:** what belongs to one edit never gets into another one.
- **Steps:** add a subtitle file from a slow folder, and open another video meanwhile.
- **Expected:** the new edit has no subtitles.
- **Actual:** it got those of the old one.
- **Cause:** nothing checked which edit was open when the file was ready.
- **Test:** `ProjectsTest#aSubtitleFileThatIsReadSlowlyDoesNotGetIntoTheNextEdit`.

### 60. Sound that lies far from its picture in an MKV file is lost

- **Status:** fixed (after version 0.8.0). Not provoked on a phone.
- **Requirement:** all sound of a file is heard and exported.
- **Steps:** open an MKV file whose sound lies 8 seconds before or after the picture of the same time. Such files are
  rare.
- **Expected:** the sound is heard.
- **Actual:** silence, without a message.
- **Cause:** the engine expected sound at most 3 s before and 5 s after its picture. Now it notes the largest distance
  while it opens MKV and TS files, up to 60 s.
- **Test:** `sound_test` `far_sound`.

### 61. Black borders come back when the picture is straightened

- **Status:** fixed (after version 0.8.0). Not provoked on a phone.
- **Requirement:** what was cut off stays cut off.
- **Steps:** cut off the black borders of a video, then straighten it.
- **Expected:** the picture is straight and has no black borders.
- **Actual:** parts of the borders were seen again. If the picture was straightened first, the borders were searched
  without the angle, and the crop was wrong.
- **Cause:** straightening fitted the crop into the whole picture. Now the crop remembers the part without borders.
  Parts that are straightened already are left as they are, and a message says what to do.
- **Test:** `EffectsTest#straighteningKeepsBlackBordersOut` (engine), `EditingTest#bordersOfAStraightenedPartAreLeft`.

### 62. Small faults that the code review found

- **Status:** fixed (after version 0.8.0). Not provoked on a phone.
- **Requirement:** see `docs/code-review.md`, 15.
- **Steps:** see there.
- **Expected:** see there.
- **Actual:** some failures could stop the app or leave something behind: deleting a file that Android's list does not
  give up, a new file that Android does not hand out, a project whose first bytes come slowly, a file that cannot be
  described, old warnings for a moment in the export sheet, a second loop that follows the player, searches that fail
  without a line in the log, and videos whose color matrix changes within the file.
- **Cause:** each one was read in the code. Nobody has seen them happen.
- **Test:** `ProjectsTest#aProjectIsKnownByMoreThanItsFirstByte` for the first bytes; the others have no test.

### 63. Copies to MKV lost the start of the sound

- **Status:** fixed (after version 0.8.0). Not provoked on a phone.
- **Requirement:** a copied cut has all the sound of its pictures.
- **Steps:** cut a part from the middle of a video, export it to MKV with "Copy", play the file.
- **Expected:** the sound starts with the picture.
- **Actual:** the first 21 ms of the sound of a usual file were missing, and 0.37 s with a file that hides more at its
  start.
- **Cause:** a video file says how much sound a player must leave out at its start. The copy took this value from the
  source, although its own sound begins with a part that must be heard.
- **Test:** `copy_test` with `editlist.mp4`. The old test also passed if a sound was missing, so it did not find this.
