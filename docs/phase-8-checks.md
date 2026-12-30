# Checks of Phase 8

The requirements are those of the brief (`BUILD_PROMPT.md` of this phase) and of `ROADMAP.md`. Decisions and measured numbers are in
[design-decisions.md](design-decisions.md), section 9.

**Status:** everything is built and tested on the desktop. **Nothing of it has run on a phone yet.**

## Desktop tests

| What | Tests |
|---|---|
| The protocol, with the real code of both sides and real pipes: a job, cancel, busy, another key, other versions, an add-on that dies, hangs, fails or does not start | `AddOnTest` |
| The engine with its real model: words, times, silence, languages, cancel | `SpeechTest` in `captions` |
| From words to captions, cuts, speeds, texts changed by hand, texts drawn into the picture, projects | `CaptionsTest` in `engine`, `OldProjectsTest` |
| The screens, in both orientations, and every problem as the user sees it | `CaptionsTest` in `app` |
| Exports whose track has a text for each video, or one for the edit | `SubtitleTest`, `extras_test` |
| Both APKs: the same key, no internet, no speech engine in the app | `python tools/release.py sign --throwaway` |

Run them with `./gradlew :engine:testDebugUnitTest :app:testDebugUnitTest :captions:testDebugUnitTest -PrequireHostTests`.

## To check on the test phone

Back up the app's data first (`AGENTS.md`). Both apps need the same key: use `release.py sign --throwaway` copies only on a phone without the user's app.

1. Without the add-on: "Subtitles…" says what is missing. After installing it and coming back, the button is there.
2. A known recording (`jfk.wav` in a video, and ten minutes of speech): the words, the times within the budget, the time it takes, the memory
   of the add-on (`dumpsys meminfo app.reelseam.captions`). Compare with the budgets of decision 94.
3. `am force-stop app.reelseam.captions` and `am kill` in the middle: the app says it, the edit stays, and the next try works.
4. The app in the background and the screen off: the job goes on and its notification counts.
5. Cancel, from the screen and from the notification: the add-on stops within a second or two.
6. An add-on with another key, and one whose manifest says protocol 2 to 2: the app says which one to replace.
7. A language that is not English, and "Automatic".
8. Captions drawn into the picture, played and exported.
9. Little free memory: the add-on is closed first, and the app says so.
