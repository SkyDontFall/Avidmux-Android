# Checks of Phase 5

The requirements are those of the Phase 5 brief (`git show 9dd2431:BUILD_PROMPT.md`). Tests marked (P) need a real phone, the others run on the
desktop. **Status: in work.** This file is completed in milestone 14.

## A3. How playing shows the effects

(P) `PlayingSpeedTest`, 26 December 2026, on the third test phone, on `a480f06` with the fixed test (the commit after it). The phone was charging, so the
energy numbers mean nothing. Crop, turn, zoom and fade were on. The other test phone could not be reached.

| Video | ExoPlayer with its effects | Engine, software decoder | Engine, phone's decoder |
|---|---|---|---|
| 1080p, 8 bits, 30 per second | 29.9 per second, 0.3 % left out, first after 256 ms | 27.3 per second, 8.9 % left out, 251 ms | 23.8 per second, 20.8 % left out, 379 ms |
| 1080p, 10 bits HLG, 25 per second | 25.0 per second, 0 % left out, 212 ms | 21.8 per second, 12.8 % left out, 228 ms | 20.9 per second, 16.4 % left out, 331 ms |
| 4K, 25 per second | 25.0 per second, 0 % left out, 284 ms | 12.0 per second, 52 % left out, 572 ms | 9.3 per second, 62.8 % left out, 587 ms |
| Two 1080p at once (Phase 6) | 29.9 and 30.0 per second, at most 0.3 % left out | 21.2 per second each, 29.4 % left out | 17.9 per second each, 40.3 % left out |

**The choice:** the engine does not show 1080p with 30 pictures per second and at most 2 % left out on this phone, so by the rule of the brief
it is not chosen, whatever the other phone shows. Playing uses ExoPlayer's effects where they can show the effect.

**Size:** the release APK grows from 30,794,132 to 30,882,430 bytes (86 KB) with `media3-effect` and the code that uses it.

**Playing shows the same picture as the still picture.** (P) `PlayingEffectsTest`, 26 December 2026, on the third test phone: the edit
plays for 1.5 s into a view of the output's size and pauses, and the view's picture is compared with the still picture of the frames
around it. At least 25 dB is needed; a wrong place or shape gave 4 to 8 dB.

| Effects | Nearest still picture |
|---|---|
| Turned, mirrored and cropped | 30.1 dB |
| Cut to a square | 31.5 dB |
| With borders | 30.0 dB |
| Zoomed | 33.4 dB |
| Straightened | 32.3 dB |
| Fading to white | 32.8 dB |
| Two segments, from the middle of the first | 32.1 dB |

The desktop test `PlayingEffectsTest` checks the same places by numbers. Playing does not show a border color other than black,
blurred borders, deinterlacing and the normal colors of HDR; it says so above the picture.

## Part F without F5 and F7 (milestone 10)

Desktop, 26 December 2026: `effects_test` on all 124 clips passed. Each effect is compared with a picture that the test calculates
in its own way:

| Effect | Calculated picture | Allowed difference |
|---|---|---|
| Brightness, contrast, saturation, warmth | YUV to RGB, the formula, back, for each sample | 3 levels, 0.3 on average |
| LUT (.cube, 3D) | A LUT whose colors are straight, so tetrahedral interpolation keeps them | 3 levels, 0.3 on average |
| Bad LUT files (1D, 66 points, too few colors, no size, a word instead of a number) | Refused, and the reason names the fault | – |
| Sharpen | FFmpeg's `unsharp` on the finished frame | none |
| Denoise | FFmpeg's `atadenoise` on the four frames before and after, also at both ends, one after the other and after stepping back | none |
| Hidden area: squares, filled from the edges, blurred | Mean of each square; weights 1/distance of the four edges; the box blur written plainly | none |
| Hidden area on a turned picture | The same area of the picture, turned | 1 level |
| Picture on top (PNG with transparency, half opacity, a time) | The blend of each sample by its cover; before its time, the frame without it | none |
| Line | Cover by the distance of each pixel's middle to the line | none |
| Arrow, box, oval, line by hand | Drawn where they should be, and nowhere else | – |

10 bits stay 10 bits: with colors, sharpen, denoise and an area together, a 10-bit video gives 10-bit frames with fine levels.
The export holds the still pictures exactly, with the new effects in the segments, with the software decoder and the phone's decoder
path.

Decisions: a color table in YUV was quicker but wrong by up to 6 levels near the edges of the RGB colors, so the colors are calculated for each
sample. FFmpeg's `lut3d` reads only files and works in RGB, so the LUT is read by the engine and used in the same calculation; `lut3d`
stays in the build. Denoise looks at nine frames (five above 1080p, for memory). Hidden areas, pictures and drawings are our own code,
as `delogo` has only 8 bits.

(P) `EffectTimesTest`, 26 December 2026, on the third test phone, on `f30513a`: every effect of Part F works there, changes the picture,
and gives the same picture after stepping back. Time for each 1080p frame, more than a frame through the `Stage` without effects
(decoding and the conversion for the screen take about 30 ms):

| Effect | 8 bits | 10 bits, HLG |
|---|---|---|
| Crop, turn, resize, fade (the usual ones, at most 15 ms) | 10.8 ms | 9.4 ms |
| Colors | 12.7 ms | 13.2 ms |
| LUT | 36.5 ms | 34.6 ms |
| Sharpen | 12.1 ms | 12.6 ms |
| Denoise, one frame after the other | 15.8 ms | 18.0 ms |
| Hidden area (40 % × 40 %): blur, squares, filled | 10.9, 0.4, 12.7 ms | 12.2, 1.1, 12.6 ms |
| Picture on top | 1.1 ms | 3.3 ms |
| Two drawings | 2.2 ms | 5.1 ms |

None comes near 125 ms.

## F5: text and subtitles in the picture (milestone 11)

**Libraries:** libass 0.17.5, FreeType 2.15.0, FriBidi 1.0.18 and HarfBuzz 15.2.0, checked on 26 December 2026. Their SHA-256 sums
are those that MSYS2 uses, and their licenses are those of the brief's table: ISC; FreeType License (chosen; it fits GPL-3.0); LGPL-2.1
or later; MIT (also HarfBuzz's `src/ms-use`). The font is Noto Sans Regular 2.015, unhinted (431 KB), under the SIL Open Font License.
`engine/ffmpeg/build.sh` builds the four as static libraries, which the engine links; the app shows their notices and license texts.

**Size:** the stripped engine grows from 1,445,072 to 3,996,376 bytes (2.55 MB). With all of libavfilter (0.39 MB), which holds the new
filters, the phase adds at most 2.94 MB, below the limit of 5 MB. The font adds 431 KB to the assets.

Desktop, 26 December 2026: `effects_test` on all 124 clips passed, with these checks of text:

| What | Calculated picture or check | Allowed difference |
|---|---|---|
| Text with an outline, in a color, at a place, 8 and 10 bits | libass's own pictures of the same script, blended by each pixel's share, the colors by the mean share of their four pixels | none |
| Place | The middle of the text is at its point; the lower left corner of another at its point | 2 % of the picture |
| Size | Twice the size is twice as high | 1.8 to 2.2 |
| Time | Not seen after its end | – |
| Braces and backslashes | Drawn as text, not read as ASS commands | – |
| Box | Wider than the text alone | – |
| Subtitles from an SRT and an ASS file | In the lower half, only in their time; at 200 % twice as high | 1.8 to 2.2 |
| Subtitles of the video (SRT and ASS in MKV, MP4 text) | Drawn at the time of the first cue | – |
| Subtitles that the video does not have | Refused | – |

All 312 unit tests pass on the desktop, among them `textAndSubtitlesInThePicture` (the settings) and `textLooksTheSameEverywhere`: the still picture with two texts is the same as
`engine/src/androidTest/assets/text_look.png`, which that test made; the phone's `TextLookTest` compares with the same file. On the
way, the desktop's stand-in for Android's bitmaps swapped red and blue; it gives true colors now.

(P) On the third test phone (Android 16), 26 December 2026, on `74d3d38`: `TextLookTest` passed, so text looks there as on the desktop
(less than 0.5 levels apart on average). `EffectTimesTest` passed with text too: two texts take 1.9 ms more for each 1080p frame with 8 bits
and 2.4 ms with 10 bits (HLG). In this run, the slowest effect was the LUT, with 47 ms.

Decisions: libass draws for the engine, not FFmpeg's `subtitles` filter, so that text gets the depth of the output and the same blend as
pictures and drawings. libass gets the font from memory, and asks for no other: every text and every subtitle file is drawn with Noto
Sans, also when it names another font. Letters that Noto Sans does not have (Chinese, for example) are not shown correctly. Without libunibreak,
long lines break only at spaces. Subtitle files count their times as an added subtitle track does. Playing does not show text yet; the
app says so.

## F7: an area that follows something (milestone 12)

**Code:** our own MOSSE correlation filter (Bolme and others, 2010) in `engine/src/main/cpp/follow.cpp`, on libavutil's Fourier
transform (`av_tx`); no new library. It works on a copy of each frame of at most 640 pixels, on a 64×64 patch of 1.5 times the area. The
filter learns from eight slightly turned and scaled copies of the first patch, and then from each frame with a share of 0.125. Its sureness
is the peak-to-sidelobe ratio (PSR); below 7, or when the middle leaves the picture, the object is lost: the path stops at the frame before.

Desktop, 26 December 2026: `follow_test` writes its own lossless clip (640×360, 90 frames), in which a square with a pattern moves on a
curve over a background with a pattern of its own.

| What | Check | Result |
|---|---|---|
| In the open, from frame 5 to the end | The middle of the area in every frame, against the square's calculated middle; at most 3 pixels | at most 0.96 pixels; 1.58 ms for each frame |
| Behind a gray wall from frame 64 | Lost there (not before the square reaches the wall), no steps after it, right in each frame before | lost in frame 64; at most 1.04 pixels before |
| The path in the picture | A filled area at each time stands where its last step says, also near the edge | as calculated |

`effects_test` (124 clips) still passes, and so do the unit tests `areaThatFollows` (the path as the engine reads it, in the project
file, and where the area stands at each time, as in C++) and `areaFollowsSomething` (the buttons, on a real clip).

How it is used: each hidden area has "Follow from here". It follows from the shown frame to the end of the segment, and the message says
"The area follows it to the end of the part." or "Lost it at …". Where the user moves the area at a frame, its whole path moves with it.
"Stop following" lets it stand still where it is at the shown frame.

Decisions: the area keeps its size; MOSSE follows only the place. After the object is lost, the area stays where it was last seen; it
never guesses on. Steps before the shown frame stay, so that the user can follow again from where it was lost. Playing does not show hidden
areas, as before.

Not yet tested on a phone.

## Part G: comfort and speed (milestone 13)

**G1.** A time range: every effect can be given to the marked part only (that part becomes a segment of its own); pictures, drawings,
texts and now hidden areas also have their own "Starts here" and "Ends here" inside a segment. Before and after: one tap on "Show
before" shows the still frame without its effects, and "Before: show after" shows it with them again; any change, playing or setting
something on the picture shows the result again. Copy the effects: "Copy these effects" takes all of them or the chosen kinds to the
chosen other segments. Fades keep their length at the start or the end, a zoom is stretched over the same share of the segment, and
pictures, drawings, texts and hidden areas keep their times from its start. The crop, an area that follows something, the stabilizer and a
video's own subtitles belong to their video and go only to segments of the same video.

Checks: `areaThatFollows`, `effectsAreCopied` (each kind, the times, and what stays with its video), `copyEffectsBeforeAndAfter` (the
panel, and the picture before and after), and in `follow_test` "path": an area outside its time is not hidden, in its time it is.

**G2.** The stabilizer: "Examine and stabilize" lets vid.stab 1.1.2 examine the frames first, with progress and Cancel; the dialog says
that the picture is not stabilized yet, and nothing changes before the end. vid.stab finds the motion of the camera on frames of at most
640 pixels and smooths it over 15 frames before and after; it makes the picture larger by one zoom for all frames (`optzoom=1`), so that
no edge shows. The moves of the frames are kept in a file of the project's effects. The engine moves the frames itself, with its own
bilinear code, after the hidden areas, so that 10 bits stay 10 bits and an area stays on what it hides.

**Library:** vid.stab 1.1.2, checked on 27 December 2026: GPL-2.0-or-later (each source file and `LICENSE`), which fits GPL-3.0. The
archive of the tag on GitHub has the SHA-256 `96db34d4…709d`; MSYS2 builds its desktop library from a commit near this tag, so the two
are not quite the same code. Built without OpenMP; its SSE2 code is for x86 only, and `build.sh` stops if it would be used. **Size:** the
stripped engine grows from 3,996,376 to 4,085,768 bytes (89 KB). Part F and G together add at most 3.03 MB, below the limit of 5 MB.

Desktop, 27 December 2026: `steady_test` writes its own lossless clip (640×360, 60 frames) of a still scene that shakes by up to 8 pixels
and 0.6 degrees in each frame.

| What | Check | Result |
|---|---|---|
| The shaking clip, stabilized | The mean difference of the middle half from frame to frame: less than a third of that without the stabilizer | 15.0 levels before, 0.6 after; 5.3 % larger; 4.0 ms for each frame to examine |
| Moves by whole pixels, 8 and 10 bits, 4:2:0 | Each sample exactly where it was moved; edges repeated; the format stays | as calculated |
| The file of the moves | Read as written; files with times out of order, moves too large or other words are refused; the step for each time | as calculated |

The unit test `stabilizer` examines a real clip from the panel: one move for each frame, and the still picture shows it.

(P) `EffectTimesTest`, 27 December 2026, on the third test phone (Android 16), on `210267d`: the stabilizer works there, changes the
picture and gives the same picture after stepping back. Examining takes 20.8 ms for each 1080p frame (26.9 ms with 10 bits, HLG), so a
minute at 30 frames per second takes about 40 seconds. Moving a stabilized frame takes 52.5 ms more than a frame without effects (56.7 ms
with 10 bits). In the same run: LUT 45.2 ms, denoise 18.1 ms, colors 17.3 ms, the rest at most 15 ms (all with 8 bits; 10 bits similar).

**G3.** The GPU only for filters that need more than 125 ms for a 1080p frame. The slowest is the stabilizer, with 52.5 to 56.7 ms on the
third test phone, so this is left out. The times were measured on the third test phone: the second phone, the faster one, was not
available, and the first one belongs to Phase 4. A phone that is less than half as fast could pass 125 ms with the stabilizer.

## All phone tests

(P) `testclips/phone_tests.py`, 26 December 2026, on the third test phone (Android 16), on `1221cc0` with nothing uncommitted: all
passed. Engine: 70 of 70 (the 5 `SmartCutTest` experiments are left out, as always). App: 27 of 27. Checks by hand of Parts A to E
are still open.

(P) `testclips/phone_tests.py`, 28 December 2026, on the third test phone (Android 16), on `d04c9a7` with nothing uncommitted: all
passed. Engine: 72 of 72 (the 5 `SmartCutTest` experiments are left out). App: 27 of 27. 481 clips, 0 problems. This includes Parts F
and G and the silent FLAC clip.

## Checks on the screen, 28 December 2026

On the third test phone (Android 16), large font (1.45), with `adb` and screenshots, on `3888926` (the first rows on `227a701`,
before bug 36 was repaired). Clip: `encoders/moving.mp4`.

| What | Result |
|---|---|
| Crop by hand: drag a corner | The crop follows, and "Show before" appears |
| "Show before" and back | The frame without and with its effects |
| Stabilize: "Examine and stabilize" | Done, with its message |
| Hide an area, then "Follow from here" | Followed to the end of the part |
| Effects panel with large text | Words broken and buttons cut off: bug 36, repaired and looked at again |
| Landscape, with the panel open | Picture and panel side by side, the edit kept |
| Playing with a hidden area | Plays, and says that it does not show hidden areas |
| Export with the followed area | 1920×1080, 360 frames, AAC sound, the blur moves with the object |

A second round, on the same day and build, with one export of all of it (36 s, 720 frames, 1920×1080):

| What | Result |
|---|---|
| Speed 0.5× on the first segment | 5 s into the file shows frame 75 |
| Brightness, contrast, saturation, warmth sliders | The picture changes on the screen and in the file |
| An arrow drawn by finger, and a text | On the screen and in the file |
| "Copy these effects" (colors, drawings, text) to the second segment | The second segment has them in the file |
| Bass +9 dB, mix to mono | One channel; below 120 Hz 6.9 dB louder than the source (FFmpeg's `bass=g=9` on the PC: 7.7 dB) |

A third round, on 31 December 2026, with the shipping build of Phase 8: LUT, zoom, fades, backwards, a picture on top and subtitles in the picture were
set by touch and are right in the exported file. Sharpen and denoise could be set and exported; their effect on the picture was not judged.

Not looked at on the screen: the other sound filters, HDR on an HDR screen, the phone's decoder with `PHONES`. Nothing was checked by ear.

On 31 December 2026, on `1b8fabb` (Phase 8): all tests of the engine and the app passed again, and `testclips/shipping_tests.py` in one run
(35 of 35).

## Bug 35, repaired

(P) `HardwareDecodingTest`, 26 December 2026, on the third test phone, with the new FFmpeg build. Before the repair,
`theSameExportMakesTheSameFile` failed: with the phone's H.264 encoder at 1080 lines, one of four exports differed. After it, all five tests
of the class passed, and none skipped itself: `thePhonesEncoderMakesTheSameFile` is a real pass now.
