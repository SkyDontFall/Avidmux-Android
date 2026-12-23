# Phase 3: what shows that each requirement is met

The requirements are those of the Phase 3 brief, [BUILD_PROMPT.md](../BUILD_PROMPT.md). Tests marked (P) need a real phone, the
others run on the desktop. `sound_test` is the engine's desktop test, with the part of it that applies. Results are at the end.

**Status: built, phone check open.** The phone check has begun. It found bugs 8 to 13 ([BUGS_FIXED.md](../BUGS_FIXED.md)), which are
fixed. Which tests marked (P) passed in that run was not written down, so all of them count as open here. The phase is not done until one full round
on the phone passes without new bugs, and until then Phase 4 does not start.

## What existed already

[phase-2-checks.md](phase-2-checks.md) lists the tests. All of them are still there. Two changed with the brief:

- `JoinTest.anyOtherDifferenceIsRefused` became `anyOtherDifferenceOfThePicturesIsRefused` and `ifOnlyTheSoundDiffersItIsConverted` (P),
  as joins are now allowed where only the sound differs.
- `ManyCutsTest.copiesOfManyGroups` (P) also checks that the sound of an untouched edit is copied.

## 1. Audio settings in the edit

| Requirement | Shown by |
|---|---|
| Ordered tracks; untouched ones follow the main video | `SoundTest.untouchedTracksFollowTheMainVideo` |
| Undo, redo, reset, unsaved changes | `SoundTest.everySettingIsAnUndoStep`, `editsKeepTheSound` |
| Project version 2; version 1 opens untouched | `ProjectTest` |
| Added files stay open while undo needs them | `SoundTest.undoKeepsAddedFilesOpen`, `SoundScreenTest.undoKeepsAnAddedFileOpen` |

## 2. Choosing tracks

| Requirement | Shown by |
|---|---|
| Keep, remove, reorder, duplicate | `SoundTest.removeMoveDuplicateAndDefault`, `SoundScreenTest.tracksAreChosenAndExported`, `sound_test selection`, `SoundTracksTest.orderLanguagesAndDefaultTrack` (P) |
| Languages and default track in the output | the same two |
| Searchable list of languages | `SoundTest.languagesAreFoundByNameAndBothCodes`; the dialog itself by hand (P) |
| No tracks left: no sound, and it says so | `SoundScreenTest.withoutTracksTheExportSaysThatItIsSilent` |
| Clips with fewer tracks | `SoundTest.clipsWithFewerTracksGiveTheirLastOne`, `SoundScreenTest.videosWithFewerTracksAreNamed` |

## 3. Added audio files

| Requirement | Shown by |
|---|---|
| All input types; run on across cuts; a marked part uses the matching part | `sound_test added`, `SoundTracksTest.addedFilesRunOnAcrossCuts` (P) |
| Silence at the end, or cut off | `sound_test added` |
| Variable-bitrate MP3 in sync after 10 minutes | `sound_test long_video`, `SoundTracksTest.aLongFileWithChangingBitrateStaysInSync` (P) |
| Projects find them again, or ask for them | `SoundScreenTest.anAddedFileStaysWithTheProject` |
| A file without sound is refused | `SoundScreenTest.aFileWithoutSoundIsRefused` |

## 4. Processing

| Requirement | Shown by |
|---|---|
| Shift against the source picture; nothing from removed parts | `sound_test many_copied`, `many_reencoded`; `SoundTracksTest.manyShiftedSegments*` (P) |
| A shift alone copies packets | `sound_test shifted_packets`, `SoundTracksTest.aShiftedCopyHasTheSourcesPackets` (P) |
| Gain, clipping reported | `sound_test gains`, `SoundScreenTest.clippingIsReportedAfterTheExport`, `SoundTracksTest.gainAndNormalizing` (P) |
| Normalizing to -1 dBFS; measured again after changes; silence left alone | the same, `SoundTest.aPeakCountsOnlyForWhatWasMeasured`, `SoundScreenTest.normalizingMeasuresTheMarkedPartAndTellsWhenItIsOutdated` |
| Sample rates | `sound_test rates`, `SoundTracksTest.sampleRates` (P) |
| Mixing without clipping, remapping | `sound_test channels`, `SoundTracksTest.mixingAndRemappingChannels` (P) |

## 5. Encoding

| Requirement | Shown by |
|---|---|
| Picture copied, sound converted | `sound_test codecs` and `many_copied` (packet hashes), `SoundScreenTest.soundIsConvertedWhileThePictureIsCopied`, `SoundTracksTest` (P) |
| Every offered codec and container | `sound_test codecs`, `SoundTracksTest.everyOfferedKindOfSound` (P) |
| Offered only where Android's reader finds it: no PCM in MP4, no AC3 in MKV (bug 8) | `SoundTracksTest.everyOfferedKindOfSound`, `whatThisPhoneReadsOfTheOthers` (P) |
| Conversions are shown with the reason before the export | `SoundScreenTest.theExportSheetSaysWhatHappensToEachTrack`, `ExportingTest.theSoundIsKeptUnlessThereIsAReason` |
| Joins where only the sound differs | `pair_test`, `ExportingTest.whenOnlyTheSoundDiffersThePictureIsStillCopied`, `JoinTest.ifOnlyTheSoundDiffersItIsConverted` (P) |

## 6. Saving only the audio

| Requirement | Shown by |
|---|---|
| Copied where a file type fits, else converted; correct FLAC header | `sound_test copied_files`, `converted_files`, `SoundTracksTest.soundFiles` (P) |
| Background export into `Music/AvidmuxPort` | `SoundScreenTest.onlyTheSoundIsSaved`, `ExportTest.onlyTheSoundIsSaved` (P) |
| Nothing left after a cancel or a killed app | `SoundScreenTest.aCancelledAudioExportLeavesNothing`, `ExportTest.cancellingASoundLeavesNothingBehind`, `startingAgainRemovesOnlyUnfinishedFiles` (P) |

## 7. Hearing the result

| Requirement | Shown by |
|---|---|
| The player gets the samples of the export | `sound_test preview`, `SoundScreenTest.thePlayerGetsTheSamplesOfTheExport`, `SoundTracksTest.playingAndExportingHaveTheSameSamples` (P) |
| Changes, shifts and added files are heard; no decoder of the phone is needed | `PlayTest.changedAndAddedSoundPlays`, `everyKindOfSoundPlays` (P) |
| Within 50 ms after seeking and across cuts, by ear and eye | By hand (P) |

## Landscape (`ROADMAP.md`)

| Requirement | Shown by |
|---|---|
| Audio sheet and its dialogs on a wide, low screen | `SoundScreenTest.landscape`; all else by hand (P) |

## By hand, on the phone

The clips are in `testclips/out`. Copy the ones named here to the phone's `Download` folder. They show their frame number and beep
at the start of every second, which is at frames 0, 25, 50 and so on. Write the date, the commit and, if another app is used, its
name and version beside each result.

| Check | Steps | Passes if | Result |
|---|---|---|---|
| Sound and picture together | Open `h264_bf.mp4`. Delete frames 40 to 59, so that there is a cut. Play from the start; then seek to three places, one just before the cut, and play from each. Do it again with the track moved by +300 ms. | Each beep starts when the number reaches a multiple of 25, with the shift 300 ms (7 to 8 frames) later. No difference can be noticed. If in doubt, film it at 120 pictures a second or more: at most 50 ms, which is 6 pictures at 120. | Not done yet |
| Language dialog with the keyboard | Audio sheet, "Language". Type `ger`, choose German. Do it in portrait and in landscape. | The search field, "Cancel" and at least one language are visible above the keyboard, the list scrolls to its end, and the track then shows German. | Not done yet |
| Sheets in portrait and landscape | Open `sounds/languages.mkv`. In each direction, open the audio sheet, the language dialog, "Choose each channel", "Save track … as audio file" and the export sheet. Turn the phone while each one is open. | Every control can be reached, by scrolling if needed. No text or button is cut off or covered. Turning closes nothing and loses no setting. | Not done yet |
| Project with a moved file | Open `h264_bf.mp4`, add `sounds/beep.mp3`, save the project, close the app. Move `beep.mp3` to another folder with a file manager. Open the project. | The app names `beep.mp3` and asks to locate it. After that, the track is back with its settings, and its 3000 Hz beeps can be heard. | Not done yet |
| AC3 in another app | Open `h264_bf.mp4`, set the track's format to AC3, export as MP4. Play the file in an app with an AC3 decoder of its own, such as VLC. | The app shows picture and sound from start to end without an error, and each beep starts at a multiple of 25. If this phone cannot decode AC3, AvidmuxPort warned before the export. | Not done yet |

## Results on the desktop (23 December 2026, version 0.3.0)

Run after bugs 8 to 13 were fixed, on commit `bba9a04` with uncommitted changes to the test tools, two desktop tests, `ReencodeTest`
and documents. The app and the engine were as in that commit. All clips were made again first. Desktop FFmpeg 9.1
(libavcodec 63.24.100). The commands are those of "Test" in [README.md](../README.md).

| Tests | Passed | Failed | Skipped |
|---|---|---|---|
| Engine: index 55, copy 55, grab 55, reencode 55, join 47, pair 24, black 3 | 294 clip checks | 0 | 0 |
| Engine: `sound_test` | 13 | 0 | 0 |
| `:engine:testDebugUnitTest` | 52 | 0 | 0 |
| `:app:testDebugUnitTest` | 53 | 0 | 0 |
| On the phone, both test apps and by hand | no full round recorded | | |

Not applicable: 8 clips in `join_test` and 2 in `pair_test`. `ReencodeTest` now also expects the right result from phones without
10-bit encoding. It compiles, but has not run on a phone since that change.

The worst distance between picture and sound over 24 parts from two videos, with shifts of 0, +300 and -450 ms, was 11 ms for
copied sound. Converted sound was exact to 0.1 ms. These numbers are from the desktop, where x264 re-encodes the picture and
not the phone's encoder.
