# Task: Phase 7, batch work and larger projects

Until now, one export runs at a time and is lost if the app stops. After this phase, video and sound exports wait in a queue that
survives crashes, restarts and Android's time limits. Settings and cut structures can be saved and applied to many videos, and a
project can be collected into a folder, versioned, and given a saved intro, outro and watermark.

Build only what this file asks for. Earlier briefs are in git history: Phase 6 is `git show c7edd92:BUILD_PROMPT.md`.
The user gave the implementing agents full technical freedom (28 December 2026): decide, measure, write the reason in
`docs/design-decisions.md`, and go on. Ask only for what is public, permanent or needs the user's hands.

## Rules that must not change

| Subject | Rule |
|---|---|
| Copying | An edit without effects, transitions, layers or mixed sound exports exactly as before, also losslessly. A queued export gives the same file as the same export in 0.6.0 |
| Undo and projects | Each change is one undo step. Projects of all earlier versions open unchanged. A new project version only if the project format gets something new |
| Originals | Never changed, never moved. Collecting copies |
| Outputs | Nothing is ever overwritten, lost or exported twice. Nothing half-finished stays visible |
| Screen | Everything works in portrait and landscape, also when turned in the middle |
| Speed | Editing and exporting are as fast as before |
| Memory | Does not grow with the length of the video or the length of the queue |
| Privacy | No network access. No new permission beyond what the queue needs, and none is asked for before it is needed |
| License | GPL-3.0-or-later. A new library needs a license check, `NOTICE.md`, the license screen and `docs/basic-version.md` |

All earlier tests still pass after each milestone. Change a test only if this file changes its rule, and say so in the commit.

## Decided for all milestones

- **A queued job is a saved project** (the edit, with its marked part and export choices) plus how to export it: lossless or re-encode,
  or one audio track. The queue opens the files itself. So a job does not depend on the screen, and it is the same after a restart.
- **One function builds the engine's `Edit` from a draft,** for the export sheet, the queue and the pre-flight check.
- **Every video and sound export goes through the queue.** With an empty queue it starts at once, as before. Pictures, moving
  images and contact sheets stay outside it and can run while the queue works.
- **One job runs at a time.** A job that waits (for its file, for space, for the foreground) does not hold up the others.
- **The queue is one JSON file** with a version number, written atomically before the next step happens.
- **Android never restarts the queue by itself.** It goes on when the user opens the app, and the app says so.
- **A strike** is an interruption that the app may have caused: a crash, a kill for memory or resources, or a cause that cannot be
  told. A restart of the phone, an update of the app, a stop by the user, a time limit, heat and a low battery are none.
  Two strikes: the job has failed, with the reason, until "Try again".
- **Android's permission to read a file** is taken when a file is added. The queue releases only permissions that it took itself
  for files that nothing else has opened or refers to.

## Milestones

Each one ends with passing tests and a commit. The letters say which roadmap part it belongs to.

**1. The queue's memory (B).** The job, its states and the file they are kept in. Recovery after the process ended, with the cause
from `ApplicationExitInfo` (Android 11+), the phone's boot count and the app's update time. Hooks that stop the process at each
lifecycle step, in debug builds only.
*Done when* unit tests cover every row of the roadmap's table, the two-strike rule, "Try again", and a death at each step.

**2. The queue at work (B).** Exports run from the queue, in the foreground service. Steps: running with the hidden output recorded,
output complete and flushed, published, finished. Recovery ends before the cleanup of orphan files and before any new export.
Free space checked before each job; a missing or changed file waits, with a way to choose it again. File permissions as above.
*Done when* tests with a made-up engine and storage lose and duplicate no output at any step, and real exports on the desktop
build give the same files as before.

**3. Limits of Android and of the phone (B).** Android 15+ time limit: stop within the grace window, keep the job first in the
queue, notify, go on in the foreground; a job that used a whole window alone needs the foreground. A switch for pausing on heat
(thermal status) and low battery, without strikes.
*Done when* tests cover each, with no strike.

**4. The queue screen (B).** All jobs with state, progress and reason; cancel, remove, try again, choose the file, start again after a
pause; the switch for heat and battery. Exporting more while one job runs.
*Done when* screen tests cover both orientations.

**5. Presets and names (A).** Export presets: container, lossless or re-encode and its settings, output size, rate and colors, turn,
mirroring, grade, denoise, sharpen, deinterlacing, and audio processing. No times, paths of the user, positions or track numbers.
Name patterns with `{name}`, `{date}` and `{index}`. A preset is checked against the video and the phone before it is queued.
*Done when* a preset saved from one video applies to another with a different size and frame rate, and what cannot be done is said.

**6. Templates and batches (A).** A template is the cut structure of an edit of one video in time order: times counted from the start or
the end, chosen per cut. Cuts land on the first frame at or after the time. Edits with several videos, layers or added sound are
refused with the reason. A batch: videos, template and/or preset, name pattern, a list of every video with its length, moved cuts
and problems, then "Add to queue". A video that is too short or whose cuts would overlap is left out, with the reason.
*Done when* one template runs over videos of mixed frame rates and lengths, leaving out a too short one.

**7. Project versions (C).** A snapshot of the edit with its time, when a project is saved and while the edit changes (not more than
one in five minutes). A bounded number, chosen and documented. Opening one makes a new, unsaved project; no media is copied.
*Done when* tests show the bound, and that an opened version is the edit as it was.

**8. Intro, outro and watermark (C).** Kept once in the app's own storage; one tap adds them. The watermark is a layer that fits any
size and shape. Intro and outro follow the lossless join rules and say so if they force a re-encode. A batch can add them too.
*Done when* tests cover landscape and portrait videos, and undo removes each in one step.

**9. Collect a project (C).** Choose a folder; free space is checked; videos, sounds, pictures and the app's own files that the edit
uses are copied, with the project. "Open collected project" picks that folder once and finds every file by name, size and duration.
*Done when* a project with two videos, added sound and an image opens after the app's data is cleared and exports the same.

**10. Papers.** README, `NOTICE.md`, `docs/basic-version.md`, `docs/design-decisions.md` with the budgets and measured numbers, and
`docs/phase-7-checks.md` match the code.

**11. All together.** The whole test run on the desktop and the test phone: a queue of 5 or more jobs, one with a missing file, through a
death at each step, low space, force stops and shortened time limits, with nothing lost or doubled and correct strike counts.
Version 0.7.0, both APKs. Then ask the user about push, merge and release.

## Out of scope

Captions (Phase 8), AI functions (Phase 9), smart cut, scripting, accounts, ads and network access. Frame grabs, pictures, moving
images and contact sheets in the queue. Several jobs at once. The design check and the phase check stay stopped (the user,
27 December 2026).

## Definition of done

Report honestly: what works, what no phone has shown, and what is open. Nothing in the project names the user's phones by make,
model or chip. Bugs go to `BUGS.md` with the next free number. A function is not done because it compiles.
