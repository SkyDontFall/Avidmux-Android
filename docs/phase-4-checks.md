# Checks of Phase 4

The requirements are those of the Phase 4 brief, [BUILD_PROMPT.md](../BUILD_PROMPT.md). Tests marked (P) need a real phone, the others run on the
desktop. **Status: in work, started 24 December 2026.**

**Phone results from before the fix of [bug 28](../BUGS_FIXED.md) no longer count.** The [design check](design-decisions.md) and that fix changed Kotlin code of the app after them. All phone tests
and all checks by hand are done again on the last commit.

## Measured before the work started

**The picture in version 0.3.0,** by `PictureSizeTest`: paused, default settings, no message, a system bar of 24 dp at the top and at the bottom, no cutout.

| Video | Screen of 360 x 800 dp | Screen of 800 x 360 dp |
|---|---|---|
| 16:9 | 341.5 x 192 dp | 436.5 x 245.5 dp (fills the width of its side) |
| 9:16 | 108 x 192 dp | 175.5 x 312 dp (fills the height between the bars) |

## What had to stay as it was

The brief lists what earlier phases built and what must not change. Their tests are still in the suites and run with the others.

| Rule | Test and result |
|---|---|
| Lossless export: clean cuts only, cuts that move are shown first, packets unchanged | `copy_test`, `join_test`, `ExportingTest`; (P) `CopyTest`, `ManyCutsTest` |
| Frame-exact export: exactly the chosen frames, the original sound where possible | `reencode_test`; (P) `ReencodeTest`, `ExportTest` |
| Joins without re-encoding | `pair_test`; (P) `JoinTest` |
| Audio tracks, saving only the sound | `sound_test`; (P) `SoundTracksTest` |
| Timeline, undo, projects, finding the edit again | `DraftTest`, `ProjectTest`, `ProjectsTest`; (P) `ReopenTest`, `shipping_tests.py` |
| Playing the edit | `PlaybackTest`; (P) `PlayTest` with `veryShortSoundStartsEveryTime` |
| Saving frames, search for black frames, exports in the background | `grab_test`, `black_test`; (P) `GrabTest`, `BlackFramesTest`, `ExportTest` |
| **An export whose new settings were never touched gives the same file as in 0.3.0,** except for the place | Both engines made 305 files from the clips that 0.3.0 can open, as copies and re-encoded, in MP4 and MKV. 119 are the same byte for byte. MKV files have random numbers in them, so there the contents were compared: 67 have the same packets and the same facts, 79 the same packets and other facts. The other facts: the empty names "VideoHandler" and "SoundHandler" no longer get into MKV files, VP9 in MP4 now says that its pixels are square, and the small program that made the files hands over no title or date, which the app does (`extras_test`). 2 files have no time code track any more: the app says "Not exported: time code" before the export. 0.3.0 repeated the time code of the original there, which was wrong as soon as the start was cut off. The last 38 are HEVC, made by x265, which stands in for the phone's encoder on the desktop: it now makes closed groups of pictures, so that the result can be cut at every keyframe. Without that one flag all of them are the same again, the MP4 files byte for byte. FFmpeg does not hand this flag to a phone's encoder |

## Shipping APK

| Check | Result |
|---|---|
| **One app:** the shipping and the debug APK are both `app.reelseam`, with the same name, version and certificate | Pass, with a throwaway key |
| **Size** | The shipping APK is 29.8 MB, the debug APK 67.2 MB. Before Part C added the encoders, they were 14.7 and 51.4 MB |
| **(P) `shipping_tests.py`** on a copy with an ID of its own: install, open a video, mark, delete, undo, redo, export frame-exact and lossless, save a frame and the sound, find the edit again after Android stopped the app, save and reopen a project, and the app's own list of videos (A9). The exports are checked on the desktop | Pass, all 16 checks. The first run found that R8 had removed `Progress.onProgress`, which only C++ calls, so the app crashed when it opened a video. `engine/consumer-rules.pro` keeps it now |
| **Change of the signing key** | Not needed any more: no earlier version has the ID `app.reelseam`. The proof and `KeyChangeTest` are gone |
| **`release.py sign`** with a throwaway key: one certificate for both APKs, version, ID, native libraries, alignment, and only the debug APK can be debugged | Pass, all 7 checks, from commit `6f25c36` |
| **FFmpeg, built again** with the script that writes checksums | All 6 libraries are the same byte for byte |
| Signed with the user's key: shipping over debug and back, and a project of 0.3.0 opens | Not done yet; needs the key |

## Part A

| Requirement | Test and result |
|---|---|
| **A1** "Set start" at frame 4 and "Set end" at frame 6 mark frames 4 and 5, in either order. The zoom plays no part: both take the frame at the position line | `DraftTest.theFrameAtTheEndMarkerIsNotMarked` |
| Markers set in the wrong order swap; "Set end" on the last frame marks up to the end | `DraftTest.markersSetInTheWrongOrderSwap`, `.atTheLastFrameTheEndMarkerGoesToTheEnd` |
| Both markers at one place mark nothing: cut, copy, delete and "Keep only the marked part" are off, exports offer the whole edit | `DraftTest.bothMarkersAtOnePlaceMarkNothing`, `NamedMarkerTest.markersAtOnePlaceSwitchOffWhatNeedsAMarkedPart` |
| Projects of version 1 and 2 open with the same frames marked; version 3 comes back the same; damaged ones are refused | `ProjectTest.readsAVersion1File`, `.readsAVersion2File`, `.comesBackTheSame`, `.wrongFilesAreRefused` |
| A project that would be too large to open again is not saved. The app says why, and the file from before stays as it was | `ProjectsTest.aProjectThatWouldBeTooLargeToOpenIsNotSaved` ([bug 27](../BUGS_FIXED.md)) |
| **A2** Named markers stay with their frame when parts are deleted, kept, inserted, appended or moved, and go away with a deleted frame | `DraftTest.namedMarkersStayWithTheirFrames`, `.namedMarkersMoveWithTheirSegment` (compares the source frame of each name after every possible move) |
| They are undo steps, count as unsaved changes, are saved in the project, and can be jumped to, renamed and removed in "Go to…" | `DraftTest.namedMarkersAreUndoSteps`, `NamedMarkerTest.namedMarkersAreListedRenamedRemovedAndSaved`, `.typingAName` |
| **A3** Every function of the 0.3.0 screen can be reached, in portrait and landscape; "Show all controls" brings the rows back and is remembered | `LayoutTest.everythingCanBeReachedInPortrait`, `…InLandscape` |
| **The picture is larger** than in 0.3.0, or fills the screen | `PictureSizeTest`: 16:9 is 360 x 202.5 dp (fills the width) and 446 x 251 dp; 9:16 is 163 x 290 dp and 175.5 x 312 dp (fills the height). That is with the handle of A6 and the small pictures of A7 |
| **A4** The panel covers only the controls and stays open | `LayoutTest.nothingMovesThePictureInPortrait`, `…InLandscape`, `EditingTest.movingAround` |
| **A5** Messages, the panel and the progress of an export neither move nor cover the picture. Progress and its cancel button are visible wherever the controls are scrolled to | `LayoutTest.nothingMovesThePicture…` |
| With text of 150 % on a screen of 339 x 734 dp, no word is broken and no label is cut off, in both directions | `LargeTextTest` ([bug 28](../BUGS_FIXED.md)) |
| "Saved to…" goes away after 6 seconds; with a note, and after a failure, it stays; "More" opens the last saved file | `LayoutTest.savedGoesAwayByItselfButStaysReachable`, `.whatTheUserHasToKnowStays` |
| **A6** Pinching zooms around the fingers, one finger moves the picture, and it stays so while stepping, until it is reset or another video is opened. The edit does not notice | `PictureViewTest.whatIsUnderTheFingersStaysThere`, `.pinchingEnlargesThePictureUntilItIsReset` |
| The handle snaps to sizes, and each direction of the screen remembers its own | `PictureViewTest.theHandleResizesThePictureAndRemembersIt`, `.theHandleWorksOnAWideScreen` |
| Full screen: turns to suit the video, timeline and bar work, the bar moves and remembers its place, a tap hides the controls | `PictureViewTest.fullScreen`, `.anUprightVideoTurnsTheScreenUpright` |
| (P) Zoomed, in full screen and after leaving it, a playing video is shown right. The screen turns back, also with Android's rotation lock | Looked at on the test phone |
| **A7** The waveform shows what exports have, column for column: as it is, after a cut, with a shift in both directions, with gain up to clipping, with other channels, of an added file, and from a file whose clock does not start at 0. The beeps are at their place within 0.04 s | `TimelineArtTest.theWaveformShowsWhatExportsHave`, `.addedSoundIsShownWhereItIsHeard` |
| Small pictures are keyframes near their place, of the right number on every clip, and the frames themselves when zoomed in (bug 33). They stay where they are when the view moves or something else is cut | `TimelineArtTest.smallPicturesComeFromKeyframesAndAreKept`, `.smallPicturesStayAtTheirPlace`, `.zoomedInEveryFrameIsShown`, `index_test` (55 clips) |
| Both are kept in the cache folder: opening the same video again makes nothing new. Together at most 64 MB, what was not used for the longest time goes first, names say nothing. Each can be turned off | `TimelineArtTest.whatWasNotUsedForTheLongestTimeGoesFirst`, `.smallPicturesComeFromKeyframesAndAreKept` |
| (P) Opening, stepping and playing do not get slower. A 20-minute 4K clip, while everything is made and with both turned off | `TimelineSpeedTest`: opening 390 and 411 ms, without 369 and 368 ms. One step 26 ms, without 23.5 ms. A jump 170 ms, without 178 ms. No dropped pictures. With the 2-second 4K clip no difference |
| **A8** Markers are dragged by their grip and segments after a long press. They snap to cuts, both ends, markers, named markers and the position. Snapping can be turned off. Nothing else moves | `TimelineArtTest.markersCanBeDragged`, `.segmentsCanBeDragged`, `.placesNearATarget`, `DraftTest.segmentsGoToAnyPlace` |
| (P) The same with a finger on the test phone | Pass. Android first took a drag from the edge of the screen for its "back" gesture, so the timeline is now excluded from that. The phone knows the vibration that is asked for, but its owner has switched off vibration for touches, so nobody has felt it yet |
| **A9** The app's own list: every video that Android shows, the newest first, none that is still being written. Several can be chosen, and their order counts | `MediaPickerTest.everythingAllowed`, `.addingFromTheList`, `.theListStaysWhenThePhoneTurns` |
| All, some or none. Android asks when the list is opened for the first time, then only after a button. Before Android 14 it is all or nothing, without "Allow more videos" | `MediaPickerTest.someAllowed`, `.nothingAllowed`, `.askingAgain`, `.allOrNothingBeforeAndroid14`, `.allOrNothingBeforeAndroid13` |
| Access is checked again at each return. If it is taken away, the app asks for the file and the edit stays | `MediaPickerTest.someAllowed`, `.theEditSurvivesWithoutTheAccess` |
| Only videos that the app can still read later count as lasting; one that another app lends does not | `MediaPickerTest.whatIsOnlyLentIsNotForLater` |
| With access to all videos, the app still removes only its own unfinished files | `MediaPickerTest.onlyOwnRestsAreRemoved`. It fails without the new condition |
| (P) The same on the phone, with Android's own questions | Pass, in `shipping_tests.py`: refused, all, taken away again, and only some videos. A video that another app is still writing is never listed and stays. The small pictures were looked at with a test clip |
| **A10** The name of the exported file: filled in, changed, characters replaced in the field, too long | `LayoutTest.theUserChoosesTheName`, `.namesThatAndroidTakes` |
| "About and licenses" names Avidemux, with a link | `LayoutTest.aboutNamesAvidemux` |

## Part B

| Requirement | Test and result |
|---|---|
| **B1** Each pair of container and codec in the first two tables of [formats.md](formats.md) is read completely: every frame has the right number and time, in order and at random, and its sound is where the picture says | `index_test`, 120 of 120 clips. The check of the sound is new. It found that H.264 in MPG was 0.08 s off, and MPEG-4 in ASF 0.04 s |
| Frames are grabbed right, copies are the same packets, exports are exact to the frame | `grab_test` 120, `copy_test` 120, `reencode_test` 120 of 120. `join_test` 112, and 8 not applicable |
| VC-1, Windows Media 9 (WMV 3), WMA Pro and VP6, which no program here can write | `sample_test`, 7 of 7 public files: each frame is the same picture as plain FFmpeg decodes, in the same order. The first run found B-frames in the wrong order |
| Sound whose packets have no stated length (Opus, FLAC, Speex in FLV) is cut without a gap | `join_test`. Before the fix, 24 cuts lost 0.38 s |
| If only some frames cannot be decoded, the preview says which, and the rest can be edited. No other frame is shown instead | `EditingTest.aDamagedFrameIsNamedAndNotReplacedByAnother` ([bug 20](../BUGS_FIXED.md)) |
| Without a decoder, the file is refused when it is opened, with the codec's name | (P) `IndexTest.withoutADecoderTheFileIsRefusedByName`, with an FFV1 file: pass |
| (P) The same clips on the test phone | The engine's tests, 57 of 57, and those of the app, 21 of 21, passed after milestone 10. The complete run with its own check follows at the end of the phase |
| Raw H.264, HEVC and MPEG streams are refused, as they do not say when each frame is shown | Tried by hand; FFmpeg would guess 25 frames a second |
| (P) FFmpeg, built with the new parts, and its checksums | `phone_tests.py` compares them. Not done yet |
| **B2** A folder gives its numbered series: ordered by number, so that 10 comes after 9, with missing numbers shown before one is added. 25 pictures a second are filled in, and 23.976, 29.97 and 59.94 are exact | `ImageSeriesTest`, 7 tests with a folder like Android's, `FrameRateTest` |
| PNG, JPEG, WebP, BMP and TIFF, also with 16 bits, transparent or lossless: the right picture at each place and in the export, in colors that look the same | `images_test`, 11 of 11 series |
| The first picture sets the size, others are fitted without cropping. All 8 directions of Exif | `images_test` with `mixed_png` and `mixed_jpg` |
| A picture that is missing, damaged or has changed is named, in the preview and by the export. The others still work | `images_test`, `ImageSeriesTest.aMissingPictureIsNamedAndTheOthersStay` |
| Only one picture is open at a time, and only the first one is read when a series is opened | By design: `Images::Reader` closes one before it opens the next |
| Projects and the list of recent files find a series again, or ask for its folder | `ImageSeriesTest.aProjectFindsItsPicturesAgain` |
| (P) The same with the phone's encoders | `ImagesTest`: pass |
| (P) With Android's own folder chooser, in the shipping build | `shipping_tests.py`: pass, with a series that has missing numbers, and its export |
| **B3** MOV, TS, MPG, FLV, raw H.264 and raw HEVC: a copy has the same packets, frames, times, colors and bit depth as the original, and exports are exact to the frame. Sound stays with the picture | `output_test`, 120 of 120 clips; the worst change of the sound is below 0.05 s. `join_test` with 24 parts and `pair_test` with two different videos now go through these file types too |
| What Android's own reader finds in each file type, and what the phone's decoder makes of it | (P) `OutputsTest.picturesThatAndroidFinds`, `.soundThatAndroidFinds`: 56 pairs of picture and file type and 53 of sound, all like the tables in [formats.md](formats.md). Outputs that Android does not find are offered with a warning until the user decides |
| The sheet says what Android will not find, what a file type cannot hold, and what raw streams lack | `ExportingTest.theSheetSaysWhatAndroidDoesNotFind`, `.rawStreamsSayWhatTheyLack` |
| Every kind of sound offered for a file type is complete there | (P) `SoundTracksTest.everyOfferedKindOfSound`, now with all file types |
| (P) What the phone's encoder makes, in each file type | `OutputsTest.encodedForEveryFileType`, also the raw streams and a turned video |
| Raw streams go to `Download/AvidmuxPort`, and unfinished files there are removed like the others | `ExportingTest.rawStreamsSayWhatTheyLack`; (P) `shipping_tests.py`: pass, with the same frames |
| **B4** Turning and reshaping without re-encoding in MP4, MOV and MKV: the packets stay the same, and the result can be used again | `output_test` with 4 directions for each clip, `ExportingTest.theLookIsWrittenWithoutEncoding`, `FormatTest.typedShapes`, `ProjectTest` (saved in the project) |
| (P) Android sees that the picture is turned | `OutputsTest.aNewLookWithoutEncoding`: in MP4 and MOV. Android ignores it in MKV files, so the app warns there |
| Where the file type cannot store it, a copy is refused and re-encoding turns the picture itself | `output_test` with `rot90.mp4`, `ExportingTest.aTurnedVideoIsTurnedItselfWhereTheFileCannotSaySo` |
| **B5** "About this video" shows the file type, size, codecs with profile and level, colors, HDR data, frame rate and keyframes, every track with its language and name, the chapters and all facts | `PrivateDataTest.theInformationSheetTellsWhatIsInTheFile`, `.theInformationSheetKnowsHdr`; `extras_test` asks every clip for its details |
| **B6** Chapters become named markers, stay with their frames, and named markers become chapters in MP4, MOV and MKV, also when cuts move | `PrivateDataTest.chaptersComeAndGoWithTheFrames`, `DetailsTest.chaptersBecomeNamedMarkers`, `.namedMarkersBecomeChapters`, `.chaptersFollowCutsThatMove`, `extras_test` |
| Subtitles follow the cuts: the right text at every frame, of the video's own tracks and of added files, copied and re-encoded, in MP4, MOV and MKV. Language, name and "on at first" are right | `extras_test` with SRT, ASS and MP4 text, for every clip with 150 regular frames. FFmpeg turned the first track on in MP4 even if none was meant to be; the app corrects that |
| A track is added, described, removed and brought back, each as one undo step, and is saved in the project with its text | `SubtitleTest`, 8 tests, `SubtitlesTest`, 8 tests |
| Old files without Unicode: the app asks for the letters and shows lines to compare. Other files are refused by name | `SubtitleTest.oldFilesAskWhichLettersAreRight`, `.otherFilesAreRefused`, `SubtitlesTest.olderFilesNeedAnAnswer` |
| What gets lost is said before the export: ASS styles in MP4 and MOV, all subtitles in TS, MPG and FLV, subtitles as pictures | `SubtitleTest.theTracksOfTheVideoAreKept`, `extras_test` with `picture_subtitles.mkv` |
| **B7** The place is left out by default, the rest is kept, and each fact can be left out. The switch for the place is always in sight | `PrivateDataTest.thePlaceIsLeftOutUnlessTheUserWantsIt`, `.eachFactCanBeLeftOut`, `.whatAFileTypeCannotStoreIsSaid`, `.aVideoThatTellsNothingShowsNoSwitches` |
| Nothing else leaks: with everything left out, no word of the original's facts is anywhere in the bytes of the new file, also not from tracks, data tracks or attached files | `extras_test` with `described.mp4`, `.mov` and `.mkv`, in every file type, copied and re-encoded |
| Subtitles that tell the place, as drones and dashboard cameras write them, count as a place | `SubtitleTest.thePlaceInSubtitlesIsPrivateToo`, `SubtitlesTest.aPlaceInTheTextIsLeftOutWithThePlace`, `extras_test` with five ways to write it |
| (P) Android plays such files and finds the place only if the user kept it | `OutputsTest.whatFilesSayAboutThemselves`: pass, in MP4, MOV and MKV |
| **B8** GIF and animated WebP show the right frame at every moment of the part, with the chosen size, frame rate and number of repeats, also from videos with changing frame lengths | `animation_test`, 124 of 124 clips. FFmpeg reads each file again and compares the numbers in the pictures |
| The expected size is close to the real one | `animation_test`: 0.96 to 1.03 times the real size |
| The settings, the hint for parts over 10 seconds, the warning for HDR, and the file in Pictures | `MoreExportsTest`, 5 tests |
| A contact sheet has exact frames in a grid, spread over the whole part, with their times | `MoreExportsTest`, which reads the numbers in the pictures |
| (P) Android plays both and repeats them as often as chosen | `AnimationTest.androidPlaysThem`: pass. A part of 2 seconds takes about 1 second |

## Part C

| Requirement | Test and result |
|---|---|
| **C1** The file is as the settings say: encoder, quality or bitrate, speed, size and keyframes | `encoder_test`, 42 parts with x264, x265, SVT-AV1 and libvpx; `EncoderTest.theFileIsAsTheSettingsSay` in the app |
| Settings can be kept for every video, belong to the edit otherwise, and are saved in projects | `EncoderTest.settingsCanBeKeptForEveryVideo`, `.aProjectKeepsItsSettings`, `ProjectTest` |
| What does not go together is said, and can be changed at the same place | `EncoderTest.whatDoesNotGoTogetherIsSaidAndCanBeChanged` |
| **C2** (P) Each encoder in each file type that can hold its codec, also with a smaller picture: codec, size, every frame, and keyframes at least as often as chosen. The phone's own decoder shows the same frames | `EncoderTest.everyEncoderInEveryFileType` on the phone. The first run found that the phone's encoders made only one keyframe ([bug 24](../BUGS_FIXED.md)) |
| (P) 10 bits and HDR are kept, or the app says before that they are not | `EncoderTest.deepColors` on the phone, with HDR10 and with 10-bit HEVC |
| Only encoders that the phone has are offered. AV1 and VP9 of a phone count only with a chip for them | `EncoderTest.onlyEncodersThatThePhoneHasAreOffered`. The test phone has none, so they are "untested" in [formats.md](formats.md) |
| **C3** (P) The bitrate over 12 seconds is within 10 % in software and 15 % with the phone's encoders | `EncoderTest.theBitrateIsMet` on the phone: 6.2 % or less in software, 1.1 % or less with the phone's. Its H.264 encoder makes no less than 2 Mbit/s at 1080p, and the app says so before |
| **C4** Two passes; their notes are gone after success, failure and cancelling, and when the app starts again | `encoder_test`, `EncoderTest.theFileIsAsTheSettingsSay`, `.notesFromAnExportThatWasKilledAreDeleted` |
| **C5** The file is never larger than chosen, in every file type and with every encoder, with sound that is copied, converted or kept without loss | `FileSizeTest`, 5 tests: 81 to 99 % of the size, with files as small as 0.3 MB |
| (P) The same with the phone's encoders | `EncoderTest.theFileIsNoLargerThanChosen` on the phone: 94 to 99 % of the size in the first try. H.264 cannot make 1 MB from 12 seconds at 1080p; the app says so before, and then saves nothing |
| A size that leaves too little for the picture or the sound is said before, with a better resolution. Further tries are shown | `EncoderTest.aFileSizeCanBeChosen`, `FileSizeTest.soundThatLeavesNoRoomIsSaidBefore`, `.whatCannotBeMetIsNotSaved`, `FormatTest.furtherTriesAreCounted` |
| **C6** Original and export show the same frame at the same place, also turned, reshaped or smaller, with a line to drag, zoomed together | `CompareTest`, 3 tests. They found that smaller pictures could get other colors ([bug 25](../BUGS_FIXED.md)) |
| Afterwards, neither of the two decoders stays open and keeps memory | `CompareTest.noDecoderStaysOpen` |
| (P) The same with the phone's encoder | `ExportTest.aFileOfAChosenSizeCanBeComparedWithItsOriginal` on the phone |
| (P) Smaller pictures keep their colors in Android's own decoder, with every encoder | `EncoderTest.colorsThatNoOneNamesStayTheSame` on the phone |
| **C7** Size of the FFmpeg libraries | 24.5 MB, below the 25 MB of the brief. The four encoders add 13 MB |
| An encoder that needs more memory than is free is not started without a question | `EncoderTest.anEncoderThatNeedsTooMuchMemoryIsNotStartedWithoutAsking`, `FormatTest.encodersThatNeedMuchMemory` |

## Part D

Measured with whole exports through the phone's HEVC encoder at 12 Mbit/s, off the charger and with the screen off, on the test phone and on a
newer, faster one, both with Android 17. The videos have the bit rates of a phone's camera. Each number is the mean of two runs, in the order
software, phone, phone, software. Energy is all that the phone used, per frame.

| Video | The test phone: software → the phone's decoder | The newer phone |
|---|---|---|
| H.264, 1080p, 17 Mbit/s | 0.026 → 0.013 J (50 % less); 102 → 67 frames/s | 0.025 → 0.013 J (48 % less); 115 → 115 frames/s |
| H.264, 4K, 48 Mbit/s | 0.111 → 0.039 J (65 % less); 42 → 35 frames/s | 0.096 → 0.042 J (56 % less); 45 → 48 frames/s |
| HEVC, 4K, 40 Mbit/s | 0.166 → 0.038 J (77 % less); 30 → 37 frames/s | 0.140 → 0.054 J (61 % less); 37 → 50 frames/s |
| HEVC 10-bit, 4K, 40 Mbit/s | 0.233 → 0.051 J (78 % less); 21 → 31 frames/s | 0.229 → 0.106 J (54 % less); 19 → 29 frames/s |
| VP9, 4K, 37 Mbit/s | 0.112 → 0.043 J (61 % less); 35 → 32 frames/s | 0.110 → 0.054 J (51 % less); 38 → 42 frames/s |
| AV1, 4K, 19 Mbit/s | has no chip for it | 0.062 → 0.035 J (44 % less); 54 → 68 frames/s |

The phone's decoder needs 44 to 78 % less. On the test phone it is slower than software for H.264 and VP9, everywhere else as fast or faster. So it is offered.

- **The first version saved much less.** It brought every picture into the layout of software and then back into that of the phone's encoder. On the test phone, HEVC in 4K
  needed 0.065 J per frame instead of 0.038, HEVC with 10 bits 0.137 instead of 0.051. Now a picture that keeps its size, bits and colors goes to the encoder without a copy.
- **It saves less with much higher bit rates.** With H.264 of 137 Mbit/s in 4K it needs 39 % less on the test phone and 36 % less on the newer one, and is about a quarter slower than software on both.

| Requirement | Test and result |
|---|---|
| The choice is in the export settings, software is the default, and it is remembered | `DecoderTest.theChoiceIsRememberedAndTheResultIsTheSame` |
| Without a decoder for codec, profile, size and bit depth, the phone's is unavailable, with the reason. Who chose it reads that software is used | `DecoderTest.theReasonIsSaidWhereThePhoneCannotDecode` |
| A forced failure leaves no file and offers software for this export only | `DecoderTest.aDecoderThatFailsLeavesNoFileAndSoftwareIsOffered` |
| A forced difference is caught before the export, and the decoder is not used again | `DecoderTest.aDecoderThatShowsSomethingWrongIsNotUsedAgain` |
| (P) Both choices give the same pictures for each codec and bit depth that the test phone decodes in hardware | `HardwareDecodingTest.everyKindGivesTheSamePictures` on both phones: 65 clips with H.264, HEVC and VP9, the last two also with 10 bits, and on the newer phone 6 more with AV1, 8 and 10 bits. 48 frames of each are the same in every sample, and so are whole exports with the parts in another order. Without `0004` in [patches](../engine/ffmpeg/patches), 10 bits became 8 |
| Every way from the phone's layout to an encoder gives the same file: as it is, in planes, with fewer bits, smaller, between black bars | `decoder_test`: 115 videos, 9 more have pictures that phones do not decode |
| (P) The same with the phone's encoder | `HardwareDecodingTest.thePhonesEncoderMakesTheSameFile` on both phones |
| (P) A failure and one wrong sample are noticed on the phone too | `HardwareDecodingTest.whatGoesWrongIsNoticed` |
| (P) What the phones do not decode in hardware | MPEG-2, MPEG-4 and H.264 with 10 bits; the test phone also not AV1 |
