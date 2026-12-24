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
| H.264, 8 bits | yes | yes | yes | yes | yes | plan | no (a) | plan | plan |
| H.264, 10 bits | plan (b) | plan (b) | plan (b) | plan (b) | no (a) | no (a) | no (a) | no (a) | plan |
| HEVC, 8 bits | yes | yes | yes | yes | yes | plan (c) | no (a) | no (a) | no (a) |
| HEVC, 10 bits | yes | plan (b) | yes | plan (b) | no (a) | plan (c) | no (a) | no (a) | no (a) |
| MPEG-1 | plan (b) | no (a) | plan (b) | plan (b) | plan (b) | no | no | plan | no (a) |
| MPEG-2 | plan (b) | plan (b) | yes | yes | plan (b) | no | no | plan | plan |
| MPEG-4 Part 2 | plan (b) | plan (b) | plan (b) | no (a) | yes | no | plan | no (a) | no (a) |
| MS-MPEG4 v2, v3 | no | no (a) | plan (b) | no | plan (b) | no | plan | no | no |
| VP9, 8 bits | yes | no (a) | yes | no | no (a) | plan (c) | no | no | no |
| VP9, 10 bits | plan (b) | no (a) | plan (b) | no | no | plan (c) | no | no | no |
| AV1, 8 bits | yes | no (a) | yes | no (a) | no | plan (c) | no | no | no |
| AV1, 10 bits | plan (b) | no (a) | plan (b) | no (a) | no | plan (c) | no | no | no |
| Sorenson H.263 (FLV1), VP6 | no | no | no | no | no | plan | no | no | no |
| WMV 1, 2, 3 and VC-1 | no | no | plan | no | no (a) | no | plan | no | no |
| Motion JPEG | no (a) | plan | plan | no | plan | no | no (a) | no | no (a) |
| ProRes, DNxHD | no | plan | plan | no | no | no | no | no | plan |

(a) The pair is not part of the format, or so rare that Phase 4 makes no test clip for it. If FFmpeg reads such a file, the app does not
refuse it.
(b) The app of today opens it, because container and codec are in the FFmpeg build. There is no test clip for this pair yet.
(c) With the enhanced FLV that newer programs write.

### Audio codecs by container

| | MP4, MOV | MKV | TS | AVI | FLV | ASF | PS | MXF |
|---|---|---|---|---|---|---|---|---|
| AAC | yes | yes | yes | yes | plan | plan | plan | no |
| AC3 | yes | yes | plan (b) | plan (b) | no | no | plan | no |
| E-AC3 | plan (b) | plan (b) | plan (b) | no | no | no | no | no |
| MP3 | plan (b) | plan (b) | plan (b) | yes | plan | plan | plan | no |
| MP2 | plan (b) | plan (b) | yes | plan (b) | no | no | plan | no |
| Opus | yes | yes | plan (b) | no | plan (c) | no | no | no |
| Vorbis | no | plan (b) | no | no | no | no | no | no |
| FLAC | plan (b) | plan (b) | no | no | plan (c) | no | no | no |
| PCM | plan (b) | plan (b) | plan (Blu-ray) | plan (b) | plan | plan | plan (DVD) | plan |
| DTS, TrueHD | plan (b) | plan (b) | plan (b) | no | no | no | plan (DTS) | no |
| WMA 1, 2, Pro | no | no | no | no | no | plan | no | no |
| Speex, Nellymoser | no | no | no | no | plan | no | no | no |

Audio files without a video: MP3, AAC, M4A, FLAC, WAV, OGG with Opus or Vorbis, AC3, E-AC3 and MKA, all **yes** ([Phase 3](phase-3-checks.md)).

### Image sequences

| PNG | JPEG | WebP | BMP | TIFF | HEIC, raw photos |
|---|---|---|---|---|---|
| plan | plan | plan | plan | plan | no: other decoders would be needed, and cameras do not write series in them |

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
