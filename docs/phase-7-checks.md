# Checks of Phase 7

The requirements are those of the brief (`git show c44faa4:BUILD_PROMPT.md`). Decisions and measured numbers are in
[design-decisions.md](design-decisions.md), section 8.

**Status:** everything is built and tested on the desktop. **No phone has run any of it yet.**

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
