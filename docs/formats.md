# Formats

Which files the app opens and writes, and what proves it. Started with the Phase 4 brief, [BUILD_PROMPT.md](../BUILD_PROMPT.md), on
24 December 2026. The tests correct it: an entry changes only when a test or a measurement shows it.

| Word | Meaning |
|---|---|
| **yes** | Offered, and its checks have passed |
| **plan** | To be built or checked in Phase 4. Not offered yet, unless a note says so |
| **no** | Not offered, with the reason |
| **untested** | Not offered, as no test phone has the hardware for it |

Tested so far on one phone. This file counts phones, but does not name them.

## Inputs

An input has one check: FFmpeg reads and decodes it completely, and every frame has the right number and time. Whether the phone can play it as
well is only a note, because the app opens files with its own engine.

### Video codecs by container

| | MP4 | MOV | MKV | TS | AVI | FLV | ASF | PS | MXF |
|---|---|---|---|---|---|---|---|---|---|
| H.264, 8 bits | yes | yes | yes | yes | yes | yes | (a) | yes | yes |
| H.264, 10 bits | yes | yes | yes | yes | (a) | (a) | (a) | (a) | yes |
| HEVC, 8 bits | yes | yes | yes | yes | yes | yes (b) | (a) | (a) | (a) |
| HEVC, 10 bits | yes | yes | yes | yes | (a) | yes (b) | (a) | (a) | (a) |
| MPEG-1 | yes | (a) | yes | yes | yes | no | no | yes | (a) |
| MPEG-2 | yes | yes | yes | yes | yes | no | no | yes | yes |
| MPEG-4 Part 2 | yes | yes | yes | (a) | yes | no | yes | (a) | (a) |
| MS-MPEG4 v2, v3 | no | (a) | yes (v3) | no | yes | no | yes | no | no |
| VP8 | no | no | yes | no | (a) | no | no | no | no |
| VP9, 8 and 10 bits | yes | (a) | yes | no | (a) | yes (b) | no | no | no |
| AV1, 8 and 10 bits | yes | (a) | yes | (a) | no | yes (b) | no | no | no |
| Sorenson H.263 (FLV1) | no | no | no | no | no | yes | no | no | no |
| VP6, also with transparency | no | no | no | no | no | yes (c) | no | no | no |
| WMV 1 | no | no | (a) | no | (a) | no | yes | no | no |
| WMV 2 | no | no | yes | no | (a) | no | yes | no | no |
| WMV 3 (Windows Media 9) and VC-1 | no | no | yes (c) | (a) | (a) | no | yes (c) | no | no |
| Motion JPEG | (a) | yes | yes | no | yes | no | (a) | no | (a) |
| ProRes, DNxHD | no | yes | yes | no | no | no | no | no | yes |

(a) So rare that Phase 4 makes no test clip for it, or not part of the format. The app does not refuse such a file if FFmpeg reads it.
(b) With the enhanced FLV that newer programs write.
(c) No program for this computer writes these, so the clips come from [FFmpeg's public test files](https://fate-suite.ffmpeg.org).
`testclips/make.py` downloads them and checks what it got. They have no barcode: `sample_test` compares each frame with what plain FFmpeg
decodes from start to end. The transparency of VP6 is not kept.

What each check found is in [phase-4-checks.md](phase-4-checks.md).

### Audio codecs by container

| | MP4, MOV | MKV | TS | AVI | FLV | ASF | PS | MXF |
|---|---|---|---|---|---|---|---|---|
| AAC | yes | yes | yes | yes | yes | yes | (a) | no |
| AC3 | yes | yes | yes | yes | no | no | yes | no |
| E-AC3 | yes | yes | yes | no | no | no | no | no |
| MP3 | yes | yes | yes | yes | yes | yes | yes | no |
| MP2 | yes | yes | yes | yes | no | no | yes | no |
| Opus | yes | yes | yes | no | yes (b) | no | no | no |
| Vorbis | no | yes | no | no | no | no | no | no |
| FLAC | yes | yes | no | no | yes (b) | no | no | no |
| Apple Lossless | yes | (a) | no | no | no | no | no | no |
| PCM | yes (MOV) | yes | yes (Blu-ray) | yes | yes | yes | yes (DVD) | yes |
| DTS | yes | yes | yes | (a) | no | no | yes | no |
| TrueHD | (a) | yes | (a) | no | no | no | no | no |
| WMA 1, 2 | no | (a) | no | (a) | no | yes | no | no |
| WMA Pro | no | yes (c) | no | no | no | yes (c) | no | no |
| Speex, Nellymoser, Flash ADPCM | no | no | no | no | yes | no | no | no |

Audio files without a video: MP3, AAC, M4A, FLAC, WAV, OGG with Opus or Vorbis, AC3, E-AC3 and MKA, all **yes** ([Phase 3](phase-3-checks.md)).

### Image sequences

| PNG | JPEG | WebP | BMP | TIFF | HEIC, raw photos |
|---|---|---|---|---|---|
| yes | yes | yes | yes | yes | no: other decoders would be needed, and cameras do not write series in them |

With 8 and 16 bits for each color, transparent parts on black, and turned as their Exif data says. The pictures of one series may differ in size. Exports always encode them.

## Outputs

Three separate checks, because one can fail without the others:

1. **FFmpeg:** the file is written and decodes completely. If not, it is not offered.
2. **Android finds it:** `MediaExtractor` lists the track with the right type. If not, it is not offered, unless the user decides to keep it with a warning.
3. **The phone plays it:** the phone's own decoder gives the right content. Wrong content: not offered. No decoder: offered with a warning.

A cell shows them in this order. "·" means not checked yet.

### Video codecs by container

| | MP4 | MKV | MOV | FLV | TS | PS | Raw |
|---|---|---|---|---|---|---|---|
| H.264, 8 bits | yes yes yes | yes yes yes | plan | plan | plan | plan | plan |
| H.264, 10 bits, copied | · · · (b) | · · · (b) | plan | no | plan | no | plan |
| HEVC, 8 bits | yes yes yes | yes yes yes | plan | plan | plan | no | plan |
| HEVC, 10 bits | yes · · | yes · · | plan | plan | plan | no | plan |
| MPEG-2, copied | yes · · | yes · · | plan | no | plan | plan | no |
| MPEG-4 Part 2, copied | yes · · | yes · · | plan | no | plan | no | no |
| VP9, 8 and 10 bits | yes · · (8 bits) | yes · · (8 bits) | no | plan | no | no | no |
| AV1, 8 and 10 bits | yes · · (8 bits) | yes · · (8 bits) | no | plan | no: FFmpeg writes it only as private data | no | no |

- What the app writes today into MP4 and MKV is offered already, also where checks 2 and 3 are open. Phase 4 closes them, and a result that fails changes the offer.
- Raw streams need only check 1, on frames and their order. They have no times and no sound, and most Android apps cannot open them.

### Audio codecs by container

| | MP4 | MKV | MOV | FLV | TS | PS |
|---|---|---|---|---|---|---|
| AAC | yes | yes | plan | plan | plan | no |
| AC3 | yes | no: Android does not find it (bug 8) | plan | no | plan | plan |
| MP3 | yes | yes | plan | plan | plan | plan |
| MP2, copied | · (b) | · (b) | no | no | plan | plan |
| Opus | yes | yes | no | plan | plan | no |
| FLAC | yes | yes | no | plan | no | no |
| PCM | no: Android does not find it (bug 8) | yes | plan | no | no | no |

"Yes" for sound means all three checks, except that many phones have no AC3 decoder, for which the app warns. The details are in [phase-3-checks.md](phase-3-checks.md).

### Pictures and moving pictures

| PNG, JPEG frames | GIF | Animated WebP | Contact sheet |
|---|---|---|---|
| yes | plan | plan | plan |

## Encoders

Filled in with Part C: one row for each encoder, with bit depths, containers, its size in the app and how close it gets to the chosen bitrate.

| Encoder | Bits | State |
|---|---|---|
| H.264, the phone's | 8 | yes |
| HEVC, the phone's | 8 and 10, if the phone reports it | yes |
| AV1, VP9, the phone's | 8 and 10, if the phone reports it | plan |
| x264 | 8 | plan |
| x265 | 8 and 10 | plan |
| SVT-AV1 | 8 and 10 | plan |
| libvpx VP9 | 8 and 10 | plan |
