# Phase 3: what shows that each requirement is met

The requirements are those of the Phase 3 brief, [BUILD_PROMPT.md](../BUILD_PROMPT.md). Tests marked (P) need a real phone, the
others run on the desktop. `sound_test` is the engine's desktop test, with the part of it that applies. Results are at the end.

**Status: none of the tests marked (P) has run yet, as no phone was connected.** They compile. The phase is not done until they pass.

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
| Opus, FLAC and PCM in MP4 | Pass on the desktop. Not offered until `SoundTracksTest.whatThisPhoneReadsFromMp4` (P) says whether Android reads them |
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

| Check | Result |
|---|---|
| Sound and picture together while playing, after seeking and across cuts | Not done yet |
| Choosing a language in the dialog, with the keyboard open | Not done yet |
| The audio sheet, its dialogs and the export sheet in portrait and landscape | Not done yet |
| Saving a project with an added file, and opening it after the file was moved | Not done yet |
| An export with AC3, played by another app | Not done yet |

## Results on the desktop (23 December 2026, version 0.3.0)

| Tests | Passed | Failed |
|---|---|---|
| Engine: index 55, copy 55, grab 55, reencode 55, join 47, pair 24, black 3 | 294 clip checks | 0 |
| Engine: `sound_test` | 13 | 0 |
| `:engine:testDebugUnitTest` | 52 | 0 |
| `:app:testDebugUnitTest` | 50 | 0 |
| On the phone, both test apps and by hand | not run | |

The worst distance between picture and sound over 24 parts from two videos, with shifts of 0, +300 and -450 ms, was 11 ms for
copied sound. Converted sound was exact to 0.1 ms. These numbers are from the desktop, where x264 re-encodes the picture and
not the phone's encoder.
