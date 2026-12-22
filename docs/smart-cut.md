# Smart cut: findings

A smart cut trims exactly to the frame, re-encodes only the frames around each cut and copies the rest.
It is **not in the app**. It may ship only when its results decode without errors on several phones, and
only one has run the experiment so far.

## How the experiment works

It uses only what the engine already has. Each part of the edit is split into a head and a tail, which are
re-encoded into files of their own, and a middle that starts and ends where a lossless cut can. The three
are then joined like different videos, with parameter sets in front of every keyframe.

- Desktop: `PRESET=veryfast engine/src/hostTest/run.sh smart_test`, with x264 instead of a phone's encoder.
- Phone: `SmartCutTest`. It uses the phone's encoder, and checks the result with FFmpeg's and the phone's decoder:

      adb shell am instrument -w -e class app.avidmuxport.engine.SmartCutTest app.avidmuxport.engine.test/androidx.test.runner.AndroidJUnitRunner

## Desktop result (22 December 2026)

23 H.264 clips, each with four cuts to frames between keyframes:

- With x264's High profile, 21 passed: the right frames at the right times, unchanged copied packets, no
  decoder errors, also when decoding starts at any keyframe.
- Two failed, both with two audio tracks: the sound was up to 64 ms off. The experiment also cuts the sound
  between head, middle and tail. A finished version would copy it from the original in one piece.
- With x264's Baseline profile, every clip was refused, because the source is High. The engine
  only joins equal profiles. Phones are asked for High but may choose another one.
- Six clips with open groups of pictures gained nothing: no part of them can be copied behind another.

## Phone results

| Phone | Date | `SmartCutTest` |
|---|---|---|
| Xiaomi 23049PCD8I, Snapdragon 7+ Gen 2, Android 17 | 23 December 2026 | 5 of 5 passed, also with version 0.2.2: right frames, and the phone's decoder returned every one in order |

The first run failed because MP4 files were labelled `avc3`, which Android's own reader (`MediaExtractor`)
does not know. Joins of different H.264 videos had the same fault. They are now labelled `avc1`, with the
parameter sets still in front of every keyframe.

## What more phones have to show

- Whether the encoder delivers the source's profile and color description. If not, the parts do not fit.
- Whether hardware decoders accept new parameter sets, with another number of reference and reordered
  frames, in the middle of a video. FFmpeg does, but it is more forgiving.
- Whether the change of quality at the cuts is visible.

If `SmartCutTest` passes on several phones from different chip makers, smart cut can be built into the
export sheet. It would carry the same warning as joins with different parameter sets.
