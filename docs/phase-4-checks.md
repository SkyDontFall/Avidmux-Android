# Checks of Phase 4

The requirements are those of the Phase 4 brief, [BUILD_PROMPT.md](../BUILD_PROMPT.md). Tests marked (P) need a real phone, the others run on the
desktop. **Status: in work, started 24 December 2026.**

## Measured before the work started

**The picture in version 0.3.0,** by `PictureSizeTest`: paused, default settings, no message, a system bar of 24 dp at the top and at the bottom, no cutout.

| Video | Screen of 360 x 800 dp | Screen of 800 x 360 dp |
|---|---|---|
| 16:9 | 341.5 x 192 dp | 436.5 x 245.5 dp (fills the width of its side) |
| 9:16 | 108 x 192 dp | 175.5 x 312 dp (fills the height between the bars) |

## Shipping APK

| Check | Result |
|---|---|
| **Two apps:** debug is `app.avidmuxport.debug`, "AvidmuxPort debug", with a red-brown icon; shipping keeps `app.avidmuxport` | Pass |
| **Size** | The shipping APK is 14.7 MB, the debug APK 51.4 MB |
| **(P) `shipping_tests.py`** on a copy with an ID of its own: install, open a video, mark, delete, undo, redo, export frame-exact and lossless, save a frame and the sound, find the edit again after Android stopped the app, save and reopen a project. The exports are checked on the desktop | Pass, all 10 steps. The first run found that R8 had removed `Progress.onProgress`, which only C++ calls, so the app crashed when it opened a video. `engine/consumer-rules.pro` keeps it now |
| **Change of the signing key,** asked of the code of Android 15 and 16 (`KeyChangeTest`) with the real APK of 0.3.0 | With the proof the new key is accepted. Without it the update is refused, and so is the way back to the old key |
| **(P) Change of the signing key on the phone** | Proves nothing: the test phone also accepts an update that is signed with an unrelated key |
| **FFmpeg, built again** with the script that writes checksums | All 6 libraries are the same byte for byte |
| Signed with the user's key, installed over 0.3.0 | Not done yet; needs the key |
