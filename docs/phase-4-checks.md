# Checks of Phase 4

The requirements are those of the Phase 4 brief, [BUILD_PROMPT.md](../BUILD_PROMPT.md). Tests marked (P) need a real phone, the others run on the
desktop. **Status: in work, started 24 December 2026.**

## Measured before the work started

**The picture in version 0.3.0,** by `PictureSizeTest`: paused, default settings, no message, a system bar of 24 dp at the top and at the bottom, no cutout.

| Video | Screen of 360 x 800 dp | Screen of 800 x 360 dp |
|---|---|---|
| 16:9 | 341.5 x 192 dp | 436.5 x 245.5 dp (fills the width of its side) |
| 9:16 | 108 x 192 dp | 175.5 x 312 dp (fills the height between the bars) |
