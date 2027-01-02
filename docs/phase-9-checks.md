# Checks of Phase 9

The criteria are in `BUILD_PROMPT.md`, the decisions and numbers in [design-decisions.md](design-decisions.md), section 10.

**Status:** noise removal is built and tested on the desktop. No phone has shown it yet. The other two capabilities are not started.

## Desktop tests

| What | Where |
|---|---|
| Less noise, the same voice, length and time at three sample rates, the mix, seeking | `sound_test noises` |
| Saved in projects of version 7, wrong values refused, never copied | `ProjectTest`, `SoundTest` |
| Older projects open as before | `OldProjectsTest` |
| The screen, measuring the peak again, an export, undo | `SoundScreenTest` |

**Result, 2 January 2027:** all 532 unit tests pass, lint has 0 errors, and both apps build with the new FFmpeg. 22 of the 23 engine test programs
pass. `smart_test`, an experiment outside the product, fails with the same output as before this phase.

## To check on the test phone

Back up the app's data first (`AGENTS.md`).

1. Noisy speech, "Remove noise" at 100, 50 and 0 while it plays: no gaps in the sound, and the change can be heard. Also in landscape.
2. An export of it: the same sound as in the preview, in time with the picture, and the same length.
3. Time: ten minutes of stereo with and without it (`SoundTracksTest#noiseRemoval`). The budget is 0.1 s more for each second.
4. Undo, redo, save, close and open the project; collect it and open the collected one.
5. An edit without it still exports as a copy.
