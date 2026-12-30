# Checks of Phase 7

The requirements are those of the brief (`git show c44faa4:BUILD_PROMPT.md`). Decisions and measured numbers are in
[design-decisions.md](design-decisions.md), section 8.

**Status:** everything is built and tested on the desktop, and the checks 1 to 9 below passed on the test phone
(Android 16) on 30 December 2026. The by-hand checks of 0.6.0 (item 10) are still open.

## Desktop tests by milestone

| Milestone | Tests |
|---|---|
| 1. The queue's memory and recovery | `JobQueueTest` |
| 2 and 3. The queue at work, the limits of Android and the phone | `QueueTest` (real exports; a death at each of the four steps) |
| 4. The queue screen | `QueueScreenTest` (both orientations) |
| 5. Presets and names | `PresetTest`, `PresetScreenTest` |
| 6. Templates and batches | `TemplateTest`, `BatchScreenTest` |
| 7. Project versions | `VersionsTest` |
| 8. Intro, outro, watermark | `BrandingTest` (a wide and a high video) |
| 9. Collect a project | `CollectTest` |

Run them with `./gradlew :engine:testDebugUnitTest :app:testDebugUnitTest -PrequireHostTests`.

## To check on the test phone

Back up the app's data first (`AGENTS.md`).

1. A queue of five or more exports, one of them with a file that is then moved. All others finish; that one asks for it.
2. Force-stop the app twice while a job runs: the job goes on each time and is not marked as failed.
3. A death at each step, with a debug build: write `Running`, `Complete`, `Published` or `Done` into `files/die_at`.
   After the start, each output is there once.
4. Low space, with `files/free_bytes`.
5. Shorten the time limit of the background work (`device_config put activity_manager media_processing_fgs_timeout_duration`),
   twice: the job waits and is not marked as failed. With the app in front, it goes on.
6. Heat (`cmd thermalservice override-status 3`) and battery (`dumpsys battery set level 10`): the queue waits, and goes on after.
7. A collected project with two videos, added sound and a picture: clear the data of a **copy** of the app (never the user's),
   open the folder, export, and compare.
8. A template over videos of other frame rates from the gallery.
9. The budgets of decision 81.
10. The 0.6.0 release never ran on a phone: its checks are in `phase-6-checks.md`.

## Results on the test phone, 30 December 2026

The checks 1 to 9 ran in a copy of the app, by hand through `adb`. The user's app was not on the phone.

**Automatic tests.** All 74 engine tests passed. 35 of 36 app tests passed in the full run. The one that did not,
`TimelineSpeedTest`, missed its limit for opening by 2 ms and then passed three times out of three; opening took 432 to
545 ms with and without the small pictures, so it was timing noise. `shipping_tests.py` passed with the shipping APK.

**One fault found and fixed** (`9ce4a78`): after every export of a video that another app had shared, a warning stayed on
the screen over the Export button. It now shows only when the export has to wait in the queue.

| Check | Result |
|---|---|
| 1. A queue, one file moved | Six 4K exports. The fifth source was deleted while its export waited: the other five finished, that one asked for its file, and ran with the moved copy chosen. |
| 2. Force-stop twice | The export started again both times and made one file. |
| 3. Death at each step | `Running`, `Complete`, `Published`, `Done`: after the start, each export was done, with one file each. |
| 4. Low space | The export waited and said how much room it needs. "Try again" made one file. |
| 5. Time limit, 15 s, twice | It waited both times in the background and went on with the app in front. It was not marked as failed. |
| 6. Heat and low battery | It waited, said why, offered "Go on now", and went on by itself after. |
| 7. Collected project | After the copy's data was cleared, the folder opened. The export had the same 210 pictures and the same sound as the original's. The picture on top was there. |
| 8. Template, other frame rates | Videos of 24 and 60 frames per second: 5.000 s each, 120 and 300 pictures. A 2-second video was left out as too short, and the preview said so. |
| 9. Budgets | All four met, see decision 81. |

**Noticed, not changed:**

- The text of an export that waits for a file contains Android's own words (`java.io.FileNotFoundException` and the
  file's address). 0.6.0 words such errors the same way.
- A batch without re-encoding can keep what a short cut of the template removes, when the cut is not at a clean place:
  a 10-minute video stayed 10:00. The preview shows the length and says that a cut moves.
