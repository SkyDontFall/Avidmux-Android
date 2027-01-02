# Checks of Phase 9

The criteria are in `BUILD_PROMPT.md`, the decisions and numbers in [design-decisions.md](design-decisions.md), section 10.

**Status:** noise removal is built, and tested on the desktop and on the test phone. Nobody has listened to it on a phone yet. The other two capabilities are not started.

## Desktop tests

| What | Where |
|---|---|
| Less noise, the same voice, length and time at three sample rates, the mix, seeking | `sound_test noises` |
| Saved in projects of version 7, wrong values refused, never copied | `ProjectTest`, `SoundTest` |
| Older projects open as before | `OldProjectsTest` |
| The screen, measuring the peak again, an export, undo | `SoundScreenTest` |

**Result, 2 January 2027:** all 532 unit tests pass, lint has 0 errors, and both apps build with the new FFmpeg. 22 of the 23 engine test programs
pass. `smart_test`, an experiment outside the product, fails with the same output as before this phase.

## Checks on the test phone (Android 16, 2 January 2027)

All 75 engine tests and all 37 app tests passed, with the new FFmpeg. One engine test first lacked its clip and passed when run again. Then, in the
app, with 30 seconds of speech in noise:

| Check | Result |
|---|---|
| Noise and voice (`SoundTracksTest#noiseRemoval`) | Noise 35.1 dB quieter, voice 0.3 dB, the same length |
| Time for 640 s of stereo | 12.5 s with it, 1.2 s without: 0.02 s more for each second, the limit is 0.1 s |
| Playing at 100 % and 50 %, and in landscape | No gaps: Android's mixer counted 0 underruns. At 100 %, each full run was exactly 30 s |
| Export with it | Picture copied bit for bit, 30 s, not shifted, and the same sound as the filter on the desktop (43 dB above the difference, after AAC) |
| Export without it | Picture and sound copied |
| Undo, redo, collecting, opening the collected project, restart of the app | The value stays right each time |

**Still open:** listening to it on a phone. The speaker was at volume 0 during these checks. Opening the audio panel pauses playing, so the value cannot
be changed while it plays.
