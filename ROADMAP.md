# Long-term roadmap

Goal: bring the useful parts of Avidemux's feature set to Android, as a new app rather than a code
port. Each phase ships a working app. Start a phase only when the one before it passes on a real phone.

`BUILD_PROMPT.md` covers the current phase, Phase 3. Lists of FFmpeg features and licenses below should
be checked against the FFmpeg version actually built.

## Last step of every phase: the phase check

Every phase ends with the check in [docs/phase-check.md](docs/phase-check.md): connect a real phone, test
everything the phase asks for, note and fix bugs, and repeat until a full round finds none. Only then is the
phase marked "done" here. Every new `BUILD_PROMPT.md` must list it as its last milestone.

**The design check comes just before it:** [docs/design-check.md](docs/design-check.md) questions why things were done
the way they were and whether there is a better way: faster, lighter on memory and battery, simpler or cleaner. The
phase check then tests what it changed. Every new `BUILD_PROMPT.md` must list it as the milestone before the last.

**Landscape too:** in every phase, everything must work properly in landscape mode as well as portrait. The
phase check ends by testing this.

## Phase 1: the four basics (built)

Lossless trim, frame-exact trim, insert with re-encode, frame grab, background export.
Formats: MP4, MOV, MKV, TS and AVI in; MP4 and MKV out. See `README.md` for known limitations.

## Phase 2: real editing (done, 23 December 2026)

All tests pass on a Xiaomi 23049PCD8I (Snapdragon 7+ Gen 2, Android 17), version 0.2.2. `docs/phase-2-checks.md` lists
what shows that each requirement is met, and `BUGS.md` the bugs found on the way.

Known limits (`README.md` has all of them):

- Tested on one phone only. Encoders and decoders differ between phones.
- Smart cut stays an experiment outside the app until it has passed on several phones.
- Some players may not handle joins of videos with different settings. The app warns about them.
- Files with open groups of pictures may have few or no places for a lossless cut.

- Fixes to Phase 1: MP4 index at the start of the file, original sound kept in frame-exact trims, markers
  swapped when set in the wrong order, JPEG frame grabs.
- "Open with" and Share support.
- Segment list shown as a zoomable timeline: cut, copy, paste, delete, reorder, append several files.
- Playback of the edited result.
- Start and end markers, undo and redo, reset to source.
- Time jumps, jump between cut points, black-frame detection.
- Lossless insert and append: files with identical settings first, then files with different parameter
  sets. Anything else is refused with the reason.
- Save and reopen a project, crash recovery, recent files, shareable diagnostic log.
- **Smart cut, as an experiment:** re-encode only the frames around each cut and copy the rest. It ships
  only if it works on several phones. Not in the app; see `docs/smart-cut.md`.

**Done when:** a multi-cut edit exports losslessly and reopens from a saved project.

**Last step:** the [phase check](docs/phase-check.md).

## Phase 3: audio

- Pick, keep or remove audio tracks; track language labels.
- Save only the audio track, copied without re-encoding where a suitable file type exists.
- Add external audio files.
- Time shift, gain, normalize, resample, channel mixing and remapping.
- Audio-only re-encode while video is copied (AAC, AC3, FLAC, PCM; Opus and MP3 with extra libraries).
- Later: compression (DRC), 3-band EQ, tempo and pitch change.

**Done when:** audio stays in sync through a multi-segment export with a shifted track.

**Last steps:** the [design check](docs/design-check.md), then the [phase check](docs/phase-check.md).

## Phase 4: formats and encoder settings

- More inputs: FLV, ASF, MPEG-PS, MXF, image sequences.
- More outputs: MOV, FLV, TS, PS, raw streams.
- **Change rotation or aspect ratio without re-encoding,** by setting it in the output file. Warn that some
  players ignore it. Offer only what the chosen container can store.
- **Decoder choice for exports: Hardware or Software.** The user picks in the export settings, and the
  choice is remembered.
  - Software is the default: exact and the same on every phone. Hardware should be faster and use less
    battery; measure this before the app claims it.
  - Offer Hardware only if the phone can decode the file's codec, profile, size and bit depth. Otherwise
    show it as unavailable, with the reason. In an edit with several files, check each one.
  - If hardware decoding fails or returns the wrong number of frames, stop, explain and offer to export
    again with Software. Never switch silently.
  - Previews and frame grabs always use software, so they stay exact.
  - The phone's decoders (`*_mediacodec`) are already in the FFmpeg build, but the engine does not use
    them yet. Test that both choices give the same frames, order, timing, colors and 10-bit depth.
- Encoder controls: codec, bitrate or quality, keyframe interval, resolution.
- Saved defaults for export settings.
- **Choose the name of the exported file.** The export settings show a name field, already filled in with the
  original file's name, so the user can change it or export right away. Never overwrite an existing file.
- x264 and x265 software encoding as a slower, more controllable choice, including two-pass.
- AV1 and VP9 encoding (hardware where the phone has it, software otherwise).
- Media information screen (codec, color, HDR metadata).
- **A bigger video picture,** without losing any function. Build in this order:
  - Fewer rows of buttons: time jumps move into "Go to…", timeline zoom buttons into "More", audio becomes an
    icon, and the marked part is shown beside the current time. A "Show all controls" setting, off by default,
    brings the full rows back.
  - "Go to…" opens a panel instead of a pop-up list. It holds the time jumps and everything the list has today.
    It covers only the controls, so the video stays visible, and it stays open until the user closes it, so
    that they can jump several times in a row.
  - Full screen: only the video, turned to fill the screen where that helps. The timeline stays at the
    bottom and can be scrubbed. A bar has play, frame steps, set start and set end. A tap on the picture hides
    or shows the controls.
  - Pinch to zoom into the video, like a photo, on the normal screen and in full screen. Pinch the other way
    to zoom out; one finger moves the zoomed picture. The zoom stays until the user zooms out or resets it.
    It changes only the view, never the export; cropping is a filter in Phase 5.
  - Drag a handle below the video to resize it. It snaps to a few sizes and remembers the choice.
  - Make the full-screen bar movable by a small handle. It remembers its place. Full screen only.
  - Pinching the timeline zooms it, as the zoom buttons do. This already works on the normal screen; keep it
    and make it work in full screen too.
- **The "Saved to" message goes away by itself.** Today it stays after an export until the user dismisses it,
  and it shrinks the video the whole time. It should close on its own and never make the video smaller.
- **Mention the original Avidemux in the app,** on the "About and licenses" screen, with a link to
  https://avidemux.org. Say that it inspired this app, and that none of its code is used (if still true).

**Done when:** each offered format and codec pair passes an automated export-and-decode test, with both
decoder choices where the phone supports them.

**Last steps:** the [design check](docs/design-check.md), then the [phase check](docs/phase-check.md).

## Phase 5: video filters

- First: crop (with automatic black-border detection), resize, rotate, flip, pad, frame-rate change,
  deinterlace, fades.
- **HDR to SDR conversion:** for whole videos, for HDR clips inserted into normal video, and for JPEG frame
  grabs. This replaces today's warning about wrong colors. Never apply it without telling the user.
- Then: speed change (with matching audio), area blur, logo removal, still image, color adjust, color
  lookup tables (LUT files), sharpen, denoise, logo and image overlay, burned-in subtitles (libass, which
  needs a font that ships with the app or comes from the phone).
- Then: apply a filter to a time range only; before/after preview.
- Last: stabilizer, and GPU processing for filters too slow on the CPU.

Any filter forces a video re-encode. The app must say so.

**Done when:** a filter chain previews and exports with matching results.

**Last steps:** the [design check](docs/design-check.md), then the [phase check](docs/phase-check.md).

## Phase 6: batch work

- Job queue that runs in the background.
- Export presets, including filter chains.
- Apply one saved edit or preset to many files.

Android 15 and newer limit background exports to about 6 hours a day. The queue must pause, say why and
continue when the user opens the app again.

**Done when:** a queue survives the app being closed and reports each job's result.

**Last steps:** the [design check](docs/design-check.md), then the [phase check](docs/phase-check.md).

## Not planned

Not possible or not allowed on Android:

| Avidemux feature | Why not | Instead |
|---|---|---|
| Downloadable plugins | Google Play does not allow apps to download native code | Features built in |
| AviSynth, VapourSynth and avsproxy inputs | They depend on desktop programs | None |
| NVENC, VA-API, VDPAU, DXVA2, VideoToolbox | Desktop or Apple only | Android MediaCodec |
| Desktop audio output devices | Android handles output | None |
| FDK-AAC encoder | Its license conflicts with the GPL | FFmpeg's AAC encoder |

Possible, but left out by choice:

| Avidemux feature | Why not | Instead |
|---|---|---|
| Saving with cuts that are not clean | Avidemux warns, but the file glitches | Snapped cuts or re-encoding |
| TinyPy scripting and command line | Little use on a phone | Project files and presets |
| DVD, VCD, SVCD and PSP presets | Outdated devices | Export presets |
| AVI and M2TS output | AVI suits H.264 and HEVC badly; M2TS is niche | MP4, MOV, MKV, TS |
| FFV1, HuffYUV, UT Video, MJPEG, DV, Xvid, MPEG-2 encoding | Huge or outdated files that most phones cannot play | H.264, HEVC, AV1, VP9 |
| Inverse telecine, field tools, deband | Few phone users have such files | Deinterlace filter |
| AI upscaling | Very slow and hot on a phone | Resize filter |
| Video scopes | Need more screen space than a phone has | None |
| Joining numbered split files automatically | The Android file picker does not show neighboring files | Select several files to append |
| Artistic filters, 360 flattening | Low value | On request |
| Translated interface | English only for now | None |

## License

Open source, GPL-3.0-or-later. x264, x265 and FFmpeg's GPL filters (for example `eq`, `hqdn3d` and
`delogo`) can be used. Anyone who receives the app must be offered its source.

Patent licensing for codecs is separate from the GPL and worth checking before wide distribution.
