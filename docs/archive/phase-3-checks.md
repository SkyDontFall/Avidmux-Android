# Phase 3: what shows that each requirement is met

**Archived on 27 December 2026.** This is the record of a finished phase. It is not updated any more.

The requirements are those of the Phase 3 brief (`git show f7c7edd:BUILD_PROMPT.md`). Tests marked (P) need a real phone, the
others run on the desktop. `sound_test` is the engine's desktop test, with the part of it that applies. Results are at the end.

**Status: done, 24 December 2026.** One full loop of the [phase check](phase-check.md) passed on commit `1bd4b2f` without a change of the code and
without a new bug: all desktop tests, all phone tests, the checks by hand and the landscape list, on one phone. The tables at the end have the
results. The phase check found bugs 8 to 13, 16 and 17, and the user found bug 18. All are fixed ([BUGS_FIXED.md](../../BUGS_FIXED.md)).

**The design check is complete.** [design-decisions.md](../design-decisions.md) has its results. It came before the phase check.
The design check changed the engine and the app (`e48829f` and later, 24 December 2026): files that can no longer be read, one rule for the
file type of copied sound, and optimized C++ code in the APK. All results from before that count no longer.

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
| Nothing is lost silently if the storage of a file fails while it is opened, copied or converted (bugs 14 and 15) | `copy_test`, `sound_test failing_storage`, `ExportingTest.aVideoThatCanNoLongerBeReadIsNotExported`, `theSheetSaysThatAVideoCanNoLongerBeRead` |
| Joins where only the sound differs | `pair_test`, `ExportingTest.whenOnlyTheSoundDiffersThePictureIsStillCopied`, `JoinTest.ifOnlyTheSoundDiffersItIsConverted` (P) |

## 6. Saving only the audio

| Requirement | Shown by |
|---|---|
| Copied where a file type fits, else converted; correct FLAC header | `sound_test copied_files`, `converted_files`, `SoundScreenTest.eachKindOfSoundHasItsFileType`, `SoundTracksTest.soundFiles` (P) |
| Background export into `Music/AvidmuxPort` | `SoundScreenTest.onlyTheSoundIsSaved`, `ExportTest.onlyTheSoundIsSaved` (P) |
| Nothing left after a cancel or a killed app | `SoundScreenTest.aCancelledAudioExportLeavesNothing`, `ExportTest.cancellingASoundLeavesNothingBehind`, `startingAgainRemovesOnlyUnfinishedFiles` (P) |

## 7. Hearing the result

| Requirement | Shown by |
|---|---|
| The player gets the samples of the export | `sound_test preview`, `SoundScreenTest.thePlayerGetsTheSamplesOfTheExport`, `SoundTracksTest.playingAndExportingHaveTheSameSamples` (P) |
| Changes, shifts and added files are heard; no decoder of the phone is needed | `PlayTest.changedAndAddedSoundPlays`, `everyKindOfSoundPlays` (P) |
| Also the last half second and very short edits are heard (bug 18) | `PlayTest.veryShortSoundStartsEveryTime` (P), `PlaybackTest.aStopWaitsUntilTheSoundPlays`, by hand (P) |
| Within 50 ms after seeking and across cuts, by ear and eye | By hand (P) |

## Landscape (`ROADMAP.md`)

| Requirement | Shown by |
|---|---|
| Audio sheet and its dialogs on a wide, low screen | `SoundScreenTest.landscape` |
| Every screen and function | The list below, by hand (P) |

Hold the phone in landscape. [phase-check.md](phase-check.md#the-landscape-list) has the pass rule for every row; the last but one column
only adds to it. Use `h264_bf.mp4` unless another clip is named. Write the date and the commit beside each result.

| | Screen | Do | Also passes only if | Result |
|---|---|---|---|---|
| L1 | Start screen | Open the menu of "Open video or project" and use both entries. Open a file under "Recent", then "Clear list". Make an edit, end the app with `adb shell am crash app.avidmuxport`, start it: "Continue"; do it again: "Discard". | "Continue" brings the edit back, "Discard" does not. | Passed. 24 Dec, `58bd0ee`. After "Continue" the edit had its 124 frames in 2 segments again |
| L2 | Files from other apps | With an unsaved edit open, hand over a video with "Open with": once each "Cancel", "Add to the end" and "Replace". | The edit is unchanged, longer, or replaced, in this order. | Passed. 24 Dec, `58bd0ee`. 50 frames, then 110, then only the new video |
| L3 | Opening, messages | Open `sounds/surround.mp4` and a file that is not a video. Cancel while a long video is being read. | The progress and "Cancel" are visible. The message names the problem, and "OK" closes it. | Passed. 24 Dec, `58bd0ee`. The progress was seen with a clip of 10 hours. The text file: "This is not an MP4, MOV, MKV, MPEG-TS or AVI file, or it is damaged." |
| L4 | Picture and playing | Play, pause, and turn the phone while playing. | The whole picture is visible, not stretched. Playing goes on after turning. | Passed. 24 Dec, `1bd4b2f`. Started in landscape, at frame 33 turned to portrait, at 93 turned back, paused at 158, where it stayed |
| L5 | Timeline | Tap and drag on it, zoom in and out. Use the frame and keyframe buttons and all eight jumps. | The frame number and the picture follow each step. | Passed. 24 Dec, `58bd0ee` |
| L6 | Markers and "Go to..." | "Set start", "Set end", every entry of the menu. Type a time with the keyboard. Search for a black frame in the clips of `black/`, and cancel one search. | The time field, "Go" and "Cancel" stay visible above the keyboard. | Passed. 24 Dec, `58bd0ee`. The time field, "Go" and "Cancel" were covered there (bug 16), so that part was done again after the fix, 24 Dec, `876cc1f`: passed |
| L7 | Editing | Undo, redo, cut, copy, paste, delete, and every entry of "More". | The timeline shows each change, and undo takes it back. | Passed. 24 Dec, `58bd0ee` |
| L8 | "Add video" | All four entries. For one, turn the phone while the file browser is open (bug 11 b). | The video is added at the chosen place each time. | Passed. 24 Dec, `58bd0ee` |
| L9 | "Save frame" | PNG and JPEG with `h264_bf.mp4`. JPEG with `pairs/other_depth.mp4`: once "Cancel", once "Save JPEG". | The question appears only for the second clip. The pictures are in `Pictures/AvidmuxPort`. | Passed. 24 Dec, `58bd0ee` |
| L10 | Audio sheet | Every entry of a track's menu, "Hear this", "Default", "Add video track", "Add audio file", "Back to the video's own tracks". | The list shows each change. | Passed. 24 Dec, `876cc1f`. A file was added while turning the phone. "Hear this" again on `1bd4b2f`, as playing changed with bug 18: the line then said "you hear track 2", and its sound played |
| L11 | Settings of a track | Set each one: language, "Move by", volume, "Normalize" (also cancel it), channels, "Choose each channel" with 5.1, sample rate, format, bitrate. Normalize, change the marked part, then "Measure again". | The number fields and "Set" stay visible above the keyboard. All six channels can be set. | Failed on `58bd0ee` (bug 16). Passed after the fix, 24 Dec, `876cc1f`. "Normalize" was cancelled with a clip of 3 hours, as 10 minutes take less than half a second |
| L12 | "Save as audio file" | Save a track as it is, and one converted to AC3. | The warning about AC3 files can be read before saving. Both files are in `Music/AvidmuxPort`. | Passed. 24 Dec, `876cc1f`. `.m4a` with 6.001 s, `.ac3` with 6.016 s, for an edit of 6 s |
| L13 | Export sheet | Both file types. "Lossless" with a cut that moves, and its "Go to". "Frame-exact" with each choice of sound. With `pairs/other_depth.mp4`, the question before re-encoding: "Cancel", then "Export anyway". "Pictures" with 3 marked frames. | Each warning can be read to its end, and each export is saved. | Passed. 24 Dec, `876cc1f`. 120 frames in both lossless files, as the sheet had said, and 130 in both frame-exact ones |
| L14 | While exporting | Cancel one export in the app and one in the notification. Leave the app during another and come back. Then "View" and "OK". Before the first one, run `adb shell pm revoke app.avidmuxport android.permission.POST_NOTIFICATIONS` and open the app again: refuse the question at that export, revoke again, and allow it. | Both exports are saved, whatever the answer. Cancelled exports leave no file. The one that ran in the background is saved. | Passed. 24 Dec, `876cc1f`. Saved after refusing and after allowing. The export in the background was a video of one hour and ran for 4 min 12 s. Both cancelled ones left no file and no notification |
| L15 | Projects | "Save project", "Save project as...", open it again. Move its video to another folder and open it once more: "Do not open", then "Choose file". | The edit is the same as when it was saved. | Passed. 24 Dec, saved with `876cc1f`, all the rest with `82a2634`. The phone was turned while choosing the file |
| L16 | About and licenses | Scroll to the end, open one license and one link. Diagnostic log: "Share", "Clear". Go back with "Back" and with the gesture. | The last line of the license can be read. | Passed. 24 Dec, `82a2634`. The GPL 3.0 was read to its last line. "Share" opened Android's list of apps, nothing was sent |

### Which row shows which part of the screen

Every composable in `app/src/main` is in the first column. Compared with the code of commit `82a2634` on 24 December 2026:

```bash
REPORT=docs/phase-3-checks.md    # the report of the current phase
in_code() { grep -rhA2 '^@Composable' app/src/main --include=*.kt | sed -nE 's/.*fun (<[^>]*> )?([A-Za-z]+\.)?([A-Z][A-Za-z]+)\(.*/\3/p' | sort -u; }
in_table() { sed -n '/^### Which row shows/,/^## /p' $REPORT | grep '^|' | cut -d'|' -f2 | grep -oE '`[A-Z][A-Za-z]+`' | tr -d '`' | sort -u; }
echo "code $(in_code | wc -l), table $(in_table | wc -l)"; diff <(in_code) <(in_table) && echo "same names"
```

```text
code 50, table 50
same names
```

The command is that of [phase-check.md](phase-check.md#the-landscape-list). Menus, chips and buttons inside a composable were found by
reading the code. The comparison found two things without a row, which were added: the
question about notifications (L14) and "Measure again" (L11).

| Code | Kind | Row |
|---|---|---|
| `EditorScreen`, `Controls`, `TopBar` | The main screen, its two layouts, the bar on top | L1 to L15 |
| `OpenButton` | Menu: from gallery, from files | L1 |
| `Welcome`, with "Your last edit was not saved" and "Recent" | Start screen, with a card and a list | L1 |
| `ReceivedQuestion` | Dialog | L2 |
| `Opening`, `Notice` | Progress, message | L3 |
| `Preview` | Picture | L4 |
| `TimelineView`, `Overview`, `Editing` | Timeline, overview, buttons for moving | L5 |
| `GoToButton`, `TypingDialog`, `TimeEntry`, "Looking for a black frame…" | Menu, two dialogs | L6 |
| `EditButtons`, `IconAction` | Buttons and the menu "More" | L7 |
| `AddButton` | Menu | L8 |
| `SaveFrameButton`, `Question` | Menu, dialog | L9; `Question` also L13 |
| `SoundSheet`, `TrackCard`, `FileButtons` | Sheet, menu of a track, the buttons "Audio" and "Export…" | L10, L13 |
| `TrackSettings`, `Setting`, `NumberSetting`, `Picker`, `TypingDialog`, `LanguageEntry`, `MappingDialog`, "Looking for the highest peak…" | Settings with their menus, three dialogs | L11 |
| `SaveSoundSheet` | Dialog | L12 |
| `ExportSheet`, `OptionsSheet`, `CopyChoice`, `MovedCutRow`, `ReencodeChoice`, `Choice`, `SoundPlanText` | Sheet and its parts | L13 |
| `ExportStatus`, `AskForNotifications` | Progress and result, Android's question | L14 |
| `SaveProjectButton`, `LocateQuestion` | Menu, dialog | L15 |
| `AboutScreen`, `Components`, `LicenseText`, `LogText` | Screen with three views | L16 |
| `Sheet`, `Chips`, `Small`, `Warning`, `AppTheme` | Frame of the sheets, choices, text styles, colors | Every row that uses them |

Not shown by any row: "Export failed", as it cannot be caused on purpose. It is the same `Notice` as in L3.

## By hand, on the phone

The clips are in `testclips/out`. Copy the ones named here to the phone's `Download` folder. They show their frame number and beep
at the start of every second, which is at frames 0, 25, 50 and so on. Write the date, the commit and, if another app is used, its
name and version beside each result.

| Check | Steps | Passes if | Result |
|---|---|---|---|
| Sound and picture together | Make `flash.mp4` and `flash.mp3` with the commands below and open `flash.mp4`. Delete 4.4 s to 6.4 s (frames 110 to 159). Then do this four times: play from the start over the cut; go to three places, one just before the cut, and play from each. 1. Track 1. 2. Track 2, "Move by" -300 ms. 3. Track 3, "Move by" +450 ms. 4. Add `flash.mp3` and choose "Hear this" on it. | All four times, each beep starts together with its white flash, and no difference can be noticed, also after the cut. To know what a difference looks like, play tracks 2 and 3 once without "Move by": there, flash and beep are clearly apart. If in doubt, film it at 120 pictures a second or more: at most 50 ms, which is 6 pictures at 120. | Passed. 24 Dec, again on `1bd4b2f` after bug 18 was fixed, as on `82a2634` before, the user's answer in all four rounds: always together, over the cut and from three other places. The example without "Move by" was track 2, and the user saw that flash and beep were apart there |
| Very short sound (bug 18) | Open `flash.mp4`. Mark frames 125 to 128 and choose "Keep only the marked part". Play it 10 times, once a second, then 10 times with 6 seconds between. | 10 beeps are heard each time. | Passed. 24 Dec, `1bd4b2f`. The user heard 10 of 10, all clear, in both parts |
| Language dialog with the keyboard | Audio sheet, "Language". Type `ger`, choose German. Do it in portrait and in landscape. | The search field, "Cancel" and at least one language are visible above the keyboard, the list scrolls to its end, and the track then shows German. | Passed. 24 Dec, portrait on `82a2634`, landscape on `876cc1f`, after which the dialog did not change |
| Sheets in portrait and landscape | Open `sounds/languages.mkv`. In each direction, open the audio sheet, the language dialog, "Choose each channel", "Save track … as audio file" and the export sheet. Turn the phone while each one is open. | Every control can be reached, by scrolling if needed. No text or button is cut off or covered. Turning closes nothing and loses no setting. | Passed. 24 Dec, `82a2634` |
| Project with a moved file | Open `h264_bf.mp4`, add `sounds/beep.mp3`, save the project, close the app. Move `beep.mp3` to another folder with a file manager. Open the project. | The app names `beep.mp3` and asks to locate it. After that, the track is back with its settings, and its 3000 Hz beeps can be heard. | Passed. 24 Dec, `82a2634`. The app asked for `beep.mp3`, refused `flash.mp3` with the reason, and took the moved file. The track was mono again, as saved. The user heard the low beeps of the video on track 1 and the high ones of the file on track 2. On `1bd4b2f` the app asked for `flash.mp3` in the same way, and the user heard it in "Sound and picture together" |
| AC3 in another app | Open `flash.mp4` (commands below), remove tracks 2 and 3, set the format of track 1 to AC3, export as MP4. Play the file in an app with an AC3 decoder of its own, such as VLC. | The app shows picture and sound from start to end without an error, and each beep starts together with its white flash. If this phone cannot decode AC3, AvidmuxPort warned before the export. | Passed. 24 Dec, `82a2634`, MX Player Pro 1.93.4. The user: beeps 1 to 19 together with their flashes, no error, but beep 0 was not heard. The file has it, at 0.0 ms and as loud as the others. MX Player leaves out the first beep of the original `flash.mp4` too, so the export is not the cause. This phone can decode AC3, so there was no warning |
| Turned video with cuts | Open `rot90.mp4`. Delete the frames that show the numbers 40 to 59 and 90 to 99. Export it lossless, moving the cuts if the app asks, and then frame-exact. Open both results in AvidmuxPort and step over each cut. | Both results are turned the same way as the original. In the frame-exact one, 39 is followed by 60 and 89 by 100. In the lossless one, the numbers jump where the export sheet said. | Passed. 24 Dec, `82a2634`. Frame-exact: 39 is followed by 60, 89 by 100. Lossless: 29 by 60, 89 by 90, as the export sheet had said that two cuts move and one of them disappears. Both are turned like the original |
| Edit kept when Android stops the app (Phase 2) | Open `h264_bf.mp4`, delete frames 40 to 59, press Home. Run `adb shell am kill app.avidmuxport`, and make sure that `adb shell pidof app.avidmuxport` prints nothing. Open the app from the recent apps. | The edit is back without a question, with the same length and frame number. | Passed. 24 Dec, `82a2634`. `pidof` printed nothing after `am kill`. Then again 5.2 s long, at frame 40, without a question |
| Shared video in a project (Phase 2) | Copy `h264_bf.mp4` to a name that AvidmuxPort never opened, as it keeps the right to read a file that was once chosen in it. Share it to AvidmuxPort from an app that lends files only for a while, such as a file manager, mail or chat app. Write down which. Save the project. | The app says when saving that the video may have to be located again. | Passed. 24 Dec, `82a2634`. Shared from Android's app "Files" (`com.google.android.documentsui`). The message names the video and says that it may have to be located later |
| Log without names (Phase 2) | Open and export `h264_bf.mp4`. Information button, diagnostic log, "Share", and read the text. | The export is in the log. No name of a file or folder is. | Passed. 24 Dec, `82a2634`. All 310 lines were read: the exports are in it, no name of a file or folder is |

The clips for "Sound and picture together", 20 seconds long. The picture flashes white for 4 frames at each full second. The beeps of track 1
and of `flash.mp3` start with the flash, those of track 2 are 300 ms late, and those of track 3 are 450 ms early. The frame number of the other
clips changes too fast to judge this by eye.

```bash
beep() { echo "aevalsrc='0.5*sin(2*PI*$1*t)*lt(mod(t+1-$2,1),0.15)':s=48000:d=20"; }   # pitch, seconds after each flash
ffmpeg -y -f lavfi -i "color=0x202020:s=1280x720:r=25:d=20" -f lavfi -i "$(beep 1000 0)" -f lavfi -i "$(beep 1000 0.3)" \
    -f lavfi -i "$(beep 1000 0.55)" -map 0 -map 1 -map 2 -map 3 -c:v libx264 -pix_fmt yuv420p -g 25 -c:a aac -b:a 128k \
    -vf "drawbox=c=white:t=fill:enable='lt(mod(n,25),4)',drawtext=fontsize=300:x=(w-tw)/2:y=(h-th)/2:fontcolor=red:text='%{eif\:floor(n/25)\:d}'" flash.mp4
ffmpeg -y -f lavfi -i "$(beep 2000 0)" -c:a libmp3lame flash.mp3
```

### The checks by hand of Phase 2

None of the results in [phase-2-checks.md](phase-2-checks.md) is carried over, because Phase 3 changed the app and its libraries since. Each
check is done again, once:

| Check in Phase 2 | Now | Why that shows it |
|---|---|---|
| Typing a time | L6 | The time is typed with the phone's keyboard, and the timeline goes there |
| `am crash` and start again | L1 | The same command. "Continue" brings the edit back, "Discard" does not |
| `am kill` and return | "Edit kept when Android stops the app" | The same steps |
| Note when saving a shared video | "Shared video in a project" | The same steps |
| "Open with", Share, Share several | L2, `ReceiveTest` (P) | L2 hands over a video from another app. `ReceiveTest` sends what Share and Share several send |
| Background export, nothing half-finished left | L14, `ExportTest` (P) | L14 leaves the app during an export and cancels in both places |
| Log without names, shared only by the user | "Log without names", L16 | The text is read, and "Share" is tapped |
| APK: no network, arm64 only, 16 KB pages | Final round, "The APK" | Phase 3 added libraries, so the new APK is checked |

A row of the landscape list is enough for these, as they do not depend on how the phone is held.

## Final round: passed

This table is filled in by one full loop of the [phase check](phase-check.md) without code changes. The phase is done only when no
row says "Open". Results of earlier runs, such as those on the desktop below, do not count here.

| | |
|---|---|
| Date and commit | 24 December 2026, `1bd4b2f`. An earlier loop on `82a2634` that morning passed too, but then the user found bug 18 |
| Phone, Android version | The test phone, Android 17, over Wi-Fi |
| Desktop FFmpeg (`libavcodec`) | 63.24.100 (FFmpeg 9.1) |
| `git status --short` before the loop | ` M ROADMAP.md`, ` M docs/design-decisions.md`, a plan by the user for later phases, and ` M docs/phase-3-checks.md`, this report. No code |
| Clips: `make.py --check`, and those on the phone the same, both from `phone_tests.py` | 103 clips, 0 problems. On the phone 103 for the engine and 9 for the app, 0 not as on this computer |
| Engine library for the desktop: when built, from which commit | 24 December 2026, by `run.sh library` at 9:38. The engine is the same as in `82a2634`: since then only the player of the app changed |
| FFmpeg for the phone not older than its build script and patches | Not older, says `phone_tests.py`. FFmpeg 9.1, dav1d 1.5.5, Opus 1.6.1, LAME 4.1, NDK 30.0.16248370. See the limit below |
| Commit and hashes of the app and test apps that `phone_tests.py` built and found on the phone | `1bd4b2f350cb08abcac8f7cc7b3174c141ecd3a6`, uncommitted except documents: nothing. The SHA-256 of all three is below this table |

```text
app.avidmuxport:             aa4dfa150fd66b8e701618c181fb835de4e7b14a3f2bfdc389931d90d5e36d43 on the phone
app.avidmuxport.test:        33b2b7773dcdc296ad5ad0bf065db1082325bc50353d5e186fd14fc5c1f7a80f on the phone
app.avidmuxport.engine.test: bb3073c67743dbf2474832b8abb19f7eb89abaeb38d43dc92e4515b245fe4a03 on the phone
```

"Expected" is the number of tests in the code on 24 December 2026, commit `1bd4b2f`. Count again if tests were added.

| Suite, with the command in [README.md](../../README.md) | Expected | Passed | Failed | Skipped | Not applicable |
|---|---|---|---|---|---|
| `run.sh index_test` | 55 clips | 55 | 0 | 0 | 0 |
| `run.sh copy_test` | 55 clips | 55 | 0 | 0 | 0 |
| `run.sh grab_test` | 55 clips | 55 | 0 | 0 | 0 |
| `run.sh reencode_test` | 55 clips | 55 | 0 | 0 | 0 |
| `run.sh join_test` | 55 clips, 8 of them not applicable | 47 | 0 | 0 | 8 |
| `run.sh pair_test` | 26 clips, 2 of them not applicable | 24 | 0 | 0 | 2 |
| `run.sh black_test` | 3 clips | 3 | 0 | 0 | 0 |
| `run.sh sound_test` | 14 tests | 14 | 0 | 0 | 0 |
| `:engine:testDebugUnitTest` | 52 | 52 | 0 | 0 | 0 |
| `:app:testDebugUnitTest` | 60 | 60 | 0 | 0 | 0 |
| Engine on the phone, without `SmartCutTest`: `BlackFramesTest` 1, `CopyTest` 3, `GrabTest` 4, `IndexTest` 4, `JoinTest` 7, `ManyCutsTest` 5, `ReencodeTest` 7, `SoundTracksTest` 14, `VersionTest` 1 | 46 | 46 | 0 | 0 | 0 |
| App on the phone: `ExportTest` 10, `PlayTest` 5, `ReceiveTest` 3, `ReopenTest` 2 | 20 | 20 | 0 | 0 | 0 |

| Other results | Result |
|---|---|
| `phone_tests.py` ends with `ALL PASSED` and exit code 0 | Yes, 24 December 2026, 9:41 to 9:57 |
| Engine tests in the code, found by the runner, expected to run, ran: 51, 51, 46, 46 | 51, 51, 46, 46, and 46 passed. 0 problems |
| App tests in the code, found by the runner, expected to run, ran: 20, 20, 20, 20 | 20, 20, 20, 20, and 20 passed. 0 problems |
| First run of `phone_tests.py` on a real phone. Until now it has only had simulated output | Done on 24 December 2026. It first stopped at the clips of the app, as `push.sh` leaves out their folder. After `58bd0ee` it ended with `ALL PASSED`, also at both full loops |
| Checks by hand, the table above: 10 | 10 passed. The two that play the edit were done with the app of `1bd4b2f`, the same SHA-256. What the others depend on has not changed since `82a2634` |
| The APK: no `INTERNET` permission, only `arm64-v8a`, every library aligned to 16 KB | Passed. `versionName` 0.3.0, 8 libraries, each with `LOAD` segments aligned to 0x4000, and `zipalign -c -P 16 4` finds all of them in the right place. `ACCESS_NETWORK_STATE` comes from Media3 and gives no access to the network |
| Landscape list: 16 rows | 16 passed. L4 and "Hear this" of L10 are from `1bd4b2f`. L1 to L3, L5 and L7 to L9 are from `58bd0ee`: since then only the dialogs for typing, the handle of the sheets above a keyboard, the text of the sample rate and the start of the sound changed |
| Filtered out as an experiment, decides nothing: `SmartCutTest` (P), 5 tests, and `smart_test` | Not run in this loop: `withoutBFrames`, `withBFrames`, `fromMkv`, `withTaggedColors`, `withoutSound`, and `smart_test`. [smart-cut.md](../smart-cut.md) has the earlier results |
| Conflicts between documents | None open. The Phase 1 brief includes the frame at the end marker, and the user expected it as in Avidemux, which leaves it out (19 in [BUGS.md](../../BUGS.md)). The user decided on 24 December 2026: today's rule stays in this version, and Phase 4, Part A changes it |
| Open bugs | None |

### What is known about the phone's FFmpeg

`phone_tests.py` compares file times: the libraries are newer than `build.sh` and its patch. **Limit:** this does not prove which
script and patch made them. A script or patch whose time was set back would not be noticed. Other evidence, read from the six
libraries on 23 December 2026, for `build.sh` and the patch as in commit `1a25454`:

- each has the configure line of FFmpeg inside, with the same options and lists of formats, codecs, parsers and filters as `build.sh`;
- `libavcodec.so` has the messages about "stride" and "slice height" that only the patch adds.

This holds only for these files:

| Library | SHA-256 |
|---|---|
| `libavcodec.so` | `bfac0100f8a430c0d19a65a77f981e2783e8ab6f9f582701f4d984a7b15994b3` |
| `libavfilter.so` | `029fcda48f0e4655e67585bd35e19fa9d27356990b5114add2df1d827c57d789` |
| `libavformat.so` | `0737f4e55b190bb2d292c8c6d6262fa35342c4eed02a2eba220e9ed15f501380` |
| `libavutil.so` | `db0ee6717de156d76c042838220596494700ee8d3e4d3d831b55db832fb74326` |
| `libswresample.so` | `68b022039e117797385f77d128d9f141ac2c74fba85bf321612f3a98ca626781` |
| `libswscale.so` | `74cae312410a75149cdd71c0902db8f2b3e0d0f5b1aaf7cc6b4be5f869a03c3f` |

## What "Not applicable" leaves out

| Clips | Not checked with them | Covered by |
|---|---|---|
| `join_test`: `rot90.mp4` | Edits with many cuts of a turned video, as the test cannot read a turned barcode | One cut: `copy_test`, `reencode_test`, `CopyTest`, `ReencodeTest` (P). **Many cuts: no test,** so by hand, "Turned video with cuts" |
| `join_test`: the 7 clips `size_*` | Edits with many cuts in other picture sizes | Each size with one cut: `copy_test`, `reencode_test`, `CopyTest`, `ReencodeTest` (P). Many cuts do not depend on the size: the 47 other clips of `join_test` |
| `pair_test`: `h264_first.mp4`, `hevc_first.mp4` | Nothing. They are the other half of every pair | The 24 other clips of `pair_test` |

## Fixed bugs

[BUGS_FIXED.md](../../BUGS_FIXED.md) names the test for each bug. All of those tests are in the suites of the final round. Four bugs also
need a check by hand: 11 b, turning while a file is chosen (row L8), 12, the keyboard over the language dialog (table "By hand"), 16, the
keyboard in landscape (rows L6 and L11), and 18, very short sound (table "By hand").

## The first run on the phone (23 December 2026)

The test phone, Android 17, over Wi-Fi. **None of this counts for the final round:** the code changed during the run, and
`phone_tests.py` did not exist yet. It says what to expect.

| Tests | Code | Passed | Failed |
|---|---|---|---|
| Engine, all 51, with the experiment | `802f624` | 48 | 3: `SoundTracksTest.everyOfferedKindOfSound`, `manyShiftedSegmentsWithThePictureReencoded`, `soundFiles` |
| Engine, only those 3, `addedFilesRunOnAcrossCuts` and `whatThisPhoneReadsOfTheOthers` | The fixes of bugs 8 to 10, before they were committed as `ff4c170`. Only `soundFiles` and `addedFilesRunOnAcrossCuts` ran with the fix of bug 10 | 5 | 0 |
| App, all 19 | The same | 19 | 0 |
| Both again, on `d9525ae` | `d9525ae` | **No result:** the run was stopped at its start | |

The 3 failures were bugs 8, 9 and 10, and a wrong expectation in the test `manyShiftedSegmentsWithThePictureReencoded`: with two
videos, all sound is converted, so it now expects at most 5 ms there. One video with copied sound was added to it.

- **Sync,** 24 parts from two videos with shifts of 0, +300 and -450 ms: at most 11 ms for copied sound, 0.0 ms for converted sound,
  and at most 32 ms after the phone's own decoder.
- **Containers:** Android reads Opus and FLAC from MP4, also with 6 channels. It finds no PCM in MP4 and no AC3 in MKV, and cannot open
  `.ac3` and `.eac3` files. The user decided on 23 December 2026 to keep these files, with a warning before saving.

By hand, on the code of bugs 11 to 13 (`d9525ae`) unless noted. The steps were not yet those of the tables above:

| Check | Result |
|---|---|
| Sound and picture together | **The user's answer: yes,** the beep and the flash come together, while playing, across a cut and after seeking. With a clip made for it, a white flash and a beep in every second, as the frame number changes too fast to judge by eye. Not done with a shifted track or an added file |
| Language dialog with the keyboard | Passed in portrait and landscape, also when turned while typing |
| Project with a moved file | Passed. Moved to another folder, Android itself still finds the file, so the app does not ask. As a copy with another name and the original deleted, the app asks for `beep.mp3`, refuses `insert.mp4` with the reason, and takes the copy |
| AC3 in another app | Before bugs 11 to 13 were fixed: MX Player Pro played a lossless MP4 with AC3. Not judged by ear |
| Seen in landscape, not each with all steps of its row | Main screen, "Go to…" and its time field, "Add video", "Save frame", "More", audio sheet, settings, normalizing, channel dialog, "Save as audio file", export sheet, "Save project", the question for a missing file, "About and licenses" |

## Results on the desktop (23 December 2026, version 0.3.0)

Run after bugs 8 to 13 were fixed, on commit `73420fc` with uncommitted changes to the test tools, two desktop tests, `ReencodeTest`
and documents. The app and the engine were as in that commit. All clips were made again first. Desktop FFmpeg 9.1
(libavcodec 63.24.100). The commands are those of "Test" in [README.md](../../README.md).

All desktop tests were run again later that day on commit `ea5ab00`, with uncommitted changes to `run.sh`, `Host.kt` and documents, and gave
the same counts. A third run gave them once more, after `run.sh` was made to fail
on double and unexpected results. Its inputs and counts:

| Input | |
|---|---|
| Commit | `a115f79` |
| `git status --short` | ` M engine/src/hostTest/run.sh`, `?? testclips/phone_tests.py` |
| `make.py --check` | 103 clips, 0 problems |
| Engine library | Built again at 9:44, just before the tests of `app/` |
| Apps on a phone | None. No phone was connected |

None of the three runs counts for the final round, as each had uncommitted changes to the test tools.

| Command | Expected | Passed | Failed | Not applicable | Without a result |
|---|---|---|---|---|---|
| `engine/src/hostTest/run.sh index_test` | 55 | 55 | 0 | 0 | 0 |
| `engine/src/hostTest/run.sh copy_test` | 55 | 55 | 0 | 0 | 0 |
| `engine/src/hostTest/run.sh grab_test` | 55 | 55 | 0 | 0 | 0 |
| `engine/src/hostTest/run.sh reencode_test` | 55 | 55 | 0 | 0 | 0 |
| `engine/src/hostTest/run.sh join_test` | 55 | 47 | 0 | 8 | 0 |
| `engine/src/hostTest/run.sh pair_test` | 26 | 24 | 0 | 2 | 0 |
| `engine/src/hostTest/run.sh black_test` | 3 | 3 | 0 | 0 | 0 |
| `engine/src/hostTest/run.sh sound_test` | 13 | 13 | 0 | 0 | 0 |
| **Clip checks,** the seven tests above without `sound_test` | 304 | 294 | 0 | 10 | 0 |
| **Sound tests** | 13 | 13 | 0 | 0 | 0 |

| Command | Tests | Passed | Failed | Errors | Skipped |
|---|---|---|---|---|---|
| `./gradlew :engine:testDebugUnitTest --rerun` | 52 | 52 | 0 | 0 | 0 |
| `./gradlew :app:testDebugUnitTest --rerun -PrequireHostTests` | 53 | 53 | 0 | 0 | 0 |

The two Gradle commands were given as one, with `--parallel`.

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
