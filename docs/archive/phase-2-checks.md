# Phase 2: what shows that each requirement is met

**Archived on 27 December 2026.** This is the record of a finished phase. It is not updated any more.

The requirements are those of the Phase 2 brief (`git show f9474a6:BUILD_PROMPT.md`). Tests marked (P) ran on a real phone, the others on the desktop. "By hand"
means it was done on the phone's screen. Results are at the end.

## What existed already

| Requirement | Shown by |
|---|---|
| Lossless trim: clean cuts only, snapped times shown first | `CopyTest` (P), `ExportingTest.uncleanCutsAreShownBeforeTheyMove` |
| Frame-exact trim keeps exactly the chosen frames | `ReencodeTest.exactTrimKeepsExactlyTheChosenFrames`, `trimToOneFrame` (P) |
| Insert fits any size without cropping | `ReencodeTest.insertStartsOnTheChosenFrame`, `insertAtBothEnds` (P) |
| Frame grab: exact, source size and depth, up to 300 | `GrabTest` (P), `ExportingTest.noMoreThan300PicturesAtATime` |
| Background export with progress and cancel, nothing half-finished left | `ExportTest` (P), by hand |

## 1. Fixes

| Requirement | Shown by |
|---|---|
| MP4 index first | `ManyCutsTest` (P) |
| Moving it respects cancel, and no file stays behind | `ManyCutsTest.movingTheIndexCanBeCancelled`, `ExportTest.cancelWhileTheIndexMovesLeavesNothingBehind` (P) |
| Check for free space | `ExportTest.aFullPhoneIsNoticedBeforehand` (P) |
| Original sound kept, under 50 ms off, or AAC with the reason | `ManyCutsTest.reencodingWithTheOriginalSound`, `soundFromSeveralVideosHasToBeConverted` (P), `ExportingTest.theSoundIsKeptUnlessThereIsAReason` |
| Markers in the wrong order swap | `DraftTest.markersSetInTheWrongOrderSwap` |
| JPEG, with a warning for deep or HDR video | `GrabTest.jpegShowsTheRequestedFrame` (P), `EditingTest.jpegOfDeepVideoSaysWhatIsLost` |
| "Open with", Share, Share several; unsaved edits are safe | `ReceiveTest` (P), `EditingTest.anotherVideoAsksBeforeReplacingAnEdit`, by hand |

## 2. Timeline

| Requirement | Shown by |
|---|---|
| Cut, copy, paste, delete, reorder, keep, append, insert | `TimelineTest`, `DraftTest`, `EditingTest.editingWithTheButtons`, `severalFiles` |
| Undo, redo, reset; removing everything is refused | `DraftTest.undoAndRedo`, `EditingTest.editingWithTheButtons`, `theWholeVideoCannotBeRemoved` |
| Zoom and pan, single frames can be hit | `EditingTest.touchingTheTimeline` |
| Plays the edit with sound across cuts and files | `PlayTest.anEditPlaysWithSoundAcrossCutsAndFiles` (P), `PlaybackTest` |
| Still frames are exact | `IndexTest` (P), `PlaybackTest.goingToTheCurrentFrameWhilePlayingShowsThatFrame` |
| Editing works if the phone cannot play the file | `PlayTest.unusualVideosCanBeEditedEvenIfTheyDoNotPlay` (P) |
| Videos stay open while something needs them | `EditingTest.unusedVideosAreClosedOnlyWhenNothingNeedsThem`, `aSearchOutlivesItsVideo` |

## 3. Navigation

| Requirement | Shown by |
|---|---|
| First, last, time, jumps, markers, cuts | `EditingTest.movingAround`, `FormatTest`, `TimelineTest`; typing a time by hand |
| Black frames both ways, with progress and cancel | `BlackFramesTest` (P), `EditingTest.blackFrames`, `black_test` |

## 4. Lossless export of many segments

| Requirement | Shown by |
|---|---|
| Any list of clean cuts; same packets as the source | `ManyCutsTest.copiesOfManyGroups` (P), `join_test` |
| Other cuts are shown and moved only on request | `CopyPlanTest`, `ExportingTest.uncleanCutsAreShownBeforeTheyMove` |
| Identical settings: plain copy | `JoinTest.*WithIdenticalSettings` (P) |
| Other parameter sets: in the stream, decodes on the phone, with a warning | `JoinTest.*WithDifferentParameterSets`, `setsInTheStreamHaveTheRightTag` (P), `ExportingTest.differentSettingsAreJoinedWithAWarning` |
| Anything else refused with the property | `JoinTest.anyOtherDifferenceIsRefused` (P), `pair_test`, `ExportingTest.differentFormatsAreRefusedWithTheReason` |

The brief first named the tag `avc3` for H.264. It was changed to `avc1`; bug 6 in [BUGS_FIXED.md](../../BUGS_FIXED.md) says why.

## 5. Projects

| Requirement | Shown by |
|---|---|
| Save and reopen, versioned, frames by index | `ProjectTest`, `ProjectsTest.aSavedProjectOpensToTheSameEdit`, `ReopenTest` (P) |
| Lasting permission, or a note when saving | By hand |
| Missing or changed videos have to be located | `ReopenTest.aProjectReopensAndReportsAMissingVideo` (P), `ProjectsTest` |
| Back after Android stopped the app; asks after a crash | `ReopenTest.theEditIsBackAfterAndroidStoppedTheApp` (P), `ProjectsTest`, by hand with `am kill` and `am crash` |
| Recent files, can be cleared | `ProjectsTest.recentFilesCanBeOpenedAndCleared` |
| Log without names, shared only by the user | `ProjectsTest.theLogTellsWhatHappenedButNoNames`, by hand |

## 6. Smart cut

An experiment, not in the app. `SmartCutTest` (P); see [smart-cut.md](../smart-cut.md).

## Rules

| Requirement | Shown by |
|---|---|
| Copies: rotation, color, order of timestamps, open groups | `CopyTest`, `ManyCutsTest`, `JoinTest` (P), `copy_test` |
| Sound under 50 ms off over at least 20 cuts, not adding up | `ManyCutsTest` with 24 parts (P), `join_test` |
| Re-encoding keeps size, color, depth and bitrate, or warns | `ReencodeTest` (P) |
| A clip without sound is silent | `ReencodeTest.clipWithoutSoundIsSilent` (P) |
| Outputs decode completely, also with the phone's decoder | `ManyCutsTest`, `JoinTest` (P), the desktop tests |
| PNG: 16 bits for deep video, HDR information kept | `GrabTest` (P), `grab_test` |
| Every input must be seekable | `IndexTest.aStreamThatCannotBeRewoundIsRefused` (P) |
| No network, arm64 only, 16 KB pages, GPL build of FFmpeg | Checked in the APK |

## Results of the last full run (23 December 2026, version 0.2.2)

Nothing was changed during this run, and it found no new bugs. Phone: the test phone, Android 17.

| Tests | Passed | Failed |
|---|---|---|
| Engine on the desktop: index, copy, grab, reencode, join, pair, black | 294 clip checks | 0 |
| `:engine:testDebugUnitTest` | 34 | 0 |
| `:app:testDebugUnitTest` | 34 | 0 |
| App on the phone | 15 | 0 |
| Engine on the phone, including `SmartCutTest` | 36 | 0 |
| By hand: typed time; `am kill` and return; note when saving a shared video; `am crash` and start again | 4 | 0 |

The worst distance between picture and sound over 24 parts was 25 ms; 50 ms are allowed.
