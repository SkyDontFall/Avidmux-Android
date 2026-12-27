# Checks of Phase 4

**Archived on 27 December 2026.** This is the record of a finished phase. It is not updated any more.

The requirements are those of the Phase 4 brief, [BUILD_PROMPT.md](../../BUILD_PROMPT.md). Tests marked (P) need a real phone, the others run on the
desktop. **Status: done, 26 December 2026,** version 0.4.0, with one open bug that the user accepted ([bug 35](../../BUGS.md)). The table "Final round" says what was tested on which commit.

**Which results count.** The user decided on 25 December 2026 that a test which passed consistently can be skipped if no later change can affect it
([phase check](phase-check.md#what-to-test)). Each result below names its commit. After `b7c3e50`, five commits changed code of the app: `6d28668` closes the
audio sheet when an audio file is saved, and the page "About and licenses" when something opens ([bugs 29 and 30](../../BUGS_FIXED.md)). `55f9c91` shortens one label
([bug 31](../../BUGS_FIXED.md)). `67a12f9` lets the text of a question scroll ([bug 32](../../BUGS_FIXED.md)), and nothing else depends on it. `b4584f9`
changed the small pictures and the position at the end ([bugs 33 and 34](../../BUGS_FIXED.md)). `80c42bf` changed only tests. The C++ code of the engine is the same in all of them.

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
| Signed with the user's key: shipping over debug and back, and a project of 0.3.0 opens | Pass. 26 Dec, the signed APKs of `0f0f8fc`. The user installed the debug, the shipping and again the debug APK by hand, as this phone refuses `app.reelseam` through `adb`. Android accepted each, and the edit was there both times. The project of 0.3.0: see "By hand". Both APKs have the same certificate, only arm64 libraries at 16 KB and no permission for the internet |

## Part A

| Requirement | Test and result |
|---|---|
| **A1** "Set start" at frame 4 and "Set end" at frame 6 mark frames 4 and 5, in either order. The zoom plays no part: both take the frame at the position line | `DraftTest.theFrameAtTheEndMarkerIsNotMarked` |
| Markers set in the wrong order swap; "Set end" on the last frame marks up to the end | `DraftTest.markersSetInTheWrongOrderSwap`, `.atTheLastFrameTheEndMarkerGoesToTheEnd` |
| Both markers at one place mark nothing: cut, copy, delete and "Keep only the marked part" are off, exports offer the whole edit | `DraftTest.bothMarkersAtOnePlaceMarkNothing`, `NamedMarkerTest.markersAtOnePlaceSwitchOffWhatNeedsAMarkedPart` |
| Projects of version 1 and 2 open with the same frames marked; version 3 comes back the same; damaged ones are refused | `ProjectTest.readsAVersion1File`, `.readsAVersion2File`, `.comesBackTheSame`, `.wrongFilesAreRefused` |
| A project that would be too large to open again is not saved. The app says why, and the file from before stays as it was | `ProjectsTest.aProjectThatWouldBeTooLargeToOpenIsNotSaved` ([bug 27](../../BUGS_FIXED.md)) |
| **A2** Named markers stay with their frame when parts are deleted, kept, inserted, appended or moved, and go away with a deleted frame | `DraftTest.namedMarkersStayWithTheirFrames`, `.namedMarkersMoveWithTheirSegment` (compares the source frame of each name after every possible move) |
| They are undo steps, count as unsaved changes, are saved in the project, and can be jumped to, renamed and removed in "Go to…" | `DraftTest.namedMarkersAreUndoSteps`, `NamedMarkerTest.namedMarkersAreListedRenamedRemovedAndSaved`, `.typingAName` |
| **A3** Every function of the 0.3.0 screen can be reached, in portrait and landscape; "Show all controls" brings the rows back and is remembered | `LayoutTest.everythingCanBeReachedInPortrait`, `…InLandscape` |
| **The picture is larger** than in 0.3.0, or fills the screen | `PictureSizeTest`: 16:9 is 360 x 202.5 dp (fills the width) and 446 x 251 dp; 9:16 is 163 x 290 dp and 175.5 x 312 dp (fills the height). That is with the handle of A6 and the small pictures of A7 |
| **A4** The panel covers only the controls and stays open | `LayoutTest.nothingMovesThePictureInPortrait`, `…InLandscape`, `EditingTest.movingAround` |
| **A5** Messages, the panel and the progress of an export neither move nor cover the picture. Progress and its cancel button are visible wherever the controls are scrolled to | `LayoutTest.nothingMovesThePicture…` |
| With text of 150 % on a screen of 339 x 734 dp, no word is broken and no label is cut off, in both directions | `LargeTextTest` ([bug 28](../../BUGS_FIXED.md)) |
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
| **B1** Each pair of container and codec in the first two tables of [formats.md](../formats.md) is read completely: every frame has the right number and time, in order and at random, and its sound is where the picture says | `index_test`, 120 of 120 clips. The check of the sound is new. It found that H.264 in MPG was 0.08 s off, and MPEG-4 in ASF 0.04 s |
| Frames are grabbed right, copies are the same packets, exports are exact to the frame | `grab_test` 120, `copy_test` 120, `reencode_test` 120 of 120. `join_test` 112, and 8 not applicable |
| VC-1, Windows Media 9 (WMV 3), WMA Pro and VP6, which no program here can write | `sample_test`, 7 of 7 public files: each frame is the same picture as plain FFmpeg decodes, in the same order. The first run found B-frames in the wrong order |
| Sound whose packets have no stated length (Opus, FLAC, Speex in FLV) is cut without a gap | `join_test`. Before the fix, 24 cuts lost 0.38 s |
| If only some frames cannot be decoded, the preview says which, and the rest can be edited. No other frame is shown instead | `EditingTest.aDamagedFrameIsNamedAndNotReplacedByAnother` ([bug 20](../../BUGS_FIXED.md)) |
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
| What Android's own reader finds in each file type, and what the phone's decoder makes of it | (P) `OutputsTest.picturesThatAndroidFinds`, `.soundThatAndroidFinds`: 56 pairs of picture and file type and 53 of sound, all like the tables in [formats.md](../formats.md). Outputs that Android does not find are offered with a warning until the user decides |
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
| **C2** (P) Each encoder in each file type that can hold its codec, also with a smaller picture: codec, size, every frame, and keyframes at least as often as chosen. The phone's own decoder shows the same frames | `EncoderTest.everyEncoderInEveryFileType` on the phone. The first run found that the phone's encoders made only one keyframe ([bug 24](../../BUGS_FIXED.md)) |
| (P) 10 bits and HDR are kept, or the app says before that they are not | `EncoderTest.deepColors` on the phone, with HDR10 and with 10-bit HEVC |
| Only encoders that the phone has are offered. AV1 and VP9 of a phone count only with a chip for them | `EncoderTest.onlyEncodersThatThePhoneHasAreOffered`. The test phone has none, so they are "untested" in [formats.md](../formats.md) |
| **C3** (P) The bitrate over 12 seconds is within 10 % in software and 15 % with the phone's encoders | `EncoderTest.theBitrateIsMet` on the phone: 6.2 % or less in software, 1.1 % or less with the phone's. Its H.264 encoder makes no less than 2 Mbit/s at 1080p, and the app says so before |
| **C4** Two passes; their notes are gone after success, failure and cancelling, and when the app starts again | `encoder_test`, `EncoderTest.theFileIsAsTheSettingsSay`, `.notesFromAnExportThatWasKilledAreDeleted` |
| **C5** The file is never larger than chosen, in every file type and with every encoder, with sound that is copied, converted or kept without loss | `FileSizeTest`, 5 tests: 81 to 99 % of the size, with files as small as 0.3 MB |
| (P) The same with the phone's encoders | `EncoderTest.theFileIsNoLargerThanChosen` on the phone: 94 to 99 % of the size in the first try. H.264 cannot make 1 MB from 12 seconds at 1080p; the app says so before, and then saves nothing |
| A size that leaves too little for the picture or the sound is said before, with a better resolution. Further tries are shown | `EncoderTest.aFileSizeCanBeChosen`, `FileSizeTest.soundThatLeavesNoRoomIsSaidBefore`, `.whatCannotBeMetIsNotSaved`, `FormatTest.furtherTriesAreCounted` |
| **C6** Original and export show the same frame at the same place, also turned, reshaped or smaller, with a line to drag, zoomed together | `CompareTest`, 3 tests. They found that smaller pictures could get other colors ([bug 25](../../BUGS_FIXED.md)) |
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
| (P) Both choices give the same pictures for each codec and bit depth that the test phone decodes in hardware | `HardwareDecodingTest.everyKindGivesTheSamePictures` on both phones: 65 clips with H.264, HEVC and VP9, the last two also with 10 bits, and on the newer phone 6 more with AV1, 8 and 10 bits. 48 frames of each are the same in every sample, and so are whole exports with the parts in another order. Without `0004` in [patches](../../engine/ffmpeg/patches), 10 bits became 8 |
| Every way from the phone's layout to an encoder gives the same file: as it is, in planes, with fewer bits, smaller, between black bars | `decoder_test`: 115 videos, 9 more have pictures that phones do not decode |
| (P) The same with the phone's encoder | `HardwareDecodingTest.thePhonesEncoderMakesTheSameFile` on both phones with Android 17; `.thePhonesEncoderGetsTheSamePictures` on the one with Android 16 |
| (P) A failure and one wrong sample are noticed on the phone too | `HardwareDecodingTest.whatGoesWrongIsNoticed` |
| (P) What the phones do not decode in hardware | MPEG-2, MPEG-4 and H.264 with 10 bits; the test phone also not AV1 |

## Landscape

Done on the test phone with Android 16, a screen of 2712 x 1220 pixels at 480 dpi, and Android's text set to 145 %. A script pressed the buttons through `adb`, turned the phone,
compared the texts before and after, and looked for texts and buttons under the keyboard, the camera and the system bars. Then Claude looked at the pictures.

Hold the phone in landscape. [phase-check.md](phase-check.md#the-landscape-list) has the pass rule for every row; the last but one column
only adds to it. Use `h264_bf.mp4` unless another clip is named. "Turn" means: turn the phone to portrait and back.

| | Screen | Do | Also passes only if | Result |
|---|---|---|---|---|
| L1 | Start screen | Use all four entries of "Open video or project". Open a file under "Recent", then "Clear list". Make an edit, end the app with `adb shell am crash`, start it: "Continue"; do it again: "Discard" | "Continue" brings the edit back, "Discard" does not | Passed. 25 Dec, `6d28668` without its change to `EditorScreen.kt` |
| L2 | Files from other apps | With an unsaved edit open, hand over a video with "Open with": once each "Cancel", "Add to the end" and "Replace". Then end the app with `am crash`, and hand over a video again: "Discard and open" | The edit is unchanged, longer, or replaced, in this order | Passed. 26 Dec, `0f0f8fc` |
| L3 | Opening, messages | Open a file that is not a video. Open `sounds/surround.mp4`. Cancel while a long video is being read | The progress and "Cancel" are visible. The message names the problem, and "OK" closes it. The picture does not move | Passed. 25 Dec, `b7c3e50` |
| L4 | Picture and playing | Play, pause, and turn while playing. Drag the handle beside the picture to its smallest and largest size, turn, and drag it back. Pinch to zoom, move the picture, "Show the whole picture" | Playing goes on after turning. Landscape and portrait keep a size each. The picture is not stretched | Passed. 26 Dec, `0f0f8fc` |
| L5 | Full screen | "Full screen", every button of the bar, move the bar to another corner, tap the picture to hide and show everything, use the timeline, leave with the button and with "Back". The same with `size_1080x1920.mp4` | The bar is where it was left when full screen is opened again. The upright video turns the screen upright, and afterwards it turns back | Passed. 26 Dec, `0f0f8fc` |
| L6 | Timeline | Tap, drag, pinch to zoom. Drag each marker by its grip. Long press on a segment and drag it to another place. The overview below the timeline while zoomed in. Waveform and small pictures with a longer video | The frame number and the picture follow. A line shows where a drag snaps to | Passed. 26 Dec, `0f0f8fc`. With the four white frames of bug 33 too, also upright. Pinching was not done, as `adb` has only one finger: both zoom buttons were used, and `PictureViewTest` does it with two fingers |
| L7 | "Show all controls" | Switch it on in "More". Both zoom buttons, all eight jumps, "Go to…", the button for the audio. Switch it off | Every row can be reached by scrolling, and everything of version 0.3.0 is there | Passed. 25 Dec, `6d28668`. 23 controls and the button for the audio |
| L8 | "Go to…" | Every button. "Time…" typed with the keyboard. "Name this frame…", jump to the name, rename and remove it. Search for a black frame with `black/h264.mp4`, and cancel one search. Close with "Close" and with "Back" | The panel stays open after a jump. The field, "Go", "Add" and "Cancel" stay visible above the keyboard | Passed. 26 Dec, `0f0f8fc` |
| L9 | Editing | "Set start", "Set end", undo, redo, cut, copy, paste, delete, and every entry of "More", with its four switches | The timeline shows each change, and undo takes it back | Passed. 25 Dec, `6d28668` |
| L10 | "Add video" | All eight entries. For one, turn while the file browser is open (bug 11 b) | The video is added at the chosen place each time | Passed. 25 Dec, `6d28668` |
| L11 | "Videos on this phone" | Open it for the first time and answer Android's question with some videos: "Allow more videos". Then all videos. Choose three in an order of your own, turn, "Add at the end". Refuse everything: "Allow access" or "Android's settings" | The numbers show the order, and the videos are added in that order. Nothing chosen is lost by turning | Passed. 25 Dec, `6d28668` without its change to `EditorScreen.kt` |
| L12 | "Image sequence" | Open the folder `images/png`, choose the series, each of the rates and a typed one, turn. The same with a folder without pictures | The length follows the rate. The field stays visible above the keyboard | Passed. 25 Dec, `b7c3e50` |
| L13 | "Save frame" | PNG and JPEG with `h264_bf.mp4`. JPEG with `pairs/other_depth.mp4`: once "Cancel", once "Save JPEG" | The question appears only for the second clip | Passed. 26 Dec, `0f0f8fc` |
| L14 | Audio sheet | Every entry of a track's menu, "Hear this", "Default", "Add video track", "Add audio file", "Back to the video's own tracks" | The list shows each change | Passed. 25 Dec, `6d28668` |
| L15 | Settings of a track | Each one: language, "Move by", volume, "Normalize" (also cancel it), channels, "Choose each channel" with 5.1, sample rate, format, bitrate. Normalize, change the marked part, then "Measure again" | The number fields and "Set" stay visible above the keyboard. All six channels can be set | Passed. 26 Dec, `55f9c91`. The first time, the label of the language field lost its last word (bug 31). Now it is whole. Measuring was cancelled with a sound of 50 minutes, as it is over at once with a short one |
| L16 | "Save as audio file" | Save a track as it is, and one converted to AC3 | The warning about AC3 files can be read before saving | Passed. 25 Dec, `6d28668` |
| L17 | "Subtitles…" | Add a file with Unicode and one without. For the second, look at the letters and choose. Language, "On at first", "Remove", "Back to the video's own tracks", "Add video track" with a video that has some | The lines to compare change with the choice. The list shows each change | Passed. 26 Dec, `55f9c91` |
| L18 | "About this video" | `described.mp4`: read all of it. Turn | The last line can be read | Passed. 25 Dec, `6d28668` without its change to `EditorScreen.kt` |
| L19 | Export sheet: the file | All seven file types. "Name" with the keyboard. "Rotation and shape": all directions, all shapes and a typed one. "What the file says" of `described.mp4`: "Keep the place", "Change", each switch. "Save named markers as chapters". Close it and open it again | The choices are still there. Each warning can be read to its end | Passed. 26 Dec: file types, name, rotation and shapes on `6d28668`; place, facts and markers on `55f9c91`, with `described.mkv`, as Android removes the place from the MP4 file. The clip has a date, title, comment and people, so there was no switch for a camera or other notes |
| L20 | Export sheet: "Lossless" and "Frame-exact" | "Lossless" with a cut that moves, and its "Go to". "Frame-exact" with each choice of sound. With `pairs/other_depth.mp4`, the question before re-encoding: "Cancel", then "Export anyway" | Each export is saved | Passed. 26 Dec, `0f0f8fc` |
| L21 | "Encoder settings" | Every encoder. Each of the three kinds of quality with a typed bitrate and file size, "Two passes", speed, size of the picture, keyframes, decoder. "Reset", "Use for every video". Turn | The number fields stay visible above the keyboard. Nothing is lost by turning | Passed. 26 Dec, `6d28668`. All seven encoders of the menu |
| L22 | More to export | "Pictures" with 3 marked frames in both formats. "GIF or animated WebP": "Set up", every choice of both types, save. "Contact sheet": "Set up", every choice, save | The expected size changes with the choices. All files are saved | Passed. 26 Dec, `6d28668` |
| L23 | While exporting, and after it | Cancel one export in the app and one in the notification. Leave the app during another and come back. Then "View", "Compare" and closing the message. Refuse and allow Android's question about notifications, each before an export | Progress and "Cancel" stay in sight while the controls are scrolled. Exports are saved whatever the answer. Cancelled ones leave no file | Passed. 25 Dec, `6d28668` without its change to `EditorScreen.kt` |
| L24 | "Compare" | Drag the line, zoom in, the frame slider, "Previous frame" and "Next frame", turn, close. Again with "Compare it with the original" in "More" | Both sides show the same frame number | Passed. 25 Dec, `b7c3e50` |
| L25 | Projects | "Save project", "Save project as…", open it again. Move its video to another folder and open it once more: "Do not open", then "Choose file". The same with the folder of an image sequence: "Choose folder" | The edit is the same as when it was saved | Passed. 25 Dec, `b7c3e50`: saved, saved as, opened again. 26 Dec, `55f9c91`: the moved video and folder are located, and the edits are as saved; `67a12f9`: both questions in landscape. The end of their text could not be read before (bug 32) |
| L26 | About and licenses | Scroll to the end, open one license and one link. Diagnostic log: "Share", "Clear". Go back with "Back" and with the gesture | The last line of the license can be read | Passed. 25 Dec, `6d28668` |

### Which row shows which part of the screen

| Code | Kind | Row |
|---|---|---|
| `EditorScreen`, `Editor`, `Side`, `Controls`, `TopBar` | The main screen, its two layouts, the controls, the bar on top | L1 to L25 |
| `OpenButton` | Menu | L1 |
| `Welcome`, with "Your last edit was not saved" and "Recent" | Start screen, with a card and a list | L1 |
| `ReceivedQuestion` | Dialog | L2 |
| `Opening`, `Message`, `Messages`, `Notice`, `ShortLived` | Progress, messages | L3, L23 |
| `Picture`, `ZoomEnd`, `SizeHandle` | Picture, button, handle | L4 |
| `FullScreen`, `Turned`, `Bar` | Full screen with its movable bar | L5 |
| `TimelineView`, `Overview`, `WantArt`, `Editing` | Timeline, overview, small pictures and waveform, buttons for moving | L6 |
| `TimeJumps` | Eight buttons | L7, L8 |
| `GoToPanel`, `Place`, `TypingDialog`, `TextEntry`, `TimeEntry`, `NameEntry`, "Looking for a black frame…" | Panel, dialogs | L8 |
| `EditButtons`, `IconAction` | Buttons and the menu "More" | L9 |
| `AddButton` | Menu | L10 |
| `WithMediaPicker`, `MediaPicker`, `LibraryCell` | The app's own list of videos | L11 |
| `WithImagePicker`, `SeriesSheet`, `SeriesRow` | Sheet | L12 |
| `SaveFrameButton`, `Question` | Menu, dialog | L13; `Question` also L20 |
| `SoundSheet`, `TrackCard`, `FileButtons` | Sheet, menu of a track, the row with "Export…" | L14; `TrackCard` of the subtitles L17 |
| `TrackSettings`, `Setting`, `NumberSetting`, `Picker`, `LanguageEntry`, `MappingDialog`, "Looking for the highest peak…" | Settings with their menus, dialogs | L15 |
| `SaveSoundSheet` | Dialog | L16 |
| `SubtitleSheet`, `CodingDialog` | Sheet, dialog | L17 |
| `InfoSheet` | Sheet | L18 |
| `ExportSheet`, `OptionsSheet`, `NameField`, `LookSettings`, `LookedAt`, `ShapeEntry`, `FactSettings`, `SwitchRow`, `SubtitlePlan`, `AndroidWarning` | Sheet and its parts | L19 |
| `CopyChoice`, `MovedCutRow`, `ReencodeChoice`, `Choice`, `SoundPlanText` | Parts of the export sheet | L20 |
| `EncoderSettings` | Part of the export sheet | L21 |
| `AnimationChoice`, `ContactSheetChoice` | Parts of the export sheet with their own dialogs | L22 |
| `ExportStatus`, `AskForNotifications` | Progress and result, Android's question | L23 |
| `CompareScreen`, `Side`, `Line` | Screen | L24 |
| `SaveProjectButton`, `LocateQuestion` | Menu, dialog | L25 |
| `AboutScreen`, `Components`, `LicenseText`, `LogText` | Screen with three views | L26 |
| `Sheet`, `Chips`, `Small`, `Warning`, `AppTheme` | Frame of the sheets, choices, text styles, colors | Every row that uses them |

## By hand, on the phone

The clips are in `testclips/out`. Copy the ones named here to the phone's `Download` folder. Phase 4 changed the player, the engine and its
libraries, so no result of [phase-3-checks.md](phase-3-checks.md#by-hand-on-the-phone) counts any more. Each check there is done again, here or
in the row named below. The projects for the four checks by ear were prepared through the app's own screen, so that the user only opens, plays and listens.

| Check | Steps | Passes if | Result |
|---|---|---|---|
| Sound and picture together | Make `flash.mp4` and `flash.mp3` with the commands in [phase-3-checks.md](phase-3-checks.md#by-hand-on-the-phone) and open `flash.mp4`. Delete frames 110 to 159. Then do this four times: play from the start over the cut; go to three places, one just before the cut, and play from each. 1. Track 1. 2. Track 2, "Move by" -300 ms. 3. Track 3, "Move by" +450 ms. 4. Add `flash.mp3` and choose "Hear this" on it | All four times, each beep starts together with its white flash, and no difference can be noticed, also after the cut | Passed. 26 Dec, `67a12f9`. The user did it and said that all was good |
| Very short sound (bug 18) | Open `flash.mp4`. Mark frames 125 to 128 and choose "Keep only the marked part". Play it 10 times, once a second, then 10 times with 6 seconds between | 10 beeps are heard each time | Passed. 26 Dec, `67a12f9`. The user did it and said that all was good |
| Project with a moved file | Open `h264_bf.mp4`, add `sounds/beep.mp3`, save the project, close the app. Move `beep.mp3` to another folder. Open the project | The app names `beep.mp3` and asks to locate it. After that, the track is back with its settings, and its 3000 Hz beeps can be heard | Passed. 26 Dec, `67a12f9`. The user did it and said that all was good |
| AC3 in another app | Open `flash.mp4`, remove tracks 2 and 3, set the format of track 1 to AC3, export as MP4. Play the file in an app with an AC3 decoder of its own, such as VLC | The app shows picture and sound from start to end without an error, and each beep from the second on starts together with its white flash. If this phone cannot decode AC3, AvidmuxPort warned before the export | Passed. 26 Dec, `67a12f9`. The user did it and said that all was good |
| Turned video with cuts | Open `rot90.mp4`. Delete the frames that show the numbers 40 to 59 and 90 to 99. Export it lossless, moving the cuts if the app asks, and then frame-exact. Open both results in AvidmuxPort and step over each cut | Both results are turned the same way as the original. In the frame-exact one, 39 is followed by 60 and 89 by 100. In the lossless one, the numbers jump where the export sheet said | Passed. 26 Dec, `55f9c91`. Both are turned 90° like the original. Frame-exact: 39 is followed by 60, and 89 by 100. Lossless: 29 is followed by 60, and nothing is left out at 90 to 99. The app said that one cut moves and that the other disappears |
| Shared video in a project (Phase 2) | Copy `h264_bf.mp4` to a name that the app never opened. Share it to the app from Android's app "Files". Save the project | The app says when saving that the video may have to be located again | Passed. 26 Dec, `55f9c91`. Handed over through `adb` with a right to read for now, as "Open with" does, not from the app "Files", and without the permission to read videos. The app says "Android lets this app read chk_lent.mp4 only for now … you may have to locate it". What Share sends: `ReceiveTest` |
| Log without names (Phase 2) | Open and export `h264_bf.mp4`. Information button, diagnostic log, and read the text | The export is in the log. No name of a file or folder is, and no place of `described.mp4` | Passed. 26 Dec, `55f9c91`. A script read the whole log: the exports are in it, no name, no folder and no place |
| Projects of 0.3.0 | Save a project with a cut and a marked part in version 0.3.0. Open it in 0.4.0 | The same frames are marked and cut | Passed. 26 Dec, `55f9c91`. 130 frames, and frames 50–59 marked in both. The app asked to locate the video, as Android gives each app its own right to read a file |
| Signed with the user's key | Install the debug APK, make an edit, install the shipping APK over it, and the debug APK again | Android accepts each, and the edit is still there | Passed. 26 Dec, the signed APKs of `0f0f8fc`. The user installed the debug, the shipping and again the debug APK by hand, as this phone refuses `app.reelseam` through `adb`. Android accepted each, and the edit was there both times |

| Check of an earlier phase | Now | Why that shows it |
|---|---|---|
| Language dialog with the keyboard (3) | L15 | The same dialog, in both directions |
| Sheets in portrait and landscape (3) | L14 to L22 | Each sheet is open while the phone turns |
| Edit kept when Android stops the app (2, 3) | `shipping_tests.py` | It runs `am kill` and finds the edit again |
| Typing a time (2) | L8 | The same dialog |
| `am crash` and start again (2) | L1 | The same command |
| "Open with", Share, Share several (2) | L2, `ReceiveTest` (P) | L2 hands over a video from another app. `ReceiveTest` sends what Share and Share several send |
| Background export, nothing half-finished left (2) | L23, `ExportTest` (P) | L23 leaves the app during an export and cancels in both places |
| APK: no network, arm64 only, 16 KB pages (2) | "The APK", below | Phase 4 added libraries |

## Scope of the phase check

Compared with `1bd4b2f`, the last commit before the phase, 183 files of code, tests, clips and build changed. Phase 4 changed FFmpeg, the engine, the player and
almost every screen, so at `b7c3e50` everything was due, and nothing was left out as "not affected".

| Changed in the phase | Can affect | Checks |
|---|---|---|
| FFmpeg: `engine/ffmpeg/build.sh` and its patches; Gradle files, R8 rules, manifest, licenses | Every format and encoder, the build | All suites in "Final round", `shipping_tests.py`, "The APK" |
| Engine in C++ (`engine/src/main/cpp`) and Kotlin (`engine/src/main/java`) | Opening, copying, re-encoding, sound, subtitles, pictures, projects | `run.sh`, `:engine:testDebugUnitTest`, the engine's phone tests |
| App: player, timeline, `EditorScreen.kt`, export and other sheets, video list, icons and texts | Every screen, exports, playing | `:app:testDebugUnitTest`, the app's phone tests, L1 to L26, the checks by hand |
| Tests, `testclips/`, `tools/release.py` | What they test, the release | The suites themselves, "Shipping APK" |

After `b7c3e50`, only this was due again:

| Commit | Changed | Can affect | Done again, on |
|---|---|---|---|
| `6d28668` | `SoundSheet.kt`, `EditorScreen.kt`: bugs 29 and 30 | Audio sheet, information page, what other apps hand over | Desktop tests; L7, L9, L10, L14, L16, L19, L21, L22, L26 on `6d28668`; the app's phone tests on `55f9c91` |
| `80c42bf` | Tests only | These tests | Desktop tests; `ImagesTest` |
| `55f9c91` | `SoundSheet.kt`: bug 31 | Language field | Desktop tests; L15, L17 |
| `67a12f9` | `EditorScreen.kt`: bug 32 | Three questions | Desktop tests; the questions of L25 |
| `b4584f9` | `TimelineArt.kt`, `TimelineView.kt`, `EditPlayer.kt`, `EditorViewModel.kt`, `EditorScreen.kt`, `FullScreen.kt`, `GoToPanel.kt`, `Draft.kt`: bugs 33 and 34 | Small pictures, position, playing, stepping, "Go to…" | Desktop tests; 11 phone tests and L2, L4, L5, L6, L8, L13, L20 on `0f0f8fc`, and both bugs, upright and in landscape |
| `b98de05`, `243ea14` | `shipping_tests.py` | Itself | `shipping_tests.py` on `0f0f8fc` |
| `47147b1` | `phone_tests.py`: `--only` | Itself | The 11 phone tests on `0f0f8fc` |
| `0f0f8fc` | `.gitignore` | Nothing | None |
| `609a42e`, `c94c96e` | `HardwareDecodingTest.kt`: one new test | Itself | The new test and two others of its class, on `c94c96e` |

Not affected after `b7c3e50`:

| Group | Last pass | Reason |
|---|---|---|
| Formats, encoders, sound, subtitles and pictures in the engine: `run.sh` and the engine's phone tests, except `ImagesTest` | `b7c3e50` | No change in the C++ code, FFmpeg or their clips since. `Draft.kt` is covered by `DraftTest` |
| `ExportTest` | `55f9c91` | No change in the export since |
| L1, L3, L11, L12, L18, L23, L24 | The commit in each row | No change in these screens since |

## Final round

The loop was spread over two days. A result of an earlier commit counts only where the code that it depends on did not change, as
"Which results count" at the top says.

| | |
|---|---|
| Dates and commits | 25 and 26 December 2026. `b7c3e50`: everything. `55f9c91`: what bugs 29 to 31 can affect. `b4584f9`: the desktop tests of Gradle. `0f0f8fc`, which has the same app and engine code: the phone checks that bugs 32 to 34 can affect, and the shipping test with the APK that the user signed |
| Phones, Android version | The test phone, Android 16, over Wi-Fi. Until 24 December also two phones with Android 17: their results are named where they count |
| Desktop FFmpeg (`libavcodec`) | 63.24.100 (FFmpeg 9.1) |
| `git status --short` before the tests | No code. `phone_tests.py` says for `b7c3e50`: "uncommitted except documents: nothing" |
| Clips: `make.py --check`, and those on the phone the same, both from `phone_tests.py` | 480 clips, 0 problems. On the phone 480 for the engine and 9 for the app, 0 not as on this computer |
| Engine library for the desktop | Built by `run.sh library` before the tests on `b7c3e50`. The engine did not change after that |
| FFmpeg for the phone: the checksums of its script, patches and libraries | The same, says `phone_tests.py`. FFmpeg 9.1, dav1d 1.5.5, Opus 1.6.1, LAME 4.1, libwebp 1.6.0, x264 `b35605ac`, x265 4.2, SVT-AV1 4.3.0, libvpx 1.17.0, NDK 30.0.16248370 |
| Hashes of the apps on the phone, the same as those built | Below this table |

```text
b7c3e50  app.reelseam.check:           ac5dd1d7b5767edf0bba968fc358cf92da9e05838fd4aa0cc3337c1f6ee120b6
b7c3e50  app.reelseam.check.test:      58798a99a5587950623882df5400ca703da504c5db15797b92125905d97e2e11
b7c3e50  app.avidmuxport.engine.test:  b56c99c66c85c4a1e52a144f6090bb3a7e4b5725413b14bdb79a84ca35277bee
55f9c91  app.reelseam.check:           9cd457dd0429d3ad3e7f3d2042d0ab85321a0ef77e72ed99651839f3192909a3
67a12f9  app.reelseam.check:           bb86438ad0cf8bd2b7901a55188ceabff1178ba846aa1701a875f0431d0d070b
0f0f8fc  app.reelseam.check:           4ed8e6e6af2497b5d5d6e1e29097c1a2c779f84c01d5af06ed9e4ee9321dc496
c94c96e  app.avidmuxport.engine.test:  c4e421dd1a45ba5a896632d56e33b4431996003026a28dd4684f10740629ca50
```

"Expected" is the number of tests in the code, from `phone_tests.py --list`, or the number of clips.

| Suite, with the command in [README.md](../../README.md) | Expected | Passed | Failed | Skipped | Not applicable |
|---|---|---|---|---|---|
| `run.sh index_test` | 124 clips | 124 | 0 | 0 | 0 |
| `run.sh copy_test` | 124 clips | 124 | 0 | 0 | 0 |
| `run.sh grab_test` | 124 clips | 124 | 0 | 0 | 0 |
| `run.sh reencode_test` | 124 clips | 124 | 0 | 0 | 0 |
| `run.sh join_test` | 124 clips, 8 of them not applicable | 116 | 0 | 0 | 8 |
| `run.sh pair_test` | 26 clips, 2 of them not applicable | 24 | 0 | 0 | 2 |
| `run.sh output_test` | 124 clips | 124 | 0 | 0 | 0 |
| `run.sh extras_test` | 124 clips | 124 | 0 | 0 | 0 |
| `run.sh animation_test` | 124 clips | 124 | 0 | 0 | 0 |
| `run.sh decoder_test` | 124 clips, 9 of them not applicable | 115 | 0 | 0 | 9 |
| `run.sh encoder_test` | 42 parts | 42 | 0 | 0 | 0 |
| `run.sh images_test` | 11 series | 11 | 0 | 0 | 0 |
| `run.sh sample_test` | 7 files | 7 | 0 | 0 | 0 |
| `run.sh sound_test` | 15 tests | 15 | 0 | 0 | 0 |
| `run.sh black_test` | 3 clips | 3 | 0 | 0 | 0 |
| `:engine:testDebugUnitTest`, on `b4584f9` | 80 | 80 | 0 | 0 | 0 |
| `:app:testDebugUnitTest`, on `b4584f9` | 174 | 174 | 0 | 0 | 0 |
| Engine on the phone, without `SmartCutTest`: `AnimationTest` 2, `BlackFramesTest` 1, `CopyTest` 3, `EncoderTest` 5, `GrabTest` 4, `HardwareDecodingTest` 3 (a fourth came with `609a42e`, see below), `ImagesTest` 4, `IndexTest` 6, `JoinTest` 7, `ManyCutsTest` 5, `OutputsTest` 6, `ReencodeTest` 7, `SoundTracksTest` 14, `VersionTest` 1 | 68 | 67 | 0 | 1 | 0 |
| App on the phone: `ExportTest` 11, `PlayTest` 5, `ReceiveTest` 3, `ReopenTest` 2, `TimelineSpeedTest` 1. On `55f9c91`. On `0f0f8fc` again the 11 of `PlayTest`, `ReceiveTest`, `ReopenTest` and `TimelineSpeedTest`: `CHOSEN TESTS PASSED` | 22 | 22 | 0 | 0 | 0 |
| `shipping_tests.py` on the phone, on `0f0f8fc`, with the signed APK | 25 checks | 25 | 0 | 0 | 0 |

The skipped engine test is `HardwareDecodingTest.thePhonesEncoderMakesTheSameFile`. It compares two files of the phone's encoder, and on the phone with Android 16
two exports of the same pictures differ, mostly because of [bug 35](../../BUGS.md), which is open. It passed on both phones with Android 17 on `06df435`, the last commit that changed the engine.
For this phone and version 0.4.0, the user accepted a new test in its place on 26 December 2026: `thePhonesEncoderGetsTheSamePictures`, with sizes that bug 35 does not touch. On `c94c96e` it passed there, and
so did `everyKindGivesTheSamePictures` and `whatGoesWrongIsNoticed` again. It finds one changed sample and two swapped frames at the right packet. It has not run on the phones with
Android 17, and not with 10 bits, as the app cannot use this phone's 10-bit decoder.

`ImagesTest.everyKindIsReadAndExported` failed on `b7c3e50`, as the test expected 10 bits where the app had warned that this phone's encoder makes 8. Since `80c42bf` the test takes that into
account: 4 of 4 passed.

| Other results | Result |
|---|---|
| Memory with 3000 pictures instead of 30 | Between 6 MB less and 7 MB more, also while zooming |
| Memory with a video of 10 hours (900,000 frames) instead of 6 seconds (150 frames), on `b7c3e50` | **About 200 MB more:** 370 instead of 172 MB after opening, 396 instead of 210 MB at the end. It is there from the opening on, and zooming and moving along add nothing to the difference. It is the list of all frames, about 220 bytes for each: 20 MB for each hour at 25 frames a second. See "Conflicts" |
| The short vibration when a marker snaps | Android lists it as done |
| The place of a video | Android 16 removes it from MP4 files before the app can read them, both from the app's list and with "From files". The app then says nothing about a place, and the new file has none. In MKV files, the app shows the place |
| Filtered out as an experiment, decides nothing: `SmartCutTest` (P), 5 tests, and `smart_test` | Not run. [smart-cut.md](../smart-cut.md) has the earlier results |
| Conflicts | One, closed. `BUILD_PROMPT.md` said that memory must not grow with the length of the video, but the list of frames does. On 26 December 2026 the user accepted this as a known limit. It is in `README.md` |
| Open bugs | One: [bug 35](../../BUGS.md). With the phone's encoder, lines that players cut off can hold old bytes from memory. The [phase check](phase-check.md) does not allow "done" with an open bug. The user made an exception on 26 December 2026: 0.4.0 is released with it, and Phase 5 repairs it |

### What "Not applicable" leaves out

| Clips | Not checked with them | Covered by |
|---|---|---|
| `join_test`: `rot90.mp4` | Edits with many cuts of a turned video, as the test cannot read a turned barcode | One cut: `copy_test`, `reencode_test`, `CopyTest`, `ReencodeTest` (P). **Many cuts: no test,** so by hand, "Turned video with cuts" |
| `join_test`: the 7 clips `size_*` | Edits with many cuts in other picture sizes | Each size with one cut: `copy_test`, `reencode_test`, `CopyTest`, `ReencodeTest` (P). Many cuts do not depend on the size: the 116 other clips of `join_test` |
| `pair_test`: `h264_first.mp4`, `hevc_first.mp4` | Nothing. They are the other half of every pair | The 24 other clips of `pair_test` |
| `decoder_test`: the 9 clips with DNxHR, MJPEG and ProRes | The phone's decoder with pictures of 4:2:2 or full-range JPEG color, which phones do not decode | `DecoderTest.theReasonIsSaidWhereThePhoneCannotDecode`: the app uses software for them and says so |

### Fixed bugs

[BUGS_FIXED.md](../../BUGS_FIXED.md) names the test for each bug, 1 to 18 and 20 to 34. All of those tests are in the suites above. Four bugs also
need a check by hand: 11 b, turning while a file is chosen (row L10), 12, the keyboard over the language dialog (row L15), 16, the keyboard in
landscape (rows L8 and L15), and 18, very short sound (table "By hand").
