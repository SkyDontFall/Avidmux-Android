# Checks of Phase 6

The requirements are those of the Phase 6 brief (`git show c7edd92:BUILD_PROMPT.md`). Tests marked (P) need a real phone; the others run on
the desktop. **Status: in work.** Milestone 10 completes this file, with the whole run on the desktop and on one phone.

Decisions and measured numbers are in [design-decisions.md](design-decisions.md), section 7 (decisions 61 to 79).

## Desktop tests by milestone

| Milestone | Tests |
|---|---|
| 1. Edit model | `TransitionTest` (1,800 random steps), `OldProjectsTest` (stored files of versions 1 to 4), `DraftTest`, `ProjectTest`, `LayersTest` |
| 2. Transitions and mixing in the engine | `transition_test`, `sound_test mixes`, `TransitionExportTest` |
| 3. Playing, measured | `TwoVideosTest` (P), `ReopenTest` (P); budgets in decision 69 |
| 4. Screens for Part A | `SlideshowTest`, `SoundScreenTest`, `TransitionExportTest` |
| 5. Layers in the engine | `layer_test`, `animation_test`, `LayersExportTest`, `sound_test layers` |
| 6. Playing layers | `PlaybackTest`, `PlayingEffectsTest` (P), `TwoVideosTest` (P) |
| 7. Screens for layers | `LayersScreenTest` |
| 8. Screens for movement and the sound tools | `SoundToolsScreenTest`, `SoundScreenTest` |

Run them as the README says: `engine/src/hostTest/run.sh layer_test` (and the other host tests by name), `./gradlew :engine:testDebugUnitTest`,
`./gradlew :app:testDebugUnitTest -PrequireHostTests`. Phone tests: `python testclips/phone_tests.py --only ClassName`.

## Phone checks still open

These were not run, or could not be run, on the test phone during Phase 6:

- **Milestone 6:** `PlayingEffectsTest`, `PlayTest` and `TwoVideosTest#fullHd`. They were not run after the phone was locked. `PlayingEffectsTest#playingShowsLayers` passed on the phone.
- **`LayersPhoneTest`:** never run. Its four clips (`golden/` and `size_1920x1080.mp4`) must be in the clip folder of the test app first; `testclips/push.sh` copies the clips.
- **Milestone 8, voice recording:** the delay correction and the permission prompt.
- **Milestone 8, lining up and beats:** with real recordings, not made-up sound.
- **Milestone 8, movement points:** dragging them by hand on the phone.
- **Sound and pictures not checked on a phone:** the sound of transitions and layers, the slideshow, and the image sequences. They were checked on the desktop only.
- **4K export with a transition:** on the phone, the decoder and the encoder do not start together, so such an export can fail to start with the phone's own
  decoder and encoder (decision 68).

## Known open problems

- Bug 38 in [BUGS.md](../BUGS.md): the search for black frames can find the wrong frame in a reversed part with several black frames.
- Projects that use transitions, layers, mixed sound or beats are saved as version 5. Version 0.5.0 cannot open them.
- `transitionTimes` of a transition must never change (decision 61).

## Last desktop run

On 28 December 2026, on `cdc9121` with the papers of milestone 9 (documents only), on the desktop:

- Lint: 0 errors in both modules (12 warnings and 1 hint in the app, 1 warning in the engine). Builds and unit tests of both modules pass: 394 tests, 0 failed.
- Host tests: `layer_test` 12 of 12, `animation_test` 124 of 124, `transition_test` 7 of 7.
- Not run in this step: `sound_test`, the other host tests, and the phone tests (see above).
