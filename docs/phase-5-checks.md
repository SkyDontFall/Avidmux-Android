# Checks of Phase 5

The requirements are those of the Phase 5 brief, [BUILD_PROMPT.md](../BUILD_PROMPT.md). Tests marked (P) need a real phone, the others run on the
desktop. **Status: in work.** This file is completed in milestone 14.

## A3. How playing shows the effects

(P) `PlayingSpeedTest`, 26 December 2026, on the third test phone, on `a480f06` with the fixed test (the commit after it). The phone was charging, so the
energy numbers mean nothing. Crop, turn, zoom and fade were on. The other test phone could not be reached.

| Video | ExoPlayer with its effects | Engine, software decoder | Engine, phone's decoder |
|---|---|---|---|
| 1080p, 8 bits, 30 per second | 29.9 per second, 0.3 % left out, first after 256 ms | 27.3 per second, 8.9 % left out, 251 ms | 23.8 per second, 20.8 % left out, 379 ms |
| 1080p, 10 bits HLG, 25 per second | 25.0 per second, 0 % left out, 212 ms | 21.8 per second, 12.8 % left out, 228 ms | 20.9 per second, 16.4 % left out, 331 ms |
| 4K, 25 per second | 25.0 per second, 0 % left out, 284 ms | 12.0 per second, 52 % left out, 572 ms | 9.3 per second, 62.8 % left out, 587 ms |
| Two 1080p at once (Phase 6) | 29.9 and 30.0 per second, at most 0.3 % left out | 21.2 per second each, 29.4 % left out | 17.9 per second each, 40.3 % left out |

**The choice:** the engine does not show 1080p with 30 pictures per second and at most 2 % left out on this phone, so by the rule of the brief
it is not chosen, whatever the other phone shows. Playing uses ExoPlayer's effects where they can show the effect.

## Bug 35, repaired

(P) `HardwareDecodingTest`, 26 December 2026, on the third test phone, with the new FFmpeg build. Before the repair,
`theSameExportMakesTheSameFile` failed: with the phone's H.264 encoder at 1080 lines, one of four exports differed. After it, all five tests
of the class passed, and none skipped itself: `thePhonesEncoderMakesTheSameFile` is a real pass now.
