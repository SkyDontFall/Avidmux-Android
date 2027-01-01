# Checks of Phase 6

The requirements are those of the Phase 6 brief (`git show c7edd92:BUILD_PROMPT.md`). Tests marked (P) need a real phone; the others run on
the desktop. **Status:** milestones 1 to 10 are done. The checks by hand below are still open.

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

## Milestone 10: all together

The hardest case is `TwoVideosTest#hardest` (P): a crossfade, two videos at once, a masked and blended video layer over both, a
text that moves with easing, and music that gets quieter while someone speaks. On the test phone (Android 16), 28 December 2026:

| Requirement | Result |
|---|---|
| It plays smoothly (at most 2 % left out) | 2 of 271 pictures left out, 29.2 per second |
| The export shows what the still picture shows | at most 1.3 of 255 apart, over five frames |
| The sound of the export is within 20 ms of the mix | 0 samples off |
| The project gives the same edit back | equal, through the text of the project file. Opening it through the screen is tested on the desktop (`LayersScreenTest`) |

The whole run on the same phone, `python testclips/phone_tests.py` on `96d2ed9`: all passed, 74 tests of the engine and 36 of the
app (`SmartCutTest` is left out, as it is an experiment). It includes what was open before: `PlayingEffectsTest`, `PlayTest`,
`TwoVideosTest` and `LayersPhoneTest`. The first run found bug 39 (GIF layers on a phone), which is fixed.

`python testclips/shipping_tests.py` on the shipping APK of 0.6.0 (built from `62d7f96`, signed with a throwaway key): all
passed. One step waited for a message about image sequences that Phase 6 removed; the step now checks that no such message shows.

## Phone checks still open

These need a person with the phone, and were not done:

- **Milestone 8, voice recording:** the delay correction and the permission prompt.
- **Milestone 8, lining up and beats:** with real recordings, not made-up sound.
- **Milestone 8, movement points:** dragging them by hand on the phone.
- **Sound of playing:** the sound of transitions and layers while playing was not heard by a person. The sound of exports is tested.
- **Slideshow and image sequences** by hand. They were checked on the desktop, and one transition between photos plays on the phone.

Still open on 31 December 2026: no person did them with Phase 8 either ([phase-8-checks.md](phase-8-checks.md)).

## Known open problems

- **4K export with a transition** with the phone's decoder and the phone's encoder together does not start: too many codecs at once
  (decision 68). The other ways of exporting work.
- Projects that use transitions, layers, mixed sound or beats are saved as version 5. Version 0.5.0 cannot open a project that 0.6.0 saves, of any version, because the format name changed with the rename to ReelSeam. 0.6.0 opens the projects of older versions.
- `transitionTimes` of a transition must never change (decision 61).

## Last desktop run

On 28 December 2026, on the code of `c258e7f`; the later change is in the FFmpeg build for the phone only:

- Lint: 0 errors in both modules (12 warnings and 1 hint in the app, 1 warning in the engine). Builds and unit tests of both modules pass: 395 tests, 0 failed.
- All host tests of the engine (22, without the experiment `smart_test`): 0 failed.
