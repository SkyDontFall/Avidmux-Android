# Checks of Phase 8

The requirements are those of the brief (`BUILD_PROMPT.md` of this phase) and of `ROADMAP.md`. Decisions and measured numbers are in
[design-decisions.md](design-decisions.md), section 9.

**Status:** everything is built and tested on the desktop. The checks on the test phone are below; what is still open is named at the end.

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

## Results on the test phone, 31 December 2026

Android 16, shipping builds of both apps as copies with IDs and a key of their own. The user's app was not on the phone.

| Check | Result |
|---|---|
| 1. Without the add-on | The sheet says what is missing. After the add-on was installed and the user came back, the button is there. |
| 2. Known recordings | 613 s of English speech: 155 s, 4.3 % word errors, add-on 290 MB. All budgets of decision 94 are met. |
| 3. Killed | Force-stopped and crashed in the middle: the app says that the add-on stopped, the edit stays, and the next try works. `am kill` leaves it alone while it works. |
| 4. In the background | It goes on with another app in front, and the notification counts. **Open:** with the screen off. |
| 5. Cancel | From the screen, the add-on ends at once. **Open:** from the notification. |
| 6. Another key, protocol 2 to 2 | The app says what is wrong with each. |
| 7. Other languages | "Automatic" finds German. Word errors: German 29.6 %, Spanish (chosen) 13.1 %, see decision 94. |
| 8. Drawn into the picture | Right in the export. Playing says that it does not show subtitles in the picture, as since Phase 5. |
| 9. Little free memory | Not provoked. The crash of check 3 takes the same way through the app. |

**One fault found and fixed** (`8c6e60c`): captions drawn into the picture were also a track that is on at first, so a player showed them twice.

## Second round, 31 December 2026, after the audit fixes (`1b8fabb`)

On the desktop: 508 tests, 0 failed, lint 0 errors. On the test phone, with shipping copies: all tests of the engine (74 of 74) and of the
app (37 of 37), every step of `testclips/shipping_tests.py` in one run (35 of 35), and a transition test 10 times in a row (10 of 10).

| Check | Result |
|---|---|
| 2. Known recordings | 613 s of English speech: 111 s, 4.3 % word errors, add-on 285 MB. German 29.6 %, Spanish 13.1 %, as before. |
| 3. Force-stopped | The app says that the add-on stopped, as before. |
| 4. In the background, screen off | With another app in front it goes on. With the screen off the job ran to its end (124 s). **Open:** the track it made was not read. |
| 5. Cancel | From the screen and from the notification. |

Checks 1, 6 to 8 and `am kill` of check 3 were not repeated: `addon/` and `captions/` did not change since the first round.

The fixes of the last two code reviews, on the phone: a video handed over by another app replaces the open one; a second "collect into a folder"
is refused; an export into full storage fails, says so and can be tried again; "Earlier versions" lists a long edit; the searches (black
borders, follow, stabilize, black frames, scenes, silences) run to their end, with "Cancel" tried on stabilize; "Cancel" stops only the export
that is shown; a voice recording into full storage says why after "Stop" and keeps the part before.

**Open:**

- A batch must keep the permission for its videos while another export ends. It has desktop tests, but not this check by hand.
- Check 9, little free memory.
- The track made with the screen off (check 4).
- By hand: record a voice, line up two real recordings, drag a movement point, hear a transition, judge the new look and how smooth a large project is.

**Noticed:**

- While a voice is recorded into full storage, the screen still said that it records, until "Stop". **Fixed after these checks:** recording now
  stops by itself and says why. Checked on the desktop and on the test phone.
- After the app was force-stopped, a video that another app handed over must be chosen again. That is a rule of Android, and the app says so.

**Noticed, not changed:** if the add-on is installed while ReelSeam stays in front, for example in a split screen, the sheet shows it only after the user
leaves the app and comes back, or opens the sheet again.
