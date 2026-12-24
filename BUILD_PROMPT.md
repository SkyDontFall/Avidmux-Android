# Task: Phase 4, formats and encoder settings

Give the Android video editor in this folder a bigger picture and a better timeline, more file formats, control over the
encoder and, if it brings something, decoding in hardware. Its release is the first with a signed shipping APK. The app
follows Avidemux's copy-or-re-encode model. It is a new app, not a code port.

Build only what this file asks for. `ROADMAP.md` shows what comes later. Earlier briefs are in git history: Phase 3 is
`git show f7c7edd:BUILD_PROMPT.md`, Phase 2 `git show f9474a6:BUILD_PROMPT.md`,
Phase 1 `git show 99189a0:BUILD_PROMPT.md`.

The phase has four parts, A to D, built in this order. Each leaves a working app, but none is released on its own. After
Part A, ask the user which of the others they want now. If some move to a later phase, this file then ends with the
parts that are built, and both checks run on those.

## What exists already: keep it working

| Feature | Rule that must not change |
|---|---|
| Lossless export | Clean cuts only. Cuts that would move are shown first. Video packets are copied unchanged |
| Frame-exact export | Exactly the chosen frames. Original sound kept if possible, else converted with the reason |
| Joins without re-encoding | Different parameter sets go in-band, with a warning. MP4 tags are `avc1`/`hev1` |
| Audio tracks, saving only the sound | Copied within 50 ms, converted within 5 ms. Nothing is converted without showing it |
| Timeline, undo, projects, session recovery | An edit reopens exactly as it was, including projects of 0.2.2 and 0.3.0 |
| Playing the edit | `EditPlayer` wraps Media3's sound output (`StopAfterPlay`). Keep that; `PlayTest.veryShortSoundStartsEveryTime` checks it |
| Frame grabs, black-frame search, background export | Unchanged. Nothing half-finished is left behind, no finished file is ever deleted |

All earlier tests must still pass at the end of every milestone. Change a test only where this file changes the rule it
checks, and say so in the commit. An export whose new settings were never touched gives the same file as in 0.3.0,
except for the place (B7).

Places that will go wrong unless they are changed:

- **The end marker is inclusive everywhere:** `Draft.marked` is an `IntRange` that may not be empty, and
  `markedSegments`, `deleteMarked`, `keepMarked`, `insertAt`, `Project` (`markers {first, last}`), `drawTimeline`, the
  texts of `ExportSheet`, "Go to… End marker" and the tests count on it.
- **Undo looks only at the timeline and the sound** (`Draft.sameEdit`). Named markers and subtitles would get no undo
  step, and `EditorState.hasUnsavedEdits` would miss them.
- **`Notice` and `ExportStatus` are part of the controls column,** so each message makes the video smaller.
- **`ExportManager.cleanUp` trusts that Android lists only this app's files.** With permission to read videos, the list
  can hold unfinished files of other apps. It must ask for its own files only.
- **`VideoLoader` calls a video "temporary" if Android gives no lasting permission for its address.** For videos opened
  with the permission to read media that is wrong.
- **Android removes the place from media** that an app reads through the media library, unless it asks for one more
  permission. Check this for videos. This app does not ask for that permission, so it must not say that it keeps a place
  that Android has removed.
- **The numbers of `Container`, `SoundContainer` and the native enum** depend on each other and on their order. A new
  container shifts them.
- **The encoder loop expects frames without reordering:** `reencode.cpp` checks for rising times and sets `dts = pts`.
  x264, x265 and SVT-AV1 reorder frames. `openTagger` knows only H.264 and HEVC.
- **Color tags come from the first decoded picture** (`openVideo`), not from the file.
- **`Source` needs a video stream it can index:** real timestamps, and either a byte position or a time to seek to. FLV,
  ASF and MPEG-PS differ in this. A series of images is not one file at all, but the engine takes one file descriptor
  for each source.
- **Previews share one thread** (`Stills`). Small pictures made there would slow down stepping.
- **`phone_tests.py`, `push.sh` and the tests name the package `app.avidmuxport`.**

## Shipping APK

This belongs to the phase as a whole and cannot be moved to a later one. The add-ons of Phases 8 and 9 need the same
key.

- **Two apps.** The shipping APK is `app.avidmuxport`, the ID of the app that is installed today. The debug APK becomes
  `app.avidmuxport.debug`, named "AvidmuxPort debug" and with an icon in another color. Both can be on one phone. Each
  has its own edit, recent files and permissions, and neither removes the other's files. The phone tests use only the
  debug app, so they no longer touch the user's edit.
- **The key.** The user makes it with a command that this project gives them, types the passwords themselves, and keeps
  key and passwords with a backup outside the project. No key, password or path of it goes into Git, into a log or into
  a chat.
- **Keeping the data.** A shipping APK normally cannot replace the debug APK of 0.3.0, as their keys differ. Android 9
  and newer accept a new key if the APK carries a proof signed by the old one (APK Signature Scheme v3,
  `apksigner rotate`). So the shipping APK carries a proof from today's debug key, set to apply from Android 10 on
  (`--rotation-min-sdk-version`), and without the right to go back to the old key. Every later release needs the same
  proof, so the user keeps it with the key.
- **The way out if the proof does not work** on some phone: save the edit as a project, uninstall, install, open the
  project. The README says this, and that uninstalling deletes the current edit and the list of recent files.
- **The test phone cannot prove this step.** On 24 December 2026 it accepted an update signed with an unrelated key, which
  Android normally refuses. An emulator does not run on this computer. So ask the code of Android's own package manager,
  which the test library Robolectric contains, about the real APKs: it accepts the shipping APK over 0.3.0, and refuses the
  way back and an APK without the proof. On the phone, make a copy of the user's data first.
- **R8 is used** for the shipping APK, to remove and shrink code: 15 MB instead of 42 MB. Names are not shortened, as the
  code is public and crash reports stay readable. The debug APK stays without R8. Keep what only native code uses.
- **One script** (`tools/release.py`) builds both APKs from a clean commit, signs the shipping one with `apksigner`, which
  asks for the password itself, checks certificate, version, ID and that it cannot be debugged, asks Android's code as
  above, and puts both into `dist/`. It can also sign with a throwaway key, for tests.
- **Tests of the shipping APK** (`testclips/shipping_tests.py`) use it on the phone like a person, through the screen:
  start, open a clip, mark, delete, undo, export copied and exact, save the sound and a frame, save and reopen a project,
  and find the edit again after Android stopped the app. The exports are checked on the desktop, frame by frame. They run
  on a copy with an ID of its own, so that the user's edit is not touched, and prove that the signed APK holds the same
  code, byte for byte. Its native libraries are those of the debug APK, which the other phone tests cover.

**Done when** the APK signed with the user's key is on the test phone and has passed these tests, and the change from
0.3.0 kept the edit.

## Part A: screen and timeline

**A1. Markers at points in time,** as in Avidemux. This replaces the rule of Phase 1.

- The marked part goes from the start marker up to the end marker. The frame at the end marker is not part of it.
- Position and markers are thin lines, without a box as wide as a frame. "Set start" and "Set end" put the marker where
  the position line is, also when the two then swap places. On the last frame, "Set end" marks up to the end of the
  video.
- Both markers at the same place mark nothing. Everything that needs a marked part is then switched off, and exports
  offer the whole edit.
- "Go to…", the "Marked" text, cut, copy, delete, "Keep only the marked part" and exports of the marked part follow the
  new rule.
- Projects get version 3. Those of version 1 and 2 open with the same frames marked.

**A2. Named markers.** Any number of points with a name, listed in "Go to…", where they can be jumped to, renamed and
removed. They stay with their frame when the edit is cut or parts are moved, and go away with a deleted frame. They are
undo steps, count as unsaved changes and are saved in the project.

**A3. Fewer rows.** Time jumps move into "Go to…", the zoom buttons into "More", audio becomes an icon, and the marked
part is shown beside the current time. "Show all controls", off by default, brings the full rows back.

**A4. "Go to…" as a panel** with the time jumps and everything the list has today. It covers only the controls, so the
video stays visible, and stays open until the user closes it.

**A5. Messages.** No message makes the video smaller: they lie over the controls, never over the picture.

- "Saved to…" goes away by itself after 6 seconds if it has nothing else to say. With a note, such as clipped sound, it
  stays until the user closes it. So does a failed export.
- "More" opens the last saved file, also after the message is gone.
- The progress of an export, with its cancel button, is visible in landscape wherever the controls are scrolled to.

**A6. The picture:**

- Pinch to zoom, like a photo, on the normal screen and in full screen. One finger moves the zoomed picture. The zoom
  stays until it is undone or reset. It changes only the view.
- A handle below the video resizes it. It snaps to a few sizes and remembers the choice.
- Full screen: only the video, turned where that helps, with the timeline at the bottom, which can be scrubbed and
  pinched. A bar has play, frame steps, set start and set end, can be moved by a small handle and remembers its place. A
  tap on the picture hides or shows the controls.

**A7. Waveform and small pictures** on the timeline. Each can be turned off.

- Made in the background, for the part on screen only, on a thread of their own. Opening a video, stepping and playing
  do not get slower.
- Kept in the cache folder, at most 64 MB together; what was not used for the longest time goes first. File names there
  say nothing about the videos.
- The waveform shows the track that is heard, after shift, gain and channel changes, as it will be exported.
- The small pictures come from keyframes near their place and are a guide only. The still picture stays the exact one.

**A8. Snapping.** While the user drags a marker or a segment, it snaps to cuts, markers, named markers and the position
when it comes near, with a short vibration. So markers and segments can be dragged on the timeline, which is new. It can
be turned off, and moves nothing that the user does not drag. A marker is dragged by a grip, a segment after a long press.
A segment that is dropped inside another one splits it, and the app says so before the finger is lifted.

**A9. The app's own media picker.**

- It shows the videos the app may see, newest first, with small pictures, length and name, and more than one can be
  chosen. "From gallery" and "From files" stay.
- Android asks when the user first opens the picker, not at the start: all, some (Android 14 and newer) or none. With
  some, "Allow more videos" opens Android's selection again. Its dialog never appears without a tap. On Android 10 to 13
  it is all or nothing, and that button is not shown.
- The app checks the access each time it returns to the screen and stores nothing about it. If a video can no longer be
  read, the user locates it, as today.
- **Videos only.** Audio files need another permission, which has no limited form, and are added rarely. "From files" is
  enough for them.
- **Google Play, checked on 24 December 2026:** its
  [rule](https://support.google.com/googleplay/android-developer/answer/14115180) allows this permission only if the
  system's picker is not enough for the core of the app. It names gallery apps, not video editors, and asks for a
  declaration in any case. So this app **probably does not qualify.** It is released on GitHub, where the rule does not
  apply, so the picker is built. Keep it in one place, so that a version for Google Play can leave out the permission
  and the button and lose nothing else.

**A10. Small things.** The export settings have a name field, filled in with the original file's name; an existing file
is never overwritten, and characters that Android does not allow are replaced where the user can see it. "About and
licenses" says that Avidemux inspired this app, that none of its code is used, and links to https://avidemux.org.

**Part A is done when:**

- Every function of the 0.3.0 screen can still be reached, in portrait and landscape.
- The picture is larger than in 0.3.0, or fills the width or height of the screen. A desktop test measures this for a
  16:9 and a 9:16 video on 360 x 800 dp and 800 x 360 dp, with default settings, paused, no message, the same fixed
  system bars and no cutout. The 0.3.0 sizes are measured before the work starts and stand in the test.
- "Set start" at frame 4 and "Set end" at frame 6 mark frames 4 and 5, in either order and at every zoom.
- Videos open with full, limited and no access. Taking the access away in Android's settings neither crashes the app nor
  loses the edit.
- The waveform shows the beeps of a test clip at their place, also after a cut and with a shifted track.

## Part B: formats

`docs/formats.md` holds the list: containers against video codecs with bit depth, and against audio codecs. Its three
checks for outputs (FFmpeg, Android finds it, the phone plays it) decide what is offered. "Untested" is allowed only if
the test phone lacks the hardware. The list counts phones, but does not name them.

**B1. Inputs:** FLV, ASF (WMV), MPEG-PS (MPG, VOB) and MXF. Never guess times from a bitrate. If only some frames cannot
be decoded, the preview says which, and the rest can still be edited. If there is no decoder at all, the file is refused
when it is opened, with the codec's name. Never show another frame instead.

**B2. Image sequences** of PNG, JPEG, WebP, BMP and TIFF. The user picks a folder; the app lists its numbered series,
ordered by number, and shows missing numbers before adding one. The user sets the frame rate, 25 is filled in. The first
image sets the size; others are fitted without cropping, and the app says so. Only a few images are open at a time.
Exports always re-encode.

**B3. Outputs:** MOV, FLV, TS, PS, and raw H.264 and HEVC. Raw streams are Annex B, video only, for other programs. They
need only the check of frames and their order, the app says before the export what they lack, and they go to
`Download/AvidmuxPort`. That folder needs the same care for unfinished files as the others.

**B4. Rotation and aspect ratio without re-encoding,** set in the output file, only where the container can store it,
with a warning that some players ignore it.

**B5. Media information:** container, codecs, color, HDR data, tracks, chapters, and private data (B7).

**B6. Chapters and subtitles.** Named markers can be saved as chapters in MP4, MOV and MKV, and chapters of an opened
video become named markers. SRT and ASS files and text subtitles inside a video become a track that the viewer can turn
off, where the container can store it. They follow the cuts. If ASS styles are lost, as in MP4, the app says so first.
Picture subtitles are named and left out.

**B7. Private data.** The export settings list what was found (place, date, title, comment and others) and let the user
remove it. Look into tracks, data tracks and attached pictures too. **The place is left out by default, the rest is
kept.** A video that is passed on should not show where its owner lives, and nobody notices that it does. The export
settings show this line without a tap whenever there is a place, with a switch to keep it.

**B8. GIF and animated WebP** of a short part, with size, frame rate, repeats and the expected size, and a suggested
limit for the length. **Contact sheet:** one JPEG or PNG with exact frames in a grid, with columns, rows and, if wanted,
times.

**Part B is done when** every entry of `docs/formats.md` is offered with its checks passed, or marked "no" or "untested"
with the reason.

## Part C: encoder settings

- **C1. Controls:** codec, bitrate or quality, keyframe interval, resolution. Defaults can be saved.
- **C2. Encoders:** the phone's own, and in software x264, x265 (8 and 10 bits), SVT-AV1 and libvpx for VP9, if license
  and version allow it when the part starts. AV1 and VP9 use the phone's encoder where it has one. H.264 stays 8-bit,
  with today's warning. The others keep 10 bits and the color tags, tested with a 10-bit HDR clip. What an encoder
  cannot keep is shown before the export.
- **C3. How close the bitrate must be:** for at least 10 seconds of moving pictures, the average is within 10 % of the
  chosen one in software and within 15 % with the phone's encoder. It may be lower if the picture needs less.
- **C4. Two passes** for x264, x265 and VP9. Their files go to the cache folder, one name per export, and are deleted
  when the export ends in any way and when the app starts.
- **C5. Target file size.** The file is never larger than the target. Two passes in software are the exact way. With the
  phone's encoder the first try aims 3 % below. If the result is too large, the app encodes again with a bitrate lowered
  by what was too much, at most twice, and shows this. If that fails too, it deletes the file and says so. If the
  picture would become too poor, it says so before and suggests a smaller resolution. **Measured on 24 December 2026,**
  with 1080p clips of 3, 12 and 60 seconds: the phone's encoders are within 1.1 % at 4 and 12 Mbit/s, and HEVC also at
  1 Mbit/s. H.264 makes at least about 0.035 bits for each pixel, 2 Mbit/s at 1080p, whatever it is asked for. The 3 %
  stay. Below that limit, the app suggests HEVC, x264 or a smaller resolution.
- **C6. Compare original and export** at the same frame, with a line to drag between them, zoomed together, as long as
  both files can be read.
- **C7. App size:** the FFmpeg libraries were 9.5 MB (stripped, uncompressed) before this phase. Measure each new
  encoder. If all together pass 25 MB, the user decides. **Measured:** 24.5 MB with all four.

**Part C is done when** each encoder offered passes the checks of Part B in its containers, and the file shows the
chosen codec, resolution and keyframe interval.

## Part D: hardware decoding for exports

- **Measure first,** with whole exports: time, and battery use without the charger. If Hardware is neither faster nor
  easier on the battery, leave it out, write down the numbers and stop here.
- The user picks Hardware or Software in the export settings, and the choice is remembered. Software is the default.
  Previews and frame grabs always use software.
- Hardware is offered only if the phone decodes codec, profile, size and bit depth of every file in the edit and gives a
  memory layout the app knows. Otherwise it is shown as unavailable, with the reason.
- **Same result:** compared before encoding, in YUV, after bringing both to one layout. Number, order, times, visible
  size and bit depth of the frames are identical. H.264, HEVC, VP9 and AV1: every sample is identical. MPEG-2 and MPEG-4
  Part 2: in every frame, no sample differs by more than 4 of 255, and the average difference of each plane is at most
  0.5. Color tags always come from the file.
- **Self-check** before a hardware export: 24 frames from the first keyframe that is needed, and 24 from the keyframe
  nearest to the middle of the part used, of each file. A difference makes Hardware unavailable for this decoder, codec
  and bit depth until Android or the app is updated.
- If hardware decoding fails or gives the wrong number of frames, stop, delete the unfinished file, explain, and offer
  Software for this export only. Never switch silently. The log records codec, size, decoder and error.

**Part D is done when,** for each codec and bit depth that the test phone decodes in hardware, both choices give the
same result, a forced failure leaves no file and offers Software, and a forced difference is caught.

## Out of scope for this phase

Filters, cropping, DRC, equalizer, tempo and pitch, mixing tracks (Phase 5); layers, larger projects, batch work, smart
cut, scripting, add-ons, accounts, ads, analytics and network access. Burned-in subtitles. Text stays in English.

## Stack, architecture and license

- **As before:** Kotlin, Jetpack Compose, Material 3, one activity, ViewModel and StateFlow, minSdk 29. FFmpeg through
  the JNI layer in `engine/`, which has no user interface. Media3 only for playback. Files reach the engine as file
  descriptors.
- Settings that are not part of an edit (layout, snapping, defaults for exports) get one small store of their own. Edit
  data belongs to `Draft`.
- FFmpeg and its libraries come only from `engine/ffmpeg/build.sh`: official source, pinned version, checked checksum,
  arm64-v8a, 16 KB pages, `--enable-gpl --disable-nonfree`. Add each new component to its lists, so its presence is
  checked. When it changes, let it also write the checksums of itself and the patches into `BUILD_INFO.txt`, and let
  `phone_tests.py` compare them, as `docs/phase-check.md` asks.
- Memory use must not grow with the length of the video, the number of images or the zoom of the timeline.
- The app is **GPL-3.0-or-later.** Check the license of each new library in the version used, and add it to `NOTICE.md`,
  the license screen and its source links.

## Testing and definition of done

- Unit tests for every change of the edit model, both project versions before, and undo. Desktop tests of the screen in
  portrait and landscape, with turning in the middle.
- `testclips/make.py` makes a clip for each new input, with the frame number in the picture and a beep each second.
- On the phone: each offered output is written, found and played there; the picker with all three kinds of access; the
  settings of each encoder.
- Codecs need the real phone.
- **Nothing in the project names the user's phone** by make or model: not files, commits, releases or test reports.
  Android's version is enough.
- Write `docs/phase-4-checks.md` like `docs/phase-3-checks.md`. Bugs go to `BUGS.md`, starting with number 20, and once
  fixed to `BUGS_FIXED.md`.
- Deliver version 0.4.0: both APKs, and a README with the known limits.

## Milestones (finish, verify and commit each before the next)

1. Measure the picture of 0.3.0 with a desktop test that stays in the project.
2. Two apps, R8, the release script with a throwaway key, the tests of the shipping APK, and the proof of the change of
   key. Ask the user to make the key; nothing else waits for it.
3. A1 and A2: the marker rule, named markers, project version 3.
4. A3, A4, A5 and A10: rows, "Go to…", messages, name field, Avidemux.
5. A6: zoom, handle, full screen.
6. A7 and A8: waveform, small pictures, dragging and snapping.
7. A9: the media picker.
8. Part A on the phone. **Ask the user which of Parts B, C and D they want now.** Mark the others as moved, here and in
   `ROADMAP.md`.
9. Part B: FFmpeg build and inputs (B1), then image sequences (B2).
10. Part B: outputs, rotation and aspect ratio (B3, B4).
11. Part B: information, private data, chapters and subtitles (B5 to B7).
12. Part B: GIF, WebP and contact sheet (B8), and the complete table on the phone.
13. Part C: measure the phone's encoder and the size of each new one, then the encoders and controls (C1 to C4, C7).
14. Part C: target size and comparing (C5, C6).
15. Part D: measure, then build it or leave it out.
16. Full test run on the phone, `docs/phase-4-checks.md`, README, version 0.4.0.
17. The design check in `docs/design-check.md`. It also takes up decisions 20 and 31, which wait for a measurement.
18. The phase check in `docs/phase-check.md`, the last step of every phase, with both APKs. Only this check marks the
    phase as done in `ROADMAP.md`. Then ask the user before pushing, merging and releasing.

Report honestly. If something does not work on the phone, say so and show the error. Do not mark a feature done because
it compiles.
