# Task: Phase 3, audio

Give the Android video editor in this folder control over its audio tracks: which ones an export holds, what
is done to them and how they are saved. The app follows Avidemux's copy-or-re-encode model. It is a new app,
not a code port.

Build only what this file asks for. `ROADMAP.md` shows what comes later. Earlier briefs are in git history:
Phase 2 is `git show c879d2a:BUILD_PROMPT.md`, Phase 1 is `git show c87843e:BUILD_PROMPT.md`.

## What exists already: keep it working

| Feature | Rule that must not change |
|---|---|
| Lossless export | Clean cuts only. Cuts that would move are shown first. Video packets are copied unchanged |
| Joins without re-encoding | Different parameter sets go in-band, with a warning. MP4 tags are `avc1`/`hev1`; Android does not read `avc3` |
| Frame-exact export | Exactly the chosen frames. Original sound kept if possible, else AAC with the reason |
| Timeline, undo, projects, session recovery | An edit reopens exactly as it was, including projects saved by version 0.2.2 |
| Frame grabs, black-frame search, background export | Unchanged. Nothing half-finished is left behind |

All earlier tests must still pass at the end of every milestone. An edit whose audio settings were never
touched must export as it does today: same tracks, same copied packets, same choices offered.

How the engine handles sound now:

- `SoundCopy` copies packets, lines each segment up with its picture again and writes every track of the
  source. All sources must have the same tracks.
- `AudioReader` decodes one track of a segment to float samples from its first frame on, with gaps as silence.
- `reencode.cpp` encodes one AAC track per track of the main video. A clip with fewer tracks supplies its last
  one; a clip without sound is silent. Formats with more than 6 channels become stereo.
- `Edit.sound` is one choice for all tracks, and applies only when the picture is re-encoded.
- `joinProblem` refuses a lossless join for any audio difference, even if the pictures fit together.

Places that will go wrong unless they are changed:

- `History.edit` and `History.look` compare timelines only, so a change to audio settings would get no undo step.
  `EditorState.hasUnsavedEdits` would miss it as well.
- Videos are closed when no segment, undo step or clipboard needs them. Added audio files need the same care.
- `Source` requires a video track, so it cannot open an audio file.
- `ExportManager.cleanUp` looks for unfinished files among videos and pictures only.

## Features to build

### 1. Audio settings as part of the edit

- An edit gets an ordered list of output tracks. Each has a source, a language, a default flag and its
  processing (sections 3 and 4). The source is a track number of the videos on the timeline, or an added file.
- The settings belong to `Draft`. Undo, redo, reset, session recovery and projects cover them.
- All changes are pure functions with unit tests, like the timeline operations.
- Until the user changes something, the list follows the main video's tracks.
- Raise the project version to 2. Version 1 files still open, with untouched audio settings.

### 2. Choosing tracks

- An audio screen or sheet lists the tracks with codec, channels, sample rate and language.
- Keep, remove, reorder and duplicate tracks. With no tracks left, the export has no sound; say so.
- Set the language from a searchable list, and choose the default track. MP4 needs three-letter ISO 639-2
  codes. Unknown stays "undetermined".
- If a clip lacks a track, keep today's rule and show which of its tracks is used, or that it will be silent.

### 3. Added audio files

- Add one or several files: MP3, AAC, M4A, FLAC, WAV, OGG/Opus, AC3 and MKA, or the audio of another video.
- An added file starts at the beginning of the **edited** video and runs on across cuts. Editing the timeline
  does not cut it. Say so in the interface. What is missing at the end is silence; what is too long is cut off.
- When only the marked part is exported, the file's matching part is used.
- Index audio files by their real packet timestamps. Never seek by an estimated bitrate; variable-bitrate MP3
  would drift. Respect encoder delay and padding where the file states them.
- Projects refer to added files by URI, name, size and exact length. Missing or changed files have to be
  located, as for videos. Take lasting read permission, or say that it is temporary.

### 4. Processing per track

- **Time shift** in milliseconds, positive for later. For a video's own track, shift the sound against its
  picture in the *source*: at each cut, read the sound from the shifted source position, so that nothing from
  a removed part is heard. An added file is shifted on the edited timeline.
- **Gain** from -30 to +30 dB.
- **Normalize:** find the highest peak of the exported part, then set the gain so that it reaches -1 dBFS.
  Show progress, the measured peak and the resulting gain, and allow cancel. Measure again when the edit has
  changed. Silence is left alone.
- **Resample** to 32, 44.1, 48 or 96 kHz.
- **Channels:** mono, stereo and 5.1. Downmixing uses the standard coefficients and must not clip.
  Remapping chooses an input channel, or silence, for each output channel.
- Order: decode, remap or mix, resample, gain, encode. If samples were clipped, say so after the export.

A shift alone does not need decoding. Copy the packets if the container can hold the result, with the 50 ms
rule below. Gain, normalize, resample and channel changes require decoding; the interface must say so.

### 5. Audio encoding, with the picture copied or re-encoded

- Choose per track: copy, or convert to AAC, AC3, FLAC or PCM. Then Opus and MP3, through libopus and LAME.
- The choice works the same for lossless and frame-exact exports. A lossless export with a converted track
  still copies the picture. Name it accurately: "picture copied, sound converted".
- Copy is the default. If a track cannot be copied, give the reason and offer a conversion. Never convert
  without showing it.
- Bitrate for AAC, AC3, Opus and MP3, with a sensible default for the channel count. 16 or 24 bits for FLAC
  and PCM. Offer only rates and channel counts the encoder accepts.
- **Joins:** split `joinProblem` into picture and sound. If only the sound differs, allow the join
  with the picture copied and the sound converted. If the pictures differ, refuse as before.
- Offer a codec only in containers where it passes the test below. Start from this table, and correct it
  after checking the FFmpeg version built and Android's own reader:

| | AAC | AC3 | MP3 | Opus | FLAC | PCM |
|---|---|---|---|---|---|---|
| MP4 | yes | yes | yes | yes | yes | no |
| MKV | yes | no | yes | yes | yes | yes |

  Corrected after the first phone test (bug 8).

- Many phones cannot decode AC3. If this one cannot, warn, but allow it.

### 6. Saving only the audio

- Save one track of the edit, or of the marked part, as an audio file in `Music/AvidmuxPort`. The settings of
  that track apply.
- Copied without re-encoding where a file type fits: AAC to M4A, MP3 to MP3, AC3 and E-AC3 to their own files,
  FLAC to FLAC, Opus and Vorbis to OGG, PCM to WAV. Anything else goes to MKA. A cut FLAC file needs a
  correct length and no stale checksum in its header.
- Converted: M4A, MP3, FLAC, WAV, Opus or AC3.
- Runs in the background export with progress and cancel. Clean up unfinished files here too.

### 7. Hearing the result

- Playing the edit uses the audio settings: chosen track, shift, gain, channels and added files. The user picks
  which track to hear. Changes are heard without exporting.
- Prefer one implementation: let the engine produce the samples for preview and export alike, and hand them to
  ExoPlayer through a media source of our own. Try this early on the phone, before building the interface on it.
- Preview sound stays within 50 ms of the picture, also after seeking and across cuts. If that cannot be
  reached for some case, say so in the app and the README instead of hiding it.
- If the phone cannot decode a track but the engine can, the preview should now have sound.

## Out of scope for this phase

Compression (DRC), equalizer, tempo and pitch: they stay in the roadmap as later audio work. Also mixing several
tracks into one, fades, volume curves, waveforms, recording, separate cuts for sound and picture, opening an
audio file without a video, new video formats and encoder settings, video filters, batch work, smart cut,
scripting, accounts, ads, analytics and network access. Text stays in English.

## Stack

- **App:** Kotlin, Jetpack Compose, Material 3. Single activity, ViewModel + StateFlow. minSdk 29.
- **Engine:** FFmpeg libraries through a small C/C++ JNI layer. Never run an ffmpeg binary.
- **Playback only:** AndroidX Media3 ExoPlayer.
- Storage Access Framework or the photo picker for input, MediaStore for output. Files reach native code as
  file descriptors. Every input must be seekable.
- FFmpeg comes only from `engine/ffmpeg/build.sh`: official source, pinned version, checked checksum,
  arm64-v8a, 16 KB page alignment, `--enable-gpl --disable-nonfree`. Add the new demuxers, muxers, encoders,
  parsers and filters to its lists, so their presence is checked.
- Build LAME and libopus in the same script as static libraries, as dav1d is: pinned version, official source,
  SHA-256. No FDK-AAC (its license conflicts with the GPL). No x264 or x265 yet.

## Architecture

- `engine/` has no UI code. `app/` holds the Compose UI.
- Picture and sound are planned separately: each is copied or encoded. Avoid a separate exporter for each
  combination. The copy and re-encode loops should drive the same per-track sound writers.
- Shift, cuts and added files use one time mapping, shared by preview, normalizing and all exports.
- Positions come from real timestamps and sample counts. Never add up rounded durations.
- Process sound in blocks. Memory use must not grow with the length of the video.
- Files stay open while the edit, the undo history, playback or an export needs them.

## Rules for sound

- **Copied:** packets unchanged. The error at any cut is under 50 ms and does not add up. With a shift, measure
  against the shifted position. If a shift leaves a gap that players may skip, check on the phone; if sound and
  picture drift apart there, require conversion and say why.
- **Converted:** the content is within 5 ms of its exact place, encoder delay included. Segments join without
  gaps or repeated samples.
- Every track ends with the picture, within one packet.
- Never silently convert, drop, downmix or resample. Show it before the export.

## License

The app is **GPL-3.0-or-later**. Check LAME (LGPL) and libopus (BSD) in the versions used, and add both to
`NOTICE.md`, the license screen and its source links. Avidemux may be read as a reference. If any of its code is
reused, first confirm that the file's license allows GPL-3, keep its copyright notices and say which files came
from it.

## Testing and definition of done

- Unit tests for the audio settings: every operation, undo and redo, unsaved changes, time mapping with shifts
  and marked parts, project version 2 and a version 1 file.
- Extend `testclips/make.py`: an audio file for each input type, variable-bitrate MP3, a 5.1 clip with a
  different tone per channel, a quiet and a nearly clipping clip, and tracks with languages. The existing
  clips beep at every full second, which makes sync measurable.
- Desktop tests for the same engine code, and instrumented tests on a real phone:
  - The scenario that ends this phase: at least 20 segments from two videos and one shifted track, exported
    with the picture copied and again re-encoded. Every beep is where it belongs.
  - Picture copied, sound converted: video packet hashes match the source.
  - Copied and shifted tracks have the source's packets.
  - Each offered codec and container pair is exported, then decoded completely by FFmpeg. Android's
    `MediaExtractor` finds the track, and the phone's decoder reads it if it has one.
  - Gain, peak after normalizing, channel mapping and sample rate are measured in the output.
  - Languages, default flag, track order and removed tracks are right in the output.
  - Audio-only files open in Android's reader, have the right length and are cleaned up after a cancel.
  - An added variable-bitrate MP3 is still in sync at the end of a video of at least 10 minutes.
  - Preview: the samples given to the player match those of the export before encoding. Check sync by ear and
    eye as well.
- An emulator does not count for codecs. If no phone is connected, finish what you can, then say exactly which
  tests were not run.
- Write `docs/phase-3-checks.md` like `docs/phase-2-checks.md`, and add bugs you find to `BUGS.md`. Once fixed, their
  write-ups move to `BUGS_FIXED.md`.
- Deliver a debug APK as version 0.3.0, its path, and an updated README with known limitations.

**Phase 3 is done when** audio stays in sync through a multi-segment export with a shifted track, and the phase check
(milestone 11) has shown every other requirement of this file.

## Milestones (finish, verify and commit each before the next)

1. FFmpeg build with the new components, LAME and libopus. All old tests pass with it.
2. Audio settings in the edit model, undo, project version 2, with unit tests.
3. Separate planning of picture and sound: track selection, languages, and AAC with the picture copied, including
   joins where only the sound differs.
4. Preview through the engine. Settle this before the interface depends on it.
5. Time shift for copied and converted tracks, with the 20-segment sync test.
6. Gain, normalize, resample, channel mixing and remapping.
7. Added audio files, in preview, export and projects.
8. The other codecs, and saving only the audio.
9. Full test run on the phone, `docs/phase-3-checks.md`, README and APK.
10. The design check in `docs/design-check.md`: question why things were done the way they were, and make the
    improvements the user chooses.
11. The phase check in `docs/phase-check.md`, the last step of every phase. It asks the user to connect the
    phone when the desktop tests have passed. Only this check marks the phase as done in `ROADMAP.md`.

Report honestly. If something does not work on the phone, say so and show the error. Do not mark a feature done
because it compiles.
