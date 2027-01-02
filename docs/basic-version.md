# Note: a small version for very basic use

The user asked for this note on 24 December 2026, so that a stripped-down version of the app can be made later. Nothing is decided or
planned yet. It says what each library does, how large it is, and what is lost without it.

## What takes the space

Nearly all of the space goes to the FFmpeg libraries in `engine/src/main/jniLibs`: **24.5 MB** without
compression, with the four encoders of Phase 4. In version 0.3.0 they had 9.5 MB, and that version could already cut, join and export.

Sizes are measured (24 December 2026). Those of libraries inside `libavcodec.so` come from the linker's map.

| Library | Size | What it does | Lost without it | Needed for basic use? |
|---|---|---|---|---|
| **FFmpeg** itself | about 9.5 MB | Opens the files, finds each exact frame, cuts and joins without quality loss, writes the new files | Everything | **Yes**, but it can be smaller, see below |
| **x265** | 6.6 MB | Makes HEVC video, slow and small | The choice of x265. The phone's HEVC encoder stays | No |
| **SVT-AV1** | 3.4 MB | Makes AV1 video | AV1 as a new format, on phones without a chip for it | No |
| **libvpx** | 1.8 MB | Makes VP9 video | VP9 as a new format, on phones without a chip for it | No |
| **dav1d** | 0.7 MB | Shows AV1 video | AV1 videos cannot be opened any more | Better keep it: many videos from the internet are AV1 |
| **x264** | 0.6 MB | Makes H.264 video, better than the phone's encoder | The choice of x264. The phone's H.264 encoder stays | No |
| **Opus** | 0.4 MB | Makes Opus sound | Opus as a new format. Opening and copying it still works | No |
| **libwebp** | 0.4 MB | Makes animated WebP pictures | Animated WebP. GIF still works | No |
| **LAME** | 0.2 MB | Makes MP3 sound | MP3 as a new format. Opening and copying it still works | No |

Phase 6 changed two things since then, and neither has been measured again: the FFmpeg build now also reads GIF, APNG and animated WebP
(`gif`, `apng`, `webp_anim` in `engine/ffmpeg/build.sh`), so FFmpeg is a little larger; and `media3-inspector`, a Java part of Media3, was
added. It has the same license as Media3, which `NOTICE.md` already lists.

Phase 7 (the export queue, presets, templates, versions and collected projects) added no library. A basic version could leave all of it out; only the queue is then worth keeping, as every video export runs through it.

Phase 9 added FFmpeg's filter `arnndn` and the model of RNNoise (0.3 MB, in `engine/src/main/assets/noise`), for "Remove noise". Without both, only that setting is lost.

Leaving out the four video encoders (x264, x265, SVT-AV1, libvpx) saves about 13 MB. A usual export does not need them, as it uses the
phone's own encoder.

## What a basic version could keep

A suggestion, for the user to decide:

- Open a video, mark a part, cut, delete, undo.
- Export without re-encoding, and to the exact frame with the phone's encoder.
- MP4 and MKV, with the sound copied or converted to AAC.
- Save a frame as a picture.

It could leave out: encoder settings, other file types, audio editing, subtitles, GIF and WebP, contact sheets, image sequences, projects,
the Phase 6 parts: transitions, layers, mixed sound, ducking, beats and voice recording, and the add-ons of Phase 8.

## Where to start in the code

| What | Where |
|---|---|
| Which libraries are built | `engine/ffmpeg/build.sh`: the section of each library, and `--enable-lib…` in `CONFIGURE` |
| Which formats FFmpeg knows | `engine/ffmpeg/build.sh`: `DEMUXERS`, `MUXERS`, `VIDEO_DECODERS`, `AUDIO_DECODERS`, `SUBTITLE_DECODERS`, `ENCODERS`, `PARSERS`, `FILTERS` |
| Which encoders the app offers | `VideoEncoder` in `VideoSettings.kt` |
| Which kinds of sound it offers | `Exporter.codecsFor` in `Edit.kt` |
| Which file types it offers | `Container.kt` |
| Which add-ons it uses | `AddOns.kt`, `CaptionSheet.kt`, the module `addon`; `captions` is the add-on itself and never part of the app |
| Which licenses it shows | `AboutScreen.kt`, `NOTICE.md` |

- **Same app or a second one:** one project can build both, as two "flavors" of Gradle with an ID each. Then both get every correction. A copy
  of the project would need each correction twice.
- FFmpeg can lose more: most of the older codecs are only there to open old files. How much that saves has not been measured.
- `testclips/make.py` makes clips for everything. The tests of a small version need a list of what it can open.
