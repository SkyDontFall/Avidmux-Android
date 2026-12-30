# Task: Phase 8, captions add-on and the add-on protocol

After this phase, a second app that the user installs if they want it writes down what is said in an edit. The main app sends it only
sound and gets words with times back. The captions can be corrected in a list, follow all cuts, and go into the result as a subtitle
track, into the picture, or into an SRT file. The way both apps talk is made once, for the add-ons of Phase 9 too.

Build only what this file asks for. Earlier briefs are in git history: Phase 7 is `git show 9566980:BUILD_PROMPT.md`.
The user gave the implementing agents full technical freedom (28 December 2026): decide, measure, write the reason in
`docs/design-decisions.md`, and go on. Ask only for what is public, permanent, costs money or needs the user's hands.

## Rules that must not change

| Subject | Rule |
|---|---|
| Main app | Complete without any add-on. It holds no speech engine and no model; a check of the finished APK proves it |
| Copying | Captions as a subtitle track never force re-encoding. Captions in the picture do, and the app says so |
| Undo and projects | Each change is one undo step. Projects of all earlier versions open unchanged. A project with captions opens the same without the add-on |
| Originals | Never changed |
| Screen | Everything works in portrait and landscape |
| Memory | Does not grow with the length of the sound, in either app |
| Privacy | No network access in either app. The add-on gets sound only: no pictures, no names, no paths. It keeps nothing |
| Trust | Only apps with the same signing key can talk to each other. Both sides check it |
| License | GPL-3.0-or-later. Engine and models need a license check, `NOTICE.md`, a license screen and `docs/basic-version.md` |

All earlier tests still pass after each milestone. Change a test only if this file changes its rule, and say so in the commit.

## Decided for all milestones

- **Three modules:** `:addon` is the protocol, used by both apps. `:captions` is the add-on, with the engine and the model. `:app` has the
  client.
- **An add-on is a bound service** with a small AIDL interface: start a job, cancel it, and a listener for progress and the end. What goes
  in and what comes out are two pipes, so nothing is limited by Binder and nothing has to fit in memory.
- **What an add-on can do is in its manifest:** the oldest and newest protocol it speaks, its capability, and what belongs to that (such as
  languages). The app knows from this, without starting it, whether to use it or which of the two apps to update.
- **Only the main app declares the signature permission.** In addition, each side compares the signing certificates itself.
- **One job at a time.** It ends when the app cancels, unbinds or dies. If the add-on dies, the app says so and the edit is as before.
- **Captions run like an export outside the queue:** the same progress, "Cancel" and notification, so they go on when the user leaves the app.
- **Captions are subtitles in the time of their video**, one text for each video in one track, so they follow cuts, speed and order.
  Captions of an added sound have the times of the edit, as that sound has.
- **They are normal SRT text.** Every SRT track in an edit can be corrected in the same list, also one that came from a file.

## Milestones

Each one ends with passing tests and a commit.

**1. Engine and model.** Compare engines and models from their official sources: size, memory, speed, word errors, times, languages, license.
Measure the best ones with known speech. The engine's core: sound in, words out, in pieces cut at pauses.
*Done when* the choice and its numbers are in `docs/design-decisions.md`, with budgets, and the core keeps them on the desktop.

**2. The protocol.** `:addon` with the interface, the names in the manifest, and the service that every add-on extends: checks the caller,
runs one job, reports progress, stops, and turns every error into a code and a text.
*Done when* tests cover a job, cancel, a second job at once, a wrong caller, an unknown protocol, and a broken pipe.

**3. The captions APK.** The service on top of the core, a screen that says what the app is and shows its licenses. No network, no other
permission. The model comes from a script that checks its hash; it is not in Git.
*Done when* a desktop test gives the service a known recording and gets words within the budgets, and the APK builds.

**4. The client.** Finds add-ons: none, ready, other signature, app too old, add-on too old. Runs a job with the edit's sound.
*Done when* tests show each state, and an add-on that dies, hangs up, sends rubbish or refuses, with the edit unchanged.

**5. Captions in an edit.** Words become captions of readable length, broken at cuts, and go to their videos. A subtitle track can hold a
text for each video, in projects (new version, with tests for all older ones) and exports. Times shown and saved are those of the edit.
*Done when* tests cut, move, speed up and join captioned videos, and the exported track and the SRT file have the right times.

**6. The screens.** In "Subtitles": make captions (track, language), and without the add-on what it is, its size and where to get it. The
list: go to a caption, change its text and times, remove, add; the next and previous one. Save as SRT. Draw into the picture, which follows
later corrections.
*Done when* screen tests cover both orientations, and undo takes back each step.

**7. Release tools and papers.** `tools/release.py` builds and signs both apps with one key and checks: same signature, no network
permission, no trace of the engine or a model in the main app. README, `NOTICE.md`, `docs/basic-version.md`, `docs/design-decisions.md` and
`docs/phase-8-checks.md` match the code.

**8. All together.** All desktop tests. On the test phone, when the user allows it: captions of a known recording within the budgets for
errors, times, memory and speed; no add-on; another protocol version; the add-on killed in the middle. Version 0.8.0, all APKs. Then ask
the user about push, merge and release.

## Out of scope

The other add-ons (Phase 9), translation, telling speakers apart, live captions, styles for captions beyond the size that Phase 5 has,
several models to choose from, and downloads by the app. The design check and the phase check stay stopped (the user, 27 December 2026).

## Definition of done

Report honestly: what works, what no phone has shown, and what is open. Nothing in the project names the user's phones by make,
model or chip. Bugs go to `BUGS.md` with the next free number. A function is not done because it compiles.
