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

What each check found is in [phase-4-checks.md](archive/phase-4-checks.md).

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

Audio files without a video: MP3, AAC, M4A, FLAC, WAV, OGG with Opus or Vorbis, AC3, E-AC3 and MKA, all **yes** ([Phase 3](archive/phase-3-checks.md)).

### Image sequences

| PNG | JPEG | WebP | BMP | TIFF | HEIC, raw photos |
|---|---|---|---|---|---|
| yes | yes | yes | yes | yes | no: other decoders would be needed, and cameras do not write series in them |

With 8 and 16 bits for each color, transparent parts on black, and turned as their Exif data says. The pictures of one series may differ in size. Exports always encode them.

### Layers (Phase 6)

A layer can be a video (as in the tables above), a picture (PNG, JPEG, WebP, BMP or TIFF), or an animation: GIF, APNG or animated WebP,
read by FFmpeg's own readers, which keep only the last picture in memory ([design decision 74](design-decisions.md)). A file with one picture
works as an image. The checks on the desktop are `animation_test` (each frame, its time and the number of repeats) and `layer_test` (each
layer, including a transparent GIF and APNG and a WebP, against the sample values calculated another way). On a phone, `LayersPhoneTest` is
still open: see [phase-6-checks.md](phase-6-checks.md).

## Outputs

Three separate checks, because one can fail without the others:

1. **FFmpeg:** the file is written and decodes completely. If not, it is not offered.
2. **Android finds it:** `MediaExtractor` lists the track with the right type. If not, it is not offered, unless the user decides to keep it with a warning.
3. **The phone plays it:** the phone's own decoder gives the right content. Wrong content: not offered. No decoder: offered with a warning.

`OutputsTest` asks the test phone for all of these and holds the answers against the table in `Container.kt` from which the app takes its warnings. Until the user
decides, everything that passes check 1 stays offered, with a warning where Android finds nothing.

| Word in a cell | Meaning |
|---|---|
| **plays** | All three checks have passed |
| **found** | Android finds it, but the test phone has no decoder for it, or one that fails with the original file too |
| **hidden** | FFmpeg writes and reads it, but Android's own reader does not find it. The app says so before the export |
| **no** | The file type cannot hold it, or FFmpeg does not write it properly |

### Video codecs by container

| | MP4 | MKV | MOV | TS (a) | MPG | FLV | Raw (b) |
|---|---|---|---|---|---|---|---|
| H.264, 8 bits | plays | plays | plays | plays | no (c) | hidden | yes |
| H.264, 10 bits, copied | found | found | found | found | no (c) | hidden | yes |
| HEVC, 8 bits | plays | plays | plays | hidden | no | hidden | yes |
| HEVC, 10 bits, also HDR10 | plays | plays | plays | hidden | no | hidden | yes |
| MPEG-1, copied | hidden | found | hidden | found | found | no | no |
| MPEG-2, copied | found | found | hidden | found | found | no | no |
| MPEG-4 Part 2, copied | found (d) | found (d) | found (d) | found (d) | no | no | no |
| VP8, copied | no | plays | no | no | no | no | no |
| VP9, 8 and 10 bits, copied | plays | plays | no | no | no | hidden | no |
| AV1, 8 and 10 bits, copied | plays | plays | no | no (e) | no | hidden | no |
| Motion JPEG, copied | hidden | found | hidden | no | no | no | no |
| ProRes, MS-MPEG4, copied | no | hidden | hidden | no | no | no | no |
| DNxHD, copied | no | no | hidden | no | no | no | no |
| WMV 1, 2 and 3, VC-1, copied | no | hidden | no | no | no | no | no |
| Sorenson H.263, VP6, copied | no | no | no | no | no | hidden | no |

(a) Android's reader leaves out the last packet of every TS file, whoever wrote it. That is the last frame, or with B-frames one shortly before
it. The frame is in the file.
(b) Raw streams need only check 1, on frames and their order. They have no times and no sound, and most Android apps cannot open them. They are saved in `Download/AvidmuxPort`.
(c) FFmpeg could write it, but its MPG files with H.264 lose the times of videos whose frames last for different times, and Android does not find the picture.
MPG files are therefore only for copies of MPEG-1 and MPEG-2 video. The app cannot encode these two.
(d) The test phone's decoder shows videos with B-frames in the wrong order, also the original files. Those without are right.
(e) FFmpeg writes it only as private data that nothing else reads.

- TS, MPG, FLV and raw streams cannot say that a picture is turned. Copies of such videos are refused there, and re-encoding turns the picture itself.
- MKV files can say it, but Android's own reader ignores that. The app warns.
- Colors are kept wherever the video itself describes them, which is the usual case. What only the old file says about them gets lost in TS, MPG, FLV and raw copies.
- If a video names no colors, players guess them from the size of the picture. When a re-encoded picture gets another size, the new file names what
  the original was taken for, so that it looks the same.

### Audio codecs by container

| | MP4 | MKV | MOV | TS | MPG | FLV |
|---|---|---|---|---|---|---|
| AAC | plays | plays | plays | plays | no | hidden |
| AC3 | plays | copied: hidden (bug 8) | copied: hidden | plays | copied: hidden | no |
| E-AC3, copied | plays | hidden | hidden | plays | no | no |
| MP3 | plays | plays | plays | plays | plays | copied, 11, 22 or 44.1 kHz: hidden |
| MP2, copied | hidden | found | no | found | found | no |
| Opus | plays | plays | no | copied: hidden | no | hidden |
| Vorbis, copied | plays | plays | no | no | no | no |
| FLAC | plays | plays | no | no | no | hidden |
| Apple Lossless, copied | found (f) | hidden | found (f) | no | no | no |
| PCM | copied: hidden (bug 8) | plays | plays, 16 bits, mono and stereo (g) | no | no | no |
| DTS, copied | hidden | hidden | hidden | hidden | hidden | no |

(f) The test phone's decoder fails with the original files too.
(g) With more bits or channels Android does not find it. The app writes 16 bits, or AAC for more channels, and says why.

"copied" means that sound which is already like that can stay as it is, but is not offered to convert to. FLV files hold one audio track. Many phones have no AC3
decoder, for which the app warns. More details are in [phase-3-checks.md](archive/phase-3-checks.md).

### Subtitles, chapters and what a file says about itself

| | MP4 | MOV | MKV | TS | MPG, FLV, raw |
|---|---|---|---|---|---|
| Text subtitles (SRT, ASS, WebVTT, MP4 text) | words, bold and italic | the same | all of ASS, with its fonts; the others as SRT | no | no |
| Subtitles as pictures (DVD, Blu-ray, DVB) | no | no | no | no | no |
| Chapters | yes | yes | yes | no | no |
| Place, title, comment, people | yes | yes | yes | title only | FLV only |
| Date and time | yes | yes | yes | no | no |
| Make and model of the camera | no | yes | yes | no | FLV only |

- Subtitles and chapters follow the cuts. Text that goes on across a cut stays one text if nothing is missing there.
- In files that the user adds, SRT and ASS are read, in every kind of Unicode or in one of 15 older codings, for which the app asks.
- Joined videos keep the look of ASS subtitles only if all have the same styles. If not, the words are kept.
- MP4 and MOV files get an unnamed chapter at the start if the first one starts later, as they cannot say that.
- Subtitles as pictures, data tracks, attached files and further video tracks are named before the export and left out.
- **The place** is left out unless the user turns it on. That is also true for subtitles in which a drone or a dashboard camera wrote it. A copy keeps
  the compressed picture as it is, so whatever a camera hides in the picture stream itself stays there. Re-encoding removes that.
- The app stores nothing about the phone or the user in a new file.

### Pictures and moving pictures

| | Colors | Size | Frames per second | Limits |
|---|---|---|---|---|
| PNG frames | 8 or 16 bits per channel, like the video | the video's | | 300 pictures at once |
| JPEG frames | 8 bits per channel | the video's | | 300 pictures at once |
| GIF | 256 colors, chosen for the whole part | up to 1920 pixels | 5 to 25, or all, up to 50 | HDR looks flat |
| Animated WebP | 8 bits per channel, or without loss | up to 1920 pixels | 5 to 25, or all, up to 50 | HDR looks flat |
| Contact sheet, JPEG or PNG | 8 bits per channel | up to 40 million pixels | | 10 columns, 20 rows |

- GIF and WebP state times in hundredths of a second, and many programs show no frame for less than two of them. The frames stay in step with
  the video over the whole length, so single ones can be shown up to 0.01 s longer or shorter.
- The expected size comes from encoding four short pieces of the part. On the test clips it was within 5 % of the real one.

### Voice recordings (Phase 6)

Not an export: a recording becomes a track of the mix, and its file stays in the app's storage. It is WAV, PCM with 16 bits, mono, at 48,000 samples per second.

## Encoders

Each one offered has passed the three checks of the outputs in its file types, with its codec, its keyframes and a smaller picture. HDR keeps its
colors where 10 bits are kept. If an encoder keeps only 8 bits of a deep video, the app says so before the export.

| Encoder | State | Bits | File types | Size in the app |
|---|---|---|---|---|
| H.264, the phone's | yes | 8 | MP4, MKV, MOV, TS, FLV, raw | |
| HEVC, the phone's | yes | 8, and 10 if it can | MP4, MKV, MOV, TS, FLV, raw | |
| AV1, the phone's | untested (a) | 8, and 10 if it can | MP4, MKV, FLV | |
| VP9, the phone's | untested (a) | 8, and 10 if it can | MP4, MKV, FLV | |
| x264 (H.264) | yes | 8 | MP4, MKV, MOV, TS, FLV, raw | 0.6 MB |
| x265 (HEVC) | yes | 8 and 10 | MP4, MKV, MOV, TS, FLV, raw | 6.6 MB |
| SVT-AV1 (AV1) | yes | 8 and 10 | MP4, MKV, FLV | 3.4 MB |
| libvpx (VP9) | yes | 8 and 10 | MP4, MKV, FLV | 1.8 MB |

(a) The app offers these two only on phones that have a chip for them. The test phone has none.

**How close they get to the chosen bitrate, and how fast they are.** Measured on the test phone with moving pictures of 12 seconds at 30 frames per
second. For the app's own encoders, the speed is "Fast", "Medium" and "Slow", with a quality instead of a bitrate.

| Encoder | Off the bitrate | Frames per second, 1080p | 4K, "Fast" | More memory, 1080p | 4K |
|---|---|---|---|---|---|
| H.264, the phone's | 1.1 % or less (b) | 80 to 100 | 35 | 0.1 GB | 0.3 GB |
| HEVC, the phone's | 1.1 % or less | 80 to 100 | 35 | 0.1 GB | 0.3 GB |
| x264 | 2.3 % | 35, 16, 12 | 12 | 0.4 to 0.6 GB | 1.6 GB |
| x265 | 0.3 % | 21, 8, 4 | 9 | 0.4 to 0.6 GB | 1.5 GB |
| SVT-AV1 | 6.2 % | 45, 23, 11 | 12 | 0.7 to 1 GB | 2.5 GB |
| libvpx | 0.2 % | 9, 9, 5 | 3 | 0.4 GB | 1.3 GB |

(b) At 4 and 12 Mbit/s. The test phone's H.264 encoder does not get below about 0.035 bits for each pixel, which is 2 Mbit/s at 1080p, whatever it is
asked for. The app warns before the export. Its HEVC encoder has no such limit.

- H.264 stays 8-bit, as few devices play more.
- With a bitrate, x265 and libvpx always look at the whole video first, and x264 does if the user wants that.
- With a file size, the file is never larger than chosen. On the test phone, one try was enough with every encoder: 1 to 15 MB from 12 seconds at
  1080p with the phone's, 2 MB at 480p with the others, 94 to 99 % of the size. If a file gets too large, the app tries again, at most three times in
  all, and then saves nothing and says so. That happens if the size is below what the phone's H.264 encoder can make (b), and the app says so before.
- If an encoder needs more memory for a picture than the phone has free, the app says so before the export.
