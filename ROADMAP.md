# Long-term roadmap

Goal: bring the useful parts of Avidemux's feature set to Android, as a new app rather than a code
port. Each phase ships a working app. Start a phase only when the one before it passes on a real phone.

`BUILD_PROMPT.md` covers phase 1. Lists of FFmpeg features and licenses below should be checked against
the FFmpeg version actually built.

## Phase 1: the four basics

Lossless trim, frame-exact trim, insert with re-encode, frame grab.
Formats: MP4, MOV, MKV, TS, AVI.

**Done when:** every test in the build prompt passes on a phone.

## Phase 2: real editing

- Segment list shown as a timeline: cut, copy, paste, delete, reorder.
- Append several files.
- **Lossless insert:** insert a second video at a keyframe of the main video without re-encoding,
  reusing the lossless trim remuxer. Check compatibility before export:
  - Identical codec, resolution, rotation, codec configuration (SPS/PPS, plus VPS for HEVC), color info
    and audio format: plain copy.
  - Same H.264/HEVC codec, profile, bit depth, resolution, rotation, color and audio format but
    different parameter sets: copy, writing each segment's parameter sets in-band at its first keyframe
    (including when switching back to the main video), with the correct codec tag (`avc3`/`hev1` in
    MP4). Verify the output decodes fully on the device, and warn that some players may not handle it.
  - Anything else: do not attempt it. Explain which property differs and offer insert with re-encode.
  - Test by matching hashes of the output's compressed video packets against both sources (normalize
    bitstream format and ignore added parameter sets). A/V drift at any join must be under 50 ms.
- A/B markers, undo and redo, reset to source.
- Time jumps, jump between cut points, black-frame detection.
- Save and reopen a project; recover the session after a crash.
- **Smart cut:** frame-exact trim that re-encodes only the frames around each cut and copies the rest.
  Hardware encoders may not produce a compatible stream, so prototype it on several phones first,
  and compare with x264 and x265 (allowed under GPL).

**Done when:** a multi-cut edit exports losslessly and reopens from a saved project.

## Phase 3: audio

- Pick, keep or remove audio tracks; track language labels.
- Add external audio files.
- Time shift, gain, normalize, resample, channel mixing and remapping.
- Later: compression (DRC), 3-band EQ, tempo and pitch change.
- Audio-only re-encode while video is copied (AAC, AC3, FLAC, PCM; Opus and MP3 with extra libraries).

**Done when:** audio stays in sync through a multi-segment export with a shifted track.

## Phase 4: formats and encoder settings

- More inputs: FLV, ASF, MPEG-PS, MXF, image sequences.
- More outputs: FLV, TS, PS, raw streams.
- Encoder controls: codec, bitrate or quality, keyframe interval, resolution.
- x264 and x265 software encoding as a slower, more controllable choice, including two-pass.
- AV1 and VP9 encoding (hardware where the phone has it, software otherwise).
- Media information screen (codec, color, HDR metadata).

**Done when:** each offered format and codec pair passes an automated export-and-decode test.

## Phase 5: video filters

- First: crop, resize, rotate, flip, pad, frame-rate change, deinterlace, fades.
- Then: color adjust, sharpen, denoise, logo and image overlay, burned-in subtitles (libass).
- Then: apply a filter to a time range only; before/after preview.
- Last: GPU processing for filters too slow on the CPU.

Any filter forces a video re-encode. The app must say so.

**Done when:** a filter chain previews and exports with matching results.

## Phase 6: batch work

- Job queue that runs in the background.
- Export presets.
- Apply one saved edit or preset to many files.

**Done when:** a queue survives the app being closed and reports each job's result.

## Not planned

| Avidemux feature | Why not | Instead |
|---|---|---|
| Loadable plugins | Poor fit for Android app distribution | Features built in |
| TinyPy scripting and CLI | Little use on a phone | Project files and presets |
| AviSynth and VapourSynth inputs | Desktop frame servers | None |
| NVENC, VA-API, VideoToolbox, VDPAU | Desktop or Apple hardware | Android MediaCodec |
| Desktop audio output devices | Android handles output | None |
| Artistic filters, 360 flattening | Low value | On request |

## License

Open source, GPL-3.0-or-later. x264, x265 and FFmpeg's GPL filters (for example `eq`, `hqdn3d` and
`delogo`) can be used. Anyone who receives the app must be offered its source.

Patent licensing for codecs is separate from the GPL and worth checking before wide distribution.
