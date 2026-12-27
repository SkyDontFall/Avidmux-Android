# Task: Phase 6, layers, compositing and motion

Until now, the app shows one picture and plays one sound source per track at a time. After this phase, an edit can have transitions,
layers above the main video, mixed sound, and movement over time. A still picture, playing and the export show the same.

Build only what this file asks for. Earlier briefs are in git history: Phase 5 is `git show 9dd2431:BUILD_PROMPT.md`.
The user gave the implementing agents full technical freedom (28 December 2026): decide, measure, write the reason in
`docs/design-decisions.md`, and go on. Ask only for what is public, permanent or needs the user's hands.

## Rules that must not change

| Subject | Rule |
|---|---|
| Copying | An edit without effects, transitions, layers or mixed sound exports exactly as in 0.5.0, byte for byte, also losslessly. If something needs re-encoding, the app says so before the export |
| One source of pictures | The engine makes each finished frame. Still picture, export, GIF, contact sheet and comparing all get it from there |
| Undo and projects | Each change is one undo step. Projects of all earlier versions open unchanged. One new project version for the whole phase, written only if the edit uses something new |
| Originals | Never changed |
| Screen | Everything works in portrait and landscape, also when turned in the middle |
| Speed | Edits without the new functions open, step, play and export as fast as before |
| Memory | Does not grow with the length of the video |
| Privacy | No network access. The microphone permission is asked for only at "Record" |
| License | GPL-3.0-or-later. A new library needs a license check, `NOTICE.md`, the license screen and `docs/basic-version.md` |

All earlier tests still pass after each milestone. Change a test only if this file changes its rule, and say so in the commit.

## Decided for all milestones

- **Everything new is plain data in Kotlin that never changes,** as effects are. The engine gets it as text or numbers and calculates.
- **Transitions belong to the edit,** between two neighbors. They use only frames inside both segments, so the edit gets shorter by
  their length, and they are not longer than the shorter segment. A segment's two transitions do not overlap.
  An edit step that breaks a transition removes it in the same undo step, and the app says so.
- **A layer holds a video, an image, an animated image or text.** It has times of the edit, a stack order, and their own crop, place, size, rotation, opacity, blend mode, mask, key color
  and volume. The main video stays the lowest and gives the edit its length. Text, images and drawings of Phase 5 also keep
  working as effects of a segment.
- **Movement** is a list of points with a time, a value and an easing for position, scale, rotation and opacity. The same function
  gives the value for the still picture, playing and the export.
- **Order for one layer:** its picture, key color, crop, mask, place with scale and rotation, opacity, blend.
- **HDR and normal video together** follow the rules for mixed edits of Phase 5.
- **Mixed sound** is summed in floating point, then limited so that it never clips. The app says how much it was turned down.
- **Playing** may lower its quality and says so. The export never does. What playing cannot show is said above the picture.

## Milestones

Each one ends with passing tests and a commit. The letters say which roadmap part it belongs to.

**1. The edit model (A, B, C).** Transitions, layer tracks with mute, hide and lock, layers, movement with easing, masks, blend modes, key
color, sound ducking settings, beat markers and manual tempo, in the edit, undo and the project file. Limits checked as for user input.
*Done when* every new field comes back from a project; a stored fixture file of each earlier project version opens unchanged; edit steps
drop broken transitions; no layer or transition changes an old edit's output.

**2. Transitions and mixing in the engine (A).** Crossfade, wipe, slide and zoom for the picture, crossfade for the sound. Several sounds mixed
into one track with the limiter. Still picture, all picture exports and the export use it.
*Done when* on golden clips each transition frame is the expected one, sound and picture stay within 20 ms, and a loud mix does not clip.

**3. Playing, measured on the phone (A, B).** Before the choice, measure two 1080p and two 4K videos drawn together, with the decoder choices
available and drawn by the CPU and by the GPU, for playing and export: pictures per second, pictures left out, peak memory. Write budgets for 4K export memory, dropped
pictures and start after a crash in `docs/design-decisions.md`, with the measured numbers. Choose the way to draw layers and the limit for videos at once. Then play
transitions and mixed sound.
*Done when* playing a crossfade meets the budget, and the choice is documented.

**4. Screens for Part A.** Transitions on the timeline with how much shorter they make the edit, mixing in the sound panel, and the slideshow: photos, order, time each, transition,
optional slow zoom, turned upright by EXIF. The result is a normal edit.
*Done when* screen tests cover both orientations and a slideshow can be edited, saved and opened again.

**5. Layers in the engine (B, C).** Compositing with everything from "Order for one layer": `Multiply`, `Screen` and `Overlay`; masks as rectangle, circle and
vignette with a soft edge; key color with strength and softness; movement with easing. 8 and 10 bits, HDR rules. Layers of video, images and text; GIF and APNG,
once or repeated; animated WebP only if `libwebp`, already in the app, does it cheaply. Ducking and layer volume in the mix.
*Done when* golden clips show the calculated samples for blend, transparency, mask, key and movement, and the still picture is identical to the
frame for the encoder.

**6. Playing layers (B, C).** Several videos at once up to the limit of milestone 3, lower preview quality if it cannot keep up, with a message.
Stand-in copies of large videos: optional, made in the background, in a cache with a size limit, made again if deleted, never used for
exports, stills or frame grabs.
*Done when* two 1080p videos with a moving layer play within the budget on the phone.

**7. Screens for layers (B).** Adding videos, images, animated images and text as layers. Layer tracks with mute, hide and lock. Moving and resizing by hand and by numbers, snapping to center and thirds,
safe-area guides, crop, opacity, order, times, volume, blend and mask. Split screen: side by side, top and bottom, up to four, with
borders that can be dragged.
*Done when* screen tests cover both orientations, and a locked track cannot move.

**8. Screens for Part C and the sound tools (B, C).** Movement points with easing on the timeline, key color, ducking with depth, attack and release,
beat markers with snapping, tempo by hand and shift. Lining up two recordings by sound, with how sure it is and the drift; no good match changes nothing.
Voice recording while the edit plays: own file, stops when the app is left, corrected for the phone's delay.
*Done when* screen tests cover each, and refusing the microphone leaves the edit as it was.

**9. Papers.** README, `NOTICE.md`, `docs/basic-version.md`, `docs/formats.md` and `docs/phase-6-checks.md` match the code.

**10. All together.** The whole test run on the desktop and one phone. The hardest case: a crossfade, two videos at once, a masked and blended layer,
a moving eased overlay and ducked music play smoothly, export the same with sound within 20 ms, and reopen identically. Version
0.6.0, both APKs. Then ask the user about push, merge and release.

**Side work, independent of the above**

- **S1. Sound analysis.** Pure Kotlin functions on samples, without FFmpeg, in `SoundAnalysis.kt` of `engine`: lining up two recordings (offset, how sure, drift), beats and tempo, and where someone speaks. Tests
  use made-up sound with known answers, also with noise and without any match.
- **S2. Golden clips** in `testclips/make.py`: color bars with the frame number, 1 kHz beeps at known times, two "cameras" of one event with a
  known shift and drift, a green screen, GIF and APNG with transparency, photos with each EXIF rotation.
  A self-check reads the finished clips and compares frame numbers, beep times, shift, drift and transparency with what was asked for.

## Out of scope

Batch work and presets (Phase 7), captions (Phase 8), AI functions (Phase 9), smart cut, scripting, accounts, ads and network access.
The design check and the phase check stay stopped (the user, 27 December 2026).

## Definition of done

Report honestly: what works, what no phone has shown, and what is open. Nothing in the project names the user's phones by make, model or chip.
Bugs go to `BUGS.md` with the next free number. A function is not done because it compiles.
