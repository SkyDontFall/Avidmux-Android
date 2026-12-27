# Task: Phase 5, video filters

Give the Android video editor in this folder effects: crop, turn, resize, borders, zoom, fades, HDR to SDR, color, text, speed and
more, and filters for the sound. Until now, the app shows and exports pictures exactly as they were filmed. After this phase, a chain
of effects looks the same in the still picture, while playing and in the export.

Build only what this file asks for. `ROADMAP.md` shows what comes later. Earlier briefs are in git history: Phase 4 is
`git show 3a25acd:BUILD_PROMPT.md`, Phase 3 `git show f7c7edd:BUILD_PROMPT.md`, Phase 2 `git show f9474a6:BUILD_PROMPT.md`,
Phase 1 `git show 99189a0:BUILD_PROMPT.md`.

The phase has seven parts, A to G, built in this order. Each leaves a working app, but none is released on its own. After Part B,
ask the user which of the others they want now. If some move to a later phase, this file then ends with the parts that are built,
and both checks run on those.

## What exists already: keep it working

| Feature | Rule that must not change |
|---|---|
| Lossless export | Stays the core. An edit without effects can still be copied, exactly as today |
| Frame-exact export | An edit without effects gives the same file as in 0.4.0, byte for byte with the same encoder |
| Timeline, undo, projects, session recovery | An edit reopens exactly as it was, including projects of 0.2.2, 0.3.0 and 0.4.0 |
| Bit depth and color | 10-bit video stays 10-bit through every effect. An effect without support for 10 bits is not used for such video |
| Decoding with the phone's chip | Gives the same pictures as software, also with effects |
| Stepping, playing, opening | Not slower for edits without effects |
| Frame grabs, black-frame search, GIF, contact sheets, background export | Nothing half-finished is left behind, no finished file is ever deleted |

All earlier tests must still pass at the end of every milestone. Change a test only where this file changes the rule it checks, and
say so in the commit.

Places that will go wrong unless they are changed:

- **`Timeline.of` joins neighbors** that continue each other in the same video. With different effects they are two segments.
- **`Draft.sameEdit` decides what is an undo step.** Output size and frame rate have to be in it.
- **`Fitter` in `reencode.cpp` keeps the rotation tag of the main video.** With effects, the picture is turned upright and the tag goes,
  or it is turned twice. The same for pixels that are not square.
- **`reencode.cpp` counts on one new frame for each old one:** `count_`, `durations_`, progress, and the space that is needed.
  `Comparison` does too, and so do speed, reverse, freeze and another frame rate.
- **The app takes the shape of the picture from the video** (`displayAspect` in `Picture`, `ContactSheet`, `Animation.sizeOf`,
  `Comparison`). With effects, it comes from the edit.
- **`SourceFrame` is all that `Stills` gets.** A still picture also needs the effects of its segment and the output size.
- **`Stills` keeps decoded frames** so that stepping is quick. Changing an effect must not decode again.
- **FFmpeg's `fade` only goes forward in time,** so a step backward shows the wrong picture. Filters that remember earlier frames
  have the same problem.
- **FFmpeg's `delogo` and `nlmeans` know only 8 bits.** Check the formats of each filter in its source, not only its name in the list.
- **The desktop has every FFmpeg filter, the phone only those in `engine/ffmpeg/build.sh`.** A test on the desktop does not notice a
  missing one, so the engine asks for all it needs when it starts, and a phone test checks that.
- **R8 removes what only native code calls** (`engine/consumer-rules.pro`).
- **Everything that shows or saves a picture has to use the effects:** the still picture, "Save frame", pictures of a part, GIF,
  WebP, contact sheets and comparing. Black-frame search and the small pictures on the timeline show the original on purpose.

## Part A: the base for effects

**A1. What an effect belongs to.** Decided here, as everything else follows from it:

- **Effects belong to a segment** and describe how frames of the original look. They move with the segment when it is cut, copied or
  moved, and every change is an undo step.
- **A cut never changes how a frame looks.** So effects with a time, such as fades and zooms, hold times of the original video, not
  "one second from the cut". Only so does the marked part export exactly what the whole edit shows. The app sets them at the ends of
  a segment, and when a segment was cut later, it says that a fade starts or ends outside of it and offers to move it.
- **The order is fixed,** and each kind is there once for a segment: deinterlace, denoise, hidden areas, color, turn and flip,
  straighten, crop, zoom, fit into the output, sharpen, drawing and text, fades. The user cannot choose a bad order, and the result
  does not depend on what was tapped first. This is simpler than a free list, and it is the order with the best quality:
  whatever needs whole lines comes before the picture is turned or resized.
- **Size and frame rate belong to the edit.** Until the user changes the size, it follows the first segment of the main video, after
  its turn and crop. So cropping a video makes a smaller video, as in Avidemux, not one with new borders. Until the user changes the
  frame rate, every frame keeps its own time.
- With effects, the output is upright and has square pixels and even sizes.
- **Projects get version 4.** Versions 1 to 3 open unchanged. Numbers from a file are checked like those of the user.

**A2. One piece of code makes the pictures,** in the engine: the `Stage`. It takes the decoder, the effects, the output size and the
number of a frame, and returns the finished frame before encoding. The export, the still picture and all other picture exports
use it. An edit without effects and with the size of the main video does not go through it, so nothing changes there.

- **Turning, flipping, straightening, cropping, zooming and fitting become one calculation,** so the picture is resampled once,
  however many of them are used. If each pixel only moves to another place, its value is copied, not calculated. FFmpeg's filters
  would resample one after the other, and `zoompan` moves in whole pixels, which trembles.
- **Filters that look at neighbors** get those of the original video, also across a cut, so that A1 holds. They must look at a fixed
  number of frames. FFmpeg's `hqdn3d` does not and is not used. So the "nearly exact" picture of the roadmap is not needed.
- **Speed:** at most 125 ms for a 1080p frame on the slower test phone, and the usual ones (crop, turn, resize, fade)
  at most 15 ms together, so that they do not slow down an export much.

**A3. Playing.** Measured on both phones before one is chosen, with a 1080p and a 4K video, 8 and 10 bits, and crop, turn, zoom and fade on:

1. ExoPlayer with its own effects (`media3-effect`), which draws on the GPU.
2. The engine: ExoPlayer plays only the sound and gives the clock, and the engine decodes, uses the `Stage` in the size of the screen and
   draws. Once with software decoding, once with the phone's decoder.

- **Measured:** pictures shown per second, pictures left out, the time until the first one, energy per minute, and the size that the
  libraries add. Also two 1080p videos at once, for Phase 6.
- **The rule, fixed now:** the engine is chosen if it shows 1080p with 30 pictures per second and at most 2 % left out on both phones,
  because then every effect is exact while playing and is written once. Otherwise ExoPlayer's effects are used where they can show
  the effect. In both cases, 4K may be shown with fewer pictures per second.
- What cannot be shown while playing is said under the picture, and the still picture stays exact.
- Edits without effects are played as today, whatever is chosen.

**A4. The screen.** "Effects" is a button of its own beside "Audio". It opens a panel over the controls, like "Go to…", so that the picture
stays visible and shows each change at once. It says for which segment it is. With several segments, the user chooses between this
segment and all segments of the same video. A segment with effects has a mark on the timeline.

**A5. What the export says.** "Lossless" is not possible with effects, and says which ones are the reason. The frame-exact export shows the
new size and frame rate before it starts.

**Part A is done when**

- a project with every effect of the part comes back the same, and projects of versions 1, 2 and 3 open unchanged;
- cutting, copying, moving, undo and redo keep the effects, and no frame looks different after a cut;
- the still picture and the frame that goes to the encoder are identical in every sample, for 8 and 10 bits, for both decoders,
  also when stepping backward;
- an edit without effects gives the same file as before;
- playing shows effects, or says which one it cannot show.

## Part B: shape, borders, time and fades

- **B1. Turn** in steps of 90 degrees and **flip,** without loss of quality. **Straighten** by up to 45 degrees in tenths, with a grid; the
  app then cuts off the empty corners, unless the user wants to keep them.
- **B2. Crop** by typing, and by hand as with a photo: drag corners and sides on the picture, with a free or a fixed shape (16:9, 9:16,
  1:1, 4:5, 4:3 and that of the original). Sizes and places are even, so that nothing is resampled.
- **B3. Black borders** are found by the app in 24 frames spread over the segment. Dark frames count only where they show
  something. The result is shown as a crop that the user confirms or changes. If there is no border, the app says so.
- **B4. Resize:** size of the output with common shapes (16:9, 9:16, 1:1 and 4:5) in common sizes, or typed. A picture of another shape is
  fitted, fills the frame (its edges are cut off), or is stretched, for each segment.
- **B5. Borders** around a fitted picture: black, a color, or a blurred copy of the picture.
- **B6. Frame rate:** 23.976 to 60, or typed. Each new frame shows the frame of the edit that is nearest to its time, as FFmpeg's `fps` does.
  Frames are repeated or left out, never blended. The app shows about how many.
- **B7. Deinterlace** with FFmpeg's `bwdif`, one new picture for each old one. If the file says that it is interlaced, the app suggests it.
- **B8. Fades** from and to black or white at the ends of a segment, with a length. The sound can fade with it from Part D on.
- **B9. Zoom during the video:** the visible part at the start and at the end, set on the picture, and a smooth movement between them.

**Part B is done when**

- turning, flipping and cropping give exactly the samples of the original at their new place;
- known points of a test picture are within half a pixel of where they belong after straightening, fitting and zooming, and a zoom moves by
  the same amount in each frame, within a tenth of a pixel;
- borders are found within 2 pixels on clips with borders of known size, also with noise and with dark scenes, and none on a clip without;
- `fps` of FFmpeg chooses the same frames for clips with a steady and an unsteady frame rate;
- a fade reaches exactly the color at its end, and is half way in the middle within one step of 255.

## Part C: HDR to SDR

The rules are in `ROADMAP.md` under "HDR to SDR conversion". Fixed here:

- **Our own code does it, and zimg is not needed.** The rule "normal white always has the same level, whatever the peak" rules out
  FFmpeg's `tonemap`. Measured with its formulas, 8-bit level of 203 nits for a peak of 300, 600, 1000, 4000 and 10,000 nits:

  | Curve | 300 | 600 | 1000 | 4000 | 10,000 |
  |---|---|---|---|---|---|
  | `hable` | 211 | 179 | 164 | 144 | 139 |
  | `reinhard` | 225 | 213 | 209 | 203 | 202 |
  | `mobius` | 215 | 205 | 202 | 200 | 199 |
  | ours | 216 | 216 | 216 | 216 | 216 |

  What is left of zimg would be tables and a matrix, about a hundred lines.
- **Normal white is 80 % of full white in light,** which is level 216 of 235 in 8 bits. 70 % (205) makes faces and paper dull beside
  normal clips, 90 % (226) leaves 9 levels for all highlights.
- **The curve:** with `x` as light divided by 203 nits and `p` as the peak in the same unit, up to white `y = 0.8 x`. Above it,
  `y = 0.8 + 0.2 t (1 + k) / (1 + k t)`, with `t = (x − 1) / (p − 1)` and `k = 4 (p − 1) − 1`. So the slope does not change at white, and the peak
  is full white. It is used on the largest of red, green and blue, and the other two are scaled with it, so that colors keep their hue.
- Then the colors go from BT.2020 to BT.709 in light, what lies outside is cut off, and the result is stored with the power 1/2.4 for
  video or as sRGB for JPEG. HLG gets its display curve for 1000 nits first.
- **Tolerance** before encoding, in 8-bit levels: gray within 1 of the formula, colors within 2 in each of red, green and blue.
- The clips: PQ and HLG patches with 0, 1, 10, 50, 100, 203, 400, 600, 1000 and 4000 nits, each with MaxCLL right, missing, 0,
  50 and 20,000, with and without a mastering display.

**Part C is done when** the patches are within the tolerance, tags and bit depth are exact, no HDR metadata is left, the still picture is
identical to the exported frame, Dolby Vision profile 5 is refused with the reason, and nothing is converted without a word to the user.

## Part D: sound

These change only the sound, so the picture can still be copied. The preview plays the finished sound, as today.

- **D1. Compression** (FFmpeg's `acompressor`) with a strength in three steps and exact numbers behind it. **Three bands:** `bass`, `equalizer`
  and `treble`.
- **D2. Tempo and pitch,** each by itself, with `atempo` and resampling. **Fade in and out.** **A volume curve** on the waveform: points that can
  be added, dragged and removed.
- **D3. Find silent parts** by a loudness limit and a shortest length. They are marked on the timeline, with how much would go. Nothing is
  removed until the user confirms, and that is one undo step. The cuts then move to keyframes as always, and the app shows it.

Made exact when the part started (25 December 2026):

- **All of it belongs to an audio track of the result** (`SoundTrack`), as its level does, except the fades of D2. The order is: mix and
  map the channels, pitch, bands, compression, level (gain or normalizing), volume curve, fades. Normalizing measures after the compression.
- **D1. Compression:** off, light, medium or strong. With `acompressor`: threshold -18, -24, -30 dB; ratio 2, 4, 8; attack 20, 10, 5 ms;
  release 250, 200, 150 ms; knee 2.8; no makeup gain (normalizing does that). **Bands:** bass (shelf at 100 Hz), middle (peak at 1 kHz, one
  octave wide), treble (shelf at 8 kHz), each -12 to +12 dB in steps of 1. One filter graph per track. After a seek it starts 200 ms earlier,
  and those samples are dropped, so playing from a place gives the same samples as an export within -60 dB.
- **D2. Pitch** of a track: -12 to +12 semitones, the length stays (resampling, then our own `Tempo`, as `atempo` was not exact enough in
  Part E). **Tempo** only of an added file, 25 to 400 %, with its pitch: the videos' own sound follows the speed of the picture (E1). **Fades
  of the sound:** a fade of a segment's picture (B8) fades its sound too, unless the user turns that off; a track can fade in at the start
  and out at the end of the export, 0 to 10 s. **Volume curve:** points of a track at times of the edited video, -40 to +12 dB, straight in
  dB between them, the first and the last value before and after them. They stay at their time when segments change.
- **D3. Silent parts:** quieter than a limit (-60 to -20 dBFS, -40 as default) for at least a length (0.3 to 5 s, 1 s as default), in the
  track that is heard, all channels together. 0.1 s at each end stays, so words are not cut.

**Part D is done when** each filter gives what a calculation expects on test tones, the picture of a copy is still identical, sound and
picture stay within 5 ms, and silent parts are found within 20 ms on a clip with known gaps.

## Part E: time

- **E1. Speed** of a segment from 0.25 to 4, with or without the pitch. **Speed ramps** between points on the timeline. Slow parts repeat frames.
- **E2. Reverse** a segment, with or without its sound. One group of pictures is decoded at a time, from the end. **The limit is 256 MB of
  decoded pictures,** at least 4 of them: 82 frames in 1080p and 20 in 4K, with 8 bits. A longer group is decoded in several passes.
- **E3. Freeze a frame** for a chosen time. The sound pauses or runs on.
- **E4. Find scene changes** and suggest cuts there, with a sensitivity. Nothing is cut until the user confirms.

One place turns the time of the output into the frame and time of the original, for picture, sound, subtitles, chapters and markers. It
replaces the sums in `Timeline`, `Layout` and `FrameIndex` that count on normal speed.

Decided and built:

- It belongs to a segment, in percent. How a segment is played is its `Motion`: speed, ramp, direction, own sound, frozen frame. `Segment` and `Motion`,
  in C++ and in Kotlin, are the only places that turn times.
- Times of effects count in the original, so a fade of one second at double speed covers two seconds of it. The user sets and sees
  the time in the result.
- Slow parts keep all their frames, which last longer. If a part is faster than normal and no frame rate is chosen, the result gets
  the usual rate of the main video, as players and encoders could not follow the many frames.
- **Sound with its pitch** uses our own code (`tempo.cpp`): pieces of 30 ms, each at most 6.25 ms away from its exact place. FFmpeg's
  `atempo` was tried first: at a quarter of the speed, beeps came 124 ms too early. In slow parts, the 20 ms count by the time of the original.
- Added audio files keep their speed. Copying without encoding is not possible with a changed speed.
- **Playing:** the times of the picture are changed on their way into the player (`ScaledSource`), whose own speed stays normal. So its
  sound is the same as in exports.
- **Ramps** go through one segment, from the speed at its start to that at its end, evenly with the time that is seen. For points on the
  timeline, the user splits the segment there. The ramp is kept with times of the original, so a later cut changes the speed of no frame.
- **Reverse** turns each marked segment around in its place; their order stays. Effects stay with their frames. What the user sets for "the start"
  (speed, fade, zoom) counts for what is seen first.
- **Freeze** with a pause of the sound puts a segment of a single frame with its own length between the others. If the sound goes on, the
  picture stays and then goes on where the sound is, at the latest at the end of the segment. That is not possible in a reversed one.
  With a pause, the result gets the usual frame rate, as some players do not like a frame that stays for seconds.
- **Playing cannot go backwards:** Android's player has no such function. The sound and the position on the timeline are right, but the first
  picture stays until the segment ends. The app says so. Stills and exports show the right frames.

**Part E is done when** sound and picture stay within 20 ms at every speed and through a ramp, a reversed segment has the same frames in the other
order, also for a group larger than the limit, and memory stays below the limit.

## Part F: look, text and drawing

- **F1. Color:** brightness, contrast, saturation, warmth. **LUT files:** `.cube`, 3D, up to 65 points per side. Others are refused with the
  reason. Both become one table for FFmpeg's `lut3d`.
- **F2. Sharpen** (`unsharp`) and **denoise** (`atadenoise`, which looks at a fixed number of frames).
- **F3. Hide an area:** blur, pixelate, or fill it from its edges for logos. With our own code, as `delogo` has only 8 bits.
- **F4. Pictures on top:** a logo or image with place, size, opacity, start and end.
- **F5. Text and titles, and subtitles in the picture,** both drawn by libass.
- **F6. Shapes, arrows and drawing,** which stay editable, with color, thickness, start and end.
- **F7. Follow something that moves.** **The tracking code is our own:** a MOSSE correlation filter (Bolme and others, 2010) on libavutil's
  Fourier transform, about 200 lines. OpenCV would fit the license, but adds more than 10 MB. MOSSE also gives a number for how
  sure it is; where that falls below a limit, the app says that it lost the object, stops there and never guesses.

**Part F is done when** each effect matches a calculated picture, 10 bits stay 10 bits, text looks the same on the desktop and on the phone with the
same font, and the area that follows an object is right in every frame of a test clip or is reported as lost.

## Part G: comfort and speed

- **G1. A time range** for an effect. **Before and after** with one tap. **Copy the effects** of a segment to others, all or chosen ones.
- **G2. Stabilizer** with vid.stab: the marked part is examined first, with progress and cancel. Until then, the still picture says that it is
  not stabilized yet.
- **G3. The GPU** for each filter that needs more than 125 ms for a 1080p frame on the slower test phone. Measured first; without such a filter,
  this is left out.

**Part G is done when** each of them works as described, and the measured times are written down.

## New libraries

| Library | For | License | Milestone in which it is checked |
|---|---|---|---|
| `media3-effect` | playing, if A3 chooses it | Apache-2.0 | 3 |
| libass, FreeType, FriBidi, HarfBuzz | F5 | ISC, FTL or GPL-2, LGPL-2.1+, MIT | that of F5 |
| vid.stab | G2 | GPL-2+ | that of G2 |
| zimg | not needed, see Part C | | |

- **Limit for this phase: 5 MB** for all of them and the new filters together, stripped and uncompressed. The FFmpeg libraries have 24.5 MB
  now. If the limit is passed, the user decides.
- These filters are added to `build.sh` at the start: `bwdif`, `atadenoise`, `unsharp`, `lut3d`, `acompressor`, `equalizer`, `bass`, `treble`
  and `atempo`. All of them are in FFmpeg 9.1, are free of further libraries and take 10 bits where they work on pictures.

## Out of scope for this phase

Transitions, layers, two pictures at once, mixing sounds (Phase 6; the measurement in A3 only looks ahead); batch work and presets (Phase 7);
smart cut, new frames between old ones, scripting, add-ons, accounts, ads, analytics and network access. Text stays in English.

## Stack, architecture and license

- **As before:** Kotlin, Jetpack Compose, Material 3, one activity, ViewModel and StateFlow, minSdk 29. FFmpeg through the JNI layer in `engine/`, which has
  no user interface. Files reach the engine as file descriptors.
- Effects are plain data in Kotlin that never change. The engine gets them as one line of text for each segment and does the calculations.
  No filter description of FFmpeg is made in Kotlin.
- FFmpeg and its libraries come only from `engine/ffmpeg/build.sh`, as before.
- Memory use must not grow with the length of the video or the number of effects.
- The app is **GPL-3.0-or-later.** Check the license of each new library in the version used, and add it to `NOTICE.md`, the license screen and
  its source links.

## Testing and definition of done

- `effects_test` on the desktop for the engine: exact copies, places of known points, both bit depths, both decoders, stepping backward, and
  that the still picture is identical to the frame for the encoder.
- Unit tests for every change of the edit model, all project versions before, and undo.
- Desktop tests of the screen in portrait and landscape, with turning in the middle.
- On the phone: the same comparison with the phone's encoder and decoder, playing with effects, and the time that each effect takes.
- **Nothing in the project names the user's phones** by make, model or chip.
- Write `docs/phase-5-checks.md` like `docs/phase-4-checks.md`. Bugs go to `BUGS.md` with the next free number.
- Deliver version 0.5.0: both APKs, and a README with the known limits.

## Milestones (finish, verify and commit each before the next)

1. A1: effects and output in the edit, project version 4, undo. A2: the `Stage` with turn, flip, crop, fit and fades, in the export, the still
   picture and all picture exports.
2. A4 and A5: the panel, the mark on the timeline, and what the export says.
3. A3: the measurement, as a phone test. It runs as soon as a phone is free, and then one way is chosen and built.
4. B1 to B5: straighten, crop by hand, black borders, resize, borders.
5. B6 to B9: frame rate, deinterlace, fades on the screen, zoom.
6. Parts A and B on the phone. **Ask the user which of Parts C to G they want now.** Mark the others as moved, here and in `ROADMAP.md`.
7. Part C.
8. Part D.
9. Part E. The user wanted it before Part D (25 December 2026). Built; not yet tried on a phone.
10. Part F without F5 and F7.
11. F5: text and subtitles, with the new libraries.
12. F7.
13. Part G.
   **Before milestone 14:** the open findings of the review in `docs/code-review.md`, as far as the user wants them. Finding 1 is
   done. The large changes of finding 10 wait until `phase-4` and `phase-5` are together.
14. Full test run on the phone, `docs/phase-5-checks.md`, README, version 0.5.0.
15. The design check in `docs/design-check.md`.
16. The phase check in `docs/phase-check.md`, the last step of every phase, with both APKs. Only this check marks the phase as done in
    `ROADMAP.md`. Then ask the user before pushing, merging and releasing.

Report honestly. If something does not work on the phone, say so and show the error. Do not mark a feature done because it compiles.
