# Task: Phase 2, real editing

Extend the working Android video editor in this folder from single trims and inserts to editing a list
of segments. The app follows Avidemux's copy-or-re-encode model. It is a new app, not a code port.

Build only what this file asks for. `ROADMAP.md` shows what comes later. The Phase 1 brief is in git
history (`git show c87843e:BUILD_PROMPT.md`).

## What exists already: keep it working

| Feature | Rule that must not change |
|---|---|
| Lossless trim | Only allows clean cuts, snaps to them and shows the snapped times before export |
| Frame-exact trim | Keeps exactly the chosen frames, first and last included |
| Insert with re-encode | Fits a clip of any size into the main video's frame without cropping |
| Frame grab | Exact frame as PNG at source size and bit depth, up to 300 frames at a time |
| Background export | Foreground service with progress and cancel; nothing half-finished is left behind |

Also in place: the FFmpeg 9.1 build script, the frame index, exact still previews, ExoPlayer playback,
quality warnings and the license screen. All Phase 1 tests must still pass at the end of every milestone.

`Edit` in the engine already holds a list of segments, and both exporters loop over it. Two things
still assume one file: `copySegments` refuses segments from different sources, and the player only plays
the original file.

## Features to build

### 1. Fixes to what exists

- **MP4 index at the start.** Write the `moov` atom before the media data, so a video can start playing
  while it downloads. FFmpeg's `faststart` reopens the output by name, which does not work with our file
  descriptor I/O as it stands; supply an `io_open` callback or do the move ourselves. It must respect
  cancel, show progress and check for enough free space. Remove the README limitation afterwards.
- **Copy audio in frame-exact exports.** When every segment comes from the same source and the container
  accepts the audio codecs, offer "Keep original sound" (default) or "Convert to AAC". Copied audio can
  only be cut at packet edges; keep the error under 50 ms at every cut. Otherwise use AAC and say why.
- **Markers in the wrong order.** Setting the start after the end, or the end before the start, swaps
  the two markers instead of shrinking the range to one frame.
- **JPEG frame grab.** Offer JPEG next to PNG, for one frame or a range. PNG stays the default. JPEG is
  8-bit; for deeper or HDR sources, say what is lost before saving.
- **"Open with" and Share.** Accept videos through `ACTION_VIEW` and `ACTION_SEND`, and several through
  `ACTION_SEND_MULTIPLE`. Never discard unsaved edits without asking.

### 2. Timeline editing

- Show the segments as a timeline. The start and end markers now select a part of the edited result.
- Cut, copy, paste, delete, reorder, and "keep only the selection" (the old trim).
- Append one or several files, chosen together in the file picker.
- Insert a file or the clipboard at any frame.
- Undo, redo and reset to source. Removing the whole video is refused.
- Zoom and pan the timeline, so single frames can be hit by finger in a long video.
- Play the edited result with sound, across cuts and across files. Still frames remain the exact
  reference. If the phone cannot play a source, editing still works.

### 3. Navigation

- First and last frame, go to a typed time, jumps of 1, 2, 4 and 60 seconds.
- Go to start marker, end marker, previous and next cut point.
- Previous and next black frame, with progress and cancel.

### 4. Lossless export of many segments

- Copy mode works for any segment list whose cuts are all clean. For each cut that is not, show where it
  is and offer to move it to the nearest clean point. Never move a cut without showing it.
- **Lossless insert and append,** in this order:
  1. *Identical* codec, resolution, rotation, codec configuration (SPS/PPS, plus VPS for HEVC), color
     info and audio format: plain copy. Finish and test this case first.
  2. *Same* H.264/HEVC codec, profile, bit depth, resolution, rotation, color and audio format, but
     *different parameter sets*: copy, writing each segment's parameter sets in-band at its first
     keyframe (including when switching back), with the correct codec tag (`avc1`/`hev1` in MP4; not `avc3`, in which Android finds no video). Verify
     that the output decodes fully on the phone, and warn that some players may not handle it.
  3. Anything else: refuse, name the property that differs and offer re-encoding.

### 5. Projects

- Save and reopen a project: sources, segments, markers and export choices. Use a versioned format that
  refers to frames by index and to sources by URI, name, size and frame count.
- Take persistable read permission for picked files. Shared files often give only temporary access; say
  so when saving. If a source is missing or has changed, ask the user to locate it. Never guess.
- Recover the session after a crash or after Android kills the app.
- Recent files and projects, with a way to clear the list.
- A diagnostic log the user can share from the information screen: app version, phone model, codecs,
  errors. No file names, paths, locations or media content. Nothing is sent unless the user shares it.

### 6. Smart cut (experiment)

Frame-exact trim that re-encodes only the frames around each cut and copies the rest. The phone's encoder
may not produce a stream that fits the source, so prototype it for H.264 first and test on several
phones. Ship it only if the result decodes without errors on all of them. If it fails, write down what
failed and leave it out; Phase 2 can still be finished.

## Out of scope for this phase

Audio editing, new formats and encoder settings, filters and HDR conversion, batch work (see
`ROADMAP.md`). Also scripting, accounts, ads, analytics and network access. Text stays in English.

## Stack

- **App:** Kotlin, Jetpack Compose, Material 3. Single activity, ViewModel + StateFlow. minSdk 29.
- **Engine:** FFmpeg libraries through a small C/C++ JNI layer. Never run an ffmpeg binary.
- **Playback only:** AndroidX Media3 ExoPlayer.
- Storage Access Framework or the photo picker for input, MediaStore for output. Files reach native code
  as file descriptors. Every input must be seekable.
- FFmpeg comes only from `engine/ffmpeg/build.sh`: official source, pinned version, checked checksum,
  arm64-v8a, 16 KB page alignment, `--enable-gpl --disable-nonfree`. Add any new component to the
  script's lists so its presence is checked. No x264 or x265 in the app yet.

## Architecture

- `engine/` has no UI code. `app/` holds the Compose UI.
- **Frame index:** all stepping, snapping and cutting uses the real packet timestamps. Never compute
  positions from a nominal frame rate. Do not trust the keyframe flag alone for cut points.
- **One edit model:** loaded sources plus an ordered list of segments. Every operation is a pure function
  from one list to the next, so undo keeps older lists and tests need no phone. Exporters work on the
  list, not on special cases.
- The timeline maps each edited frame and time to a source frame, and back. Preview, playback, markers
  and export all use that one mapping.
- Sources stay open while the edit, the clipboard, the undo history or a running export needs them.

## Rules for the stream-copy path

- Copy compressed packets unchanged, apart from container-level bitstream conversion and the parameter
  sets described above. No decoder or encoder may be involved in producing the output.
- Preserve rotation, color metadata and B-frame timestamps. Output timestamps must be monotonic.
- A segment may only start on a frame a decoder can start from cleanly, and ends just before a keyframe
  or at the end of its file. For open GOPs, drop or reject leading frames that refer to data before the
  cut.
- Trim and offset audio by timestamp. A/V drift at any cut or join must be under 50 ms, and must not add
  up over many cuts.
- Never silently fall back to re-encoding.

## Rules for the re-encode path

- Output keeps the main video's resolution, color information and bit depth, with a bitrate at least
  equal to the source's. If the phone cannot do that, tell the user before export and let them cancel.
- Clips from other files are fitted into the main video's frame with their own timing, and their audio is
  converted to the main format. A clip without audio gets silence.
- Exports keep decoding in software in this phase. Phase 4 adds a hardware or software choice.

## Rules for frame grabs

- Decode in software to the exact frame. Use the stream's color matrix and range. Apply rotation.
- PNG: 8-bit for 8-bit sources, 16-bit for deeper ones, HDR values and color metadata kept.

## License

The app is **GPL-3.0-or-later**. Check that each new dependency is compatible, and add it to `NOTICE.md`
and the license screen. Avidemux may be read as a reference. If any of its code is reused, first confirm
that the file's license allows GPL-3, keep its copyright notices and say which files came from it.

## Testing and definition of done

- Unit tests for every edit operation, undo and redo, time mapping, marker swapping and project files.
- Extend `testclips/make.py` with pairs for lossless joins: identical settings, different parameter sets,
  and one mismatch per property (size, codec, rotation, color, audio format).
- Instrumented tests on a real phone:
  - Copy exports with several cuts: hashes of the output's video packets match the sources (normalize
    bitstream format, ignore added parameter sets).
  - Re-encoded exports: the frames, their order and the count match the segment list.
  - Audio stays in sync at every join, including a list of at least 20 cuts.
  - Copied audio in a frame-exact export has the same packets as the source.
  - The MP4 index comes before the media data, and cancelling during that step leaves no file behind.
  - A project reopens to the same edit after the app is killed; a missing source is reported.
  - Files opened through "Open with" and Share work.
  - Every output decodes from start to finish without errors.
- An emulator result does not count for codec behavior. If no phone is connected, finish what you can,
  then say exactly which tests were not run.
- Deliver a debug APK, its path and an updated README with known limitations.

**Phase 2 is done when** a multi-cut edit exports losslessly and reopens from a saved project.

## Milestones (finish, verify and commit each before the next)

1. Fixes to what exists, "Open with" and Share.
2. Edit operations, undo and redo in the engine's edit model, with unit tests.
3. Timeline UI, append and insert, playback of the edited result.
4. Navigation and black-frame search.
5. Lossless export of many segments from one file, then from files with identical settings.
6. Lossless joins with different parameter sets.
7. Projects, crash recovery, recent files, diagnostic log.
8. Smart cut experiment, then the APK and README.

Report honestly. If something does not work on the phone, say so and show the error. Do not mark a
feature done because it compiles.
