# Long-term roadmap

Goal: bring the useful parts of Avidemux's feature set to Android, as a new app rather than a code
port. Phases 5 and 6 go beyond Avidemux with effects and layers. Each phase ships a working app. Start a phase only when the
one before it passes on a real phone.

**Copying stays the core.** Effects and layers always re-encode the picture, and the app says so. An edit without them can
still be exported without re-encoding, exactly as today.

`BUILD_PROMPT.md` covers the current phase, Phase 4. Lists of FFmpeg features and licenses below should
be checked against the FFmpeg version actually built.

**Where things stand:** Phases 1 to 4 are done, on one phone. Phase 5 is released as 0.5.0 and not yet marked done.

What the headings say:

- **Not started:** planned only.
- **Built, phone tests open:** the features are in the app, but not all of them are proven on a phone.
- **Done:** see below, with the date.

"Done when" below names the hardest result of a phase or part, not all of it. A phase is done when all milestones of its brief are
complete and its "done when" is shown.

**No checks at the end of a phase:** until Phase 4, every phase ended with a design check and a phase check. On 27 December 2026 the
user decided to stop both. Their instructions and the reports of Phases 2 to 4 are in [docs/archive](docs/archive). The tests in the
code stay, and each milestone is still tested when it is built. A new `BUILD_PROMPT.md` does not list the two checks. The rules for
parts in Phase 4, which Phase 5 uses too, still name them; that no longer applies.

**Landscape too:** in every phase, everything must work properly in landscape mode as well as portrait.

**Which phones:** a phase needs one real phone, the one available. That proves the app on that phone only, and every
document says so. Do not claim that hardware encoding or decoding works on phones in general before the phone tests
have passed on phones with chips from at least two makers.

## Last step of every phase: the release on GitHub

When a phase is done, it is released on [GitHub](https://github.com/SkyDontFall/ReelSeam/releases), with the user's OK.
The APKs are built from the last commit of the phase.

- **Phase 3:** the debug APK only.
- **From Phase 4 on:** always both, the debug and the shipping APK, in the same release and with the same version number.
- **The shipping APK** is the signed release build. Phase 4 plans [its key and its tests](#signing-key-and-shipping-apk).

## Phase 1: the four basics (done, 23 December 2026, checked together with Phase 2)

Lossless trim, frame-exact trim, insert with re-encode, frame grab, background export.
Formats: MP4, MOV, MKV, TS and AVI in; MP4 and MKV out. See `README.md` for known limitations.

## Phase 2: real editing (done, 23 December 2026)

All tests pass on the test phone (Android 17), version 0.2.2. `docs/archive/phase-2-checks.md` lists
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
- **Smart cut, as an experiment:** re-encode only the frames around each cut and copy the rest. It ships only if it
  works on several phones. Not in the app; see `docs/smart-cut.md`. **When this ends:** if `SmartCutTest` passes on
  phones with chips from at least two makers, plan it for the next phase. If that has not happened by the end of Phase
  7, or it fails for a reason the app cannot detect beforehand, remove the experiment and list it under "Not planned".

**Done when:** a multi-cut edit exports losslessly and reopens from a saved project.

**Last step:** the [phase check](docs/archive/phase-check.md).

## Phase 3: audio (done, 24 December 2026)

All tests pass on the test phone (Android 17), version 0.3.0.
[docs/archive/phase-3-checks.md](docs/archive/phase-3-checks.md) lists what shows that each requirement is met, `BUGS.md` the bugs found on
the way, and [docs/design-decisions.md](docs/design-decisions.md) what the design check found.

Known limits (`README.md` has all of them):

- Tested on one phone only. Encoders and decoders differ between phones.
- Copied sound consists of whole packets, so at a cut it can be off by up to one packet, always less than 50 ms.
- Moving a copied track can leave a part without sound at a cut. The app then converts the track and says so.
- Converted sound has up to 6 channels; more are mixed down to stereo.
- Android has no reader for AC3 and E-AC3 files without a container. The app warns before it saves one.

- Pick, keep or remove audio tracks; track language labels.
- Save only the audio track, copied without re-encoding where a suitable file type exists.
- Add external audio files.
- Time shift, gain, normalize, resample, channel mixing and remapping.
- Audio-only re-encode while video is copied (AAC, AC3, FLAC, PCM; Opus and MP3 with extra libraries).
- Moved to Phase 5: compression (DRC), 3-band EQ, tempo and pitch change.

**Done when:** audio stays in sync through a multi-segment export with a shifted track, and every row of
[docs/archive/phase-3-checks.md](docs/archive/phase-3-checks.md) has passed: track choice, added files, processing, each codec and
container, saving only the audio, and preview.

**Last steps:** the [design check](docs/archive/design-check.md), then the [phase check](docs/archive/phase-check.md), then the
[release on GitHub](#last-step-of-every-phase-the-release-on-github), with the debug APK only.

## Phase 4: formats and encoder settings (done, 26 December 2026)

All tests pass on the test phone (Android 16), version 0.4.0, except one that skipped itself because of bug 35, which Phase 5 repaired.
[docs/archive/phase-4-checks.md](docs/archive/phase-4-checks.md) lists what shows that each requirement is met, `BUGS_FIXED.md` the bugs found on
the way, [docs/formats.md](docs/formats.md) what works in which file type, and
[docs/design-decisions.md](docs/design-decisions.md) what the design check found.

Known limits (`README.md` has all of them):

- The last checks were done on one phone only. Encoders and decoders differ between phones.
- A file with a chosen size is never larger, but only two passes in software come close to it.
- The encoders in the app take much time and memory for 4K.
- Dolby Vision and HDR10+ data is lost when re-encoding.
- Android's own reader does not find everything in every file type. The app says so before the export.
- Subtitles that are pictures, data tracks, attached files and further video tracks are named and left out. The app shows subtitles over the picture only if they are drawn into it.
- AV1 and VP9 with the phone's encoder are offered only where the phone has a chip for them. No test phone has one.

Four parts, built in this order. Each has its own "done when" and leaves a working app to try out, but **a part is not
released on its own.** The design check and the phase check come once, after the last part, and only then is there a release.

If a part gets stuck, or the finished ones should be released sooner, the user can decide to move the remaining parts
to a later phase. `BUILD_PROMPT.md` then ends with the parts that are built, and both checks run on those before the
release, as for any phase. After Part A, ask the user which they want, because the screen changes need none of the
later parts.

### Signing key and shipping APK

This belongs to the phase as a whole, not to a part, so it cannot be moved to a later phase with one. The release of Phase 4 is the
first with a shipping APK. The brief plans all of this before the work starts:

- **The signing key:** the user makes it and keeps it safe, with a backup, outside the project. It never goes into Git. If it
  is lost, no later version can update the installed app. Add-ons may need the same key.
- **One app:** the shipping and the debug APK have the same ID, `app.reelseam`, and the same key, so each can replace the other. The ID is
  new in 0.4.0, so 0.3.0 stays beside it until the user removes it; edits move as projects.
- **Leaving out unused code (R8)** makes the APK much smaller: 14 MB instead of 42 MB, measured in Phase 3. The brief decides whether to use it.
- **Tests:** the phone tests install only the debug build today. The brief says how the shipping APK itself is tested on the phone.

**Done when:** the signed shipping APK is installed on the test phone and has passed the tests set in the brief, and the debug APK can
replace it and the other way round without losing data.

### Part A: screen and small changes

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
- **Waveform and small pictures on the timeline,** so that cuts can be found by eye. Each can be turned off.
  - They are made in the background and only for the part on screen, so that opening a video does not get slower. They go
    to the app's cache folder, with a size limit set in the brief.
  - The waveform shows the selected audio track after its shift and gain, as it will be exported.
  - The small pictures come from keyframes near their place, so they are a guide only. Zoomed in to a few frames, they show
    the frames themselves (bug 33). The still picture stays the exact one.
- **Snapping:** while the user drags a marker or a segment, it snaps to cuts, markers, named markers and the current position when
  it comes near, with a short vibration. It can be turned off, and never moves anything that the user does not drag.
- **Named markers:** the user sets any number of points with a name, and jumps to them in "Go to…". They stay with their frame when
  the edit is cut, are undo steps, and are saved in the project, which gets a new version number. Older projects still open.
- **The "Saved to" message goes away by itself,** but only if it has nothing else to say. Today it stays after every
  export until the user dismisses it, and it shrinks the video the whole time.
  - A message with a note, such as clipped sound or a flat-looking HDR picture, stays until the user closes it. So
    does a failed export.
  - No message makes the video smaller. They lie over the controls, not over the picture.
  - "View" stays reachable after the message is gone: "More" opens the last saved file.
- **Mention the original Avidemux in the app,** on the "About and licenses" screen, with a link to
  https://avidemux.org. Say that it inspired this app, and that none of its code is used (if still true).
- **Choose the name of the exported file.** The export settings show a name field, already filled in with the
  original file's name, so the user can change it or export right away. Never overwrite an existing file.
- **Markers at points in time, as in Avidemux.** The user chose this on 24 December 2026. It replaces the rule of
  Phase 1, which includes the frame at the end marker.
  - The current position and both markers are thin lines, without a box as wide as a frame. "Set start" and "Set end"
    put the marker where the position line is, also when the two markers swap places.
  - The marked part goes from the start marker up to the end marker. The frame at the end marker is not part of it. Both
    markers at the same place mark nothing, and what needs a marked part is then switched off.
  - On the last frame, "Set end" marks up to the end of the video, as that frame could not be marked otherwise. After
    playing to the end, the position line is at the end too (bug 34).
  - "Go to…", the "Marked" line, cut, copy, delete, "Keep only the marked part" and exports of the marked part follow the
    new rule. Projects saved before open with the same frames marked.
- **Choose how much the app may see: all videos or only some.** Today the app can read only the files the user picks, one
  selection at a time. In addition, the app gets its own media picker, which shows the videos it has access to.
  - Android asks the question, the first time the user opens the picker and not when the app starts: allow all, allow
    limited access, or don't allow.
  - With limited access, the picker shows the chosen videos and an "Allow more videos" button. It opens Android's
    selection again. Android's dialog never appears without a tap on a button.
  - Without access, everything works as today, through "From gallery" and "From files". "From files" always stays, for
    projects and for files that Android does not list as videos.
  - Android 14 and newer offer limited access. On Android 10 to 13 the choice is all or nothing, so the button is not shown.
  - The user can change the access at any time in Android's settings, and limited access can expire. The app checks it each
    time it returns to the screen and never remembers it. If a video in a project can no longer be read, the user locates
    it, as today.
  - "All" means all videos, not every file on the phone. The brief decides whether the picker also lists audio files, which
    have a permission of their own.
  - **Google Play** allows this permission only if the system's picker is not enough for the main purpose of the app, and
    asks for a declaration. The brief checks whether this app qualifies before the work starts. Source:
    [Google Play's rules](https://support.google.com/googleplay/android-developer/answer/14115180). How it works:
    [Partial access to photos and videos](https://developer.android.com/about/versions/14/changes/partial-photo-video-access).

**Done when:**

- Every function of today's screen can still be reached, in portrait and landscape.
- The picture is larger than in version 0.3.0, or already fills the width or height of the screen. A desktop test
  measures it in dp, with the default settings, paused and with no message showing: a 16:9 and a 9:16 video, each on a
  screen of 360 x 800 dp and of 800 x 360 dp, with the same fixed system bars and no camera cutout before and after.
  The sizes in 0.3.0 are measured and written down before the work starts.
- "Set start" at frame 4 and "Set end" at frame 6 mark frames 4 and 5, in whichever order the two are set and at every
  zoom. A project from version 0.3.0 opens with the same frames marked.
- Videos can be opened with full access, with limited access and with none. With limited access, the button adds more videos
  to the picker. Taking the access away in Android's settings does not crash the app or lose the edit.
- In a test clip with a beep, the waveform shows the beep at its place, also after a cut and with a shifted track.

### Part B: formats

- More inputs: FLV, ASF, MPEG-PS, MXF, image sequences.
- **Image sequences:** the user picks a folder, and the app lists the numbered series in it. One permission then covers
  hundreds of images, while picking them one by one would need a lasting permission for each.
  - Order by number, not by text, so that 10 comes after 9. Missing numbers are shown before the sequence is added.
  - The user sets the frame rate; 25 is filled in. The first image sets the size. Others are fitted into it without
    cropping, as inserted videos are, and the app says so.
  - Only a few images are open at a time, whatever the length. Exporting always re-encodes.
- More outputs: MOV, FLV, TS, PS, raw streams.
- **Raw streams** are H.264 and HEVC in Annex B form, video only, for use in other programs. They have no timestamps, no
  sound and mostly no Android support, so they are the one output that needs only the FFmpeg check below, on frames and
  their order. The app says all this before the export and saves them to `Download/ReelSeam`, not among the videos.
- **Change rotation or aspect ratio without re-encoding,** by setting it in the output file. Warn that some
  players ignore it. Offer only what the chosen container can store.
- Media information screen (codec, color, HDR metadata).
- **Chapters:** named markers can be saved as chapters in MP4, MOV and MKV. Chapters of an opened video become named markers.
- **Subtitles as a track** that the viewer can turn off. The app reads SRT and ASS files and the text subtitles inside a video,
  and saves them where the container can store them. If ASS styles are lost, as in MP4, the app says so before the export.
  Subtitles follow the cuts. Picture subtitles, as on DVDs and Blu-rays, are named and left out.
- **Remove private data:** a choice in the export settings, with a list of what was found, such as place, date, title and
  comment. Today `copyMetadata` in `output.cpp` copies these into every video export, the place too. The brief decides whether the
  place is left out by default. Also check data tracks and pictures, which can hold a place as well.
- **Export a short part as GIF or animated WebP,** with size, frame rate and number of repeats. The app shows the expected size
  and suggests a limit for the length. Neither has sound.
- **Contact sheet:** one JPEG or PNG with many frames of the edit in a grid. The user sets columns and rows, and whether the times
  are shown. The frames are the exact ones, as in frame grabs.
- **Files without a picture to show.** Previews and frame grabs come from the engine's software decoders. If it has none
  for a video, the file is refused when it is opened, with the codec's name. If only some frames fail, the preview says
  which frame cannot be shown, and the rest can still be edited. Never show another frame in its place.
- **A support table,** `docs/formats.md`. The Phase 4 brief starts it, as the Phase 3 brief did for sound, and the tests
  correct it. One table for inputs and one for outputs: container against video codec, with bit depth, and container
  against audio codec. An output has three separate results, because one can fail without the others:

  | Check | Passes if | If it fails |
  |---|---|---|
  | FFmpeg | The file is written and decodes completely | Not offered |
  | Android finds it | Android's `MediaExtractor` lists the track with the right type | Not offered, unless the user decides to keep it with a warning, as for AC3 files in Phase 3 |
  | The phone plays it | The phone's own decoder gives the right content | Wrong content: not offered. No decoder: offered with a warning |

  Inputs need only the first check, reading instead of writing, because the app opens files with its own engine. Whether
  the phone can also play them is noted.
- **What only some phones can do,** such as AV1 encoding in hardware: an entry is offered once it has passed on at least one
  real phone, and then only on phones that report the ability. Until then it is marked "untested", with the reason, and
  is not offered. The table counts the phones, but does not name them.

**Done when:** every entry in the brief's list is either offered, with its checks passed, or marked "no" or "untested" with
the reason. "Untested" is allowed only if the test phone lacks the hardware, so it does not hold up the phase. Entries added
later do not reopen this part.

### Part C: encoder settings

- Encoder controls: codec, bitrate or quality, keyframe interval, resolution.
- **Export to a target file size,** such as "under 25 MB". The app works out the bitrate from the length, the sound and the
  container. The file must not be larger than the target. If the picture would become too poor, the app says so before the
  export and suggests a smaller resolution. Two-pass is the exact way; the brief measures how close the phone's encoder gets,
  and what the app does if the result is too large.
- Saved defaults for export settings.
- **Compare the original and the export:** after an export, both are shown at the same frame, with a line to drag between them,
  and can be zoomed together. Available as long as both files can be read.
- x264 and x265 software encoding as a slower, more controllable choice, including two-pass.
- AV1 and VP9 encoding (hardware where the phone has it, software otherwise). In software, SVT-AV1 for AV1 and libvpx
  for VP9, unless the brief finds a reason against them.
- **App size:** the FFmpeg libraries in `engine/src/main/jniLibs/arm64-v8a` are 9.5 MB today, measured as stripped,
  uncompressed `.so` files. They may grow to 25 MB in this phase. The brief measures each new encoder, and the user
  decides if the limit is not enough. Phase 5 sets its own limit for the libraries it adds.
- **Two-pass files** go to the app's cache folder, one name per export. They are deleted when the export ends in any way, and
  leftovers when the app starts.
- **10-bit and HDR:** H.264 stays 8-bit, with today's warning, because few phones play 10-bit H.264. HEVC, AV1 and VP9
  keep 10 bits and the color tags in software too. Each encoder is tested with a 10-bit HDR clip. What it cannot keep
  is shown before the export.

**Done when:** each encoder offered passes the checks of Part B in the containers offered for it, and the exported
file shows the chosen codec, resolution and keyframe interval. How close the bitrate must be is set in the brief. An export to
a target size is never larger than the target.

### Part D: hardware decoding

- **Decoder choice for exports: Hardware or Software.** The user picks in the export settings, and the
  choice is remembered.
  - Software is the default: exact and the same on every phone. Hardware should be faster and use less
    battery; measure this before the app claims it. Measure whole exports, because copying the pictures from the
    decoder to the encoder can cost more than the decoder saves. If Hardware is neither faster nor easier on the
    battery, leave it out.
  - Offer Hardware only if the phone can decode the file's codec, profile, size and bit depth. Otherwise
    show it as unavailable, with the reason, and use Software. In an edit with several files, check each one.
  - If hardware decoding fails or returns the wrong number of frames, stop, delete the unfinished file, explain and
    offer to export again with Software. Never switch silently or retry without being asked. That retry applies to
    this export only; the remembered choice stays. The diagnostic log records the codec, size, decoder and error.
  - Previews and frame grabs always use software, so they stay exact.
  - The phone's decoders (`*_mediacodec`) are already in the FFmpeg build, but the engine does not use
    them yet.
- **What "the same result" means.** Compare the decoded pictures before they are encoded again, as encoding would hide
  or add differences:
  - Number of frames, order, timestamps, visible size and bit depth: identical.
  - Color tags and the position of the color samples always come from the file, never from the phone's decoder, which may
    report others. Today `reencode.cpp` takes them from the first decoded picture, so this has to change first.
  - Padding, line length and the order of samples in memory may differ. They are packing, not picture: convert both to
    the same layout before comparing. If a decoder gives a layout the app does not know, Hardware is not offered.
  - H.264, HEVC, VP9 and AV1: every sample identical, compared in YUV without any conversion to RGB. Their standards
    define the exact result.
  - MPEG-2 and MPEG-4 Part 2: small rounding differences are allowed by their standards. The brief sets the limit
    before the tests run, for every frame and not as an average.
  - No other difference is accepted. Software always works, so nothing is lost by refusing a decoder that is not exact.
- **Each phone checks itself,** because tests on one phone say little about others. Before a hardware export, the app
  decodes a few frames of each file both ways and compares them by the rules above. If they differ more than allowed,
  Hardware is unavailable for this decoder, codec and bit depth on this phone until Android or the app is updated, and
  the app says so. The brief sets the number of frames.
- A codec or bit depth that no test phone decodes in hardware is "untested", as in Part B, and Hardware is not
  offered for it.

**Done when:** for each video codec and bit depth that the test phone decodes in hardware, both choices give the same
result as defined above, a forced decoder failure leaves no file behind and offers Software, and a forced
difference is caught by the self-check. Containers need not be
repeated, because decoders do not see them.

**Last steps:** the [design check](docs/archive/design-check.md), then the [phase check](docs/archive/phase-check.md), then the
[release on GitHub](#last-step-of-every-phase-the-release-on-github).

## Phase 5: video filters (done, 28 December 2026)

"First", "then" and "last" below are parts, with the same rules as in Phase 4. The brief gives each a "done when".

- **First of all, the base for effects.** Everything else in this phase and in Phase 6 needs it:
  - **Output size and frame rate belong to the edit,** no longer to the main video. They follow the main video until the user
    changes them. Common shapes are offered: 16:9, 9:16, 1:1 and 4:5.
  - **Effects are stored with the segment** they belong to. They move with it when it is cut, copied or moved, and every
    change is an undo step. Projects get a new version number, and older ones still open unchanged.
  - **Playing shows the effects.** Today ExoPlayer plays the original files, so it would show none of them. The brief compares
    ExoPlayer's own effects with drawing by the engine, on the phone, before one is chosen. It must also be able to show two
    videos at once, for Phase 6. If the phone cannot show an effect while playing, the app says so, as described under
    "Preview" below, and the still picture stays exact.
- First: crop (with automatic black-border detection), resize, rotate, flip, pad, frame-rate change,
  deinterlace, fades (from and to black or white).
- **Crop by hand,** as with a photo: drag the corners on the picture, with a free or a fixed shape.
- **Pad** with black, a color, or a **blurred copy of the picture,** for vertical video in a wide frame and the reverse.
- **Zoom in and out during the video:** the user sets the visible part at the start and at the end, and the picture moves
  smoothly between them.
- **Rotating** by the filter turns the pixels, by any angle, and every player shows it. Phase 4 only sets a tag, in steps of
  90 degrees. When a video with such a tag goes through any filter, the tag is applied to the pixels and removed, so that
  nothing is turned twice.
- **HDR to SDR conversion:** for whole videos, for HDR clips inserted into normal video, and for JPEG frame
  grabs. Never apply it without telling the user.
  - **Result:** 8-bit BT.709 video, or sRGB for JPEG, tagged as such and without HDR metadata. PNG grabs stay as they are.
  - **Normal white** is 203 nits, the reference white for HDR in ITU-R BT.2408. It always lands on the same SDR level,
    whatever the peak, so that clips match each other. That level is a little below full white, to leave room for highlights.
  - **Peak brightness,** one value for a whole file, so that the picture does not flicker. For HDR10: MaxCLL, else the
    highest brightness of the mastering display, else 1000 nits. A value of 0 or above 10,000 counts as missing, and one below
    203 counts as 203. For HLG: 1000 nits.
  - **Highlights** between normal white and the peak are compressed, not cut off. Anything brighter than the stated peak
    becomes full white.
  - The brief fixes the SDR level of normal white and the curve, after comparing FFmpeg's choices on test clips and before the
    conversion is built. The clips include files with missing, zero and wrong brightness data.
  - **Dolby Vision and HDR10+:** their scene-by-scene data is not used. Only the HDR10 or HLG picture is converted, and
    the app says so. Dolby Vision without such a picture (profile 5) is refused with the reason.
  - **Preview:** with the conversion on, the still picture shows the converted colors, made by the same code as the
    export. If playback cannot show them, the app says so. The same goes for every filter: the still picture is exact,
    except as described under "Filters that look at other frames". If a filter fails on it, the app shows the reason
    instead of a picture without the filter.
  - **Mixed edits:** HDR clips in a normal video are converted. For normal clips in an HDR video, or HDR10 mixed with HLG,
    offer to convert the whole export to SDR. Without that, today's warning about wrong colors stays.
  - **Tests:** gray and color patches of known brightness land within a tolerance set in the brief. Tags and bit depth are
    exact. A converted still and the same exported frame, before encoding, are identical.
- Then: sound filters: compression (DRC), 3-band EQ, tempo and pitch change, fade in and out, and a volume curve drawn on
  the waveform. These change only the sound, so the picture can still be copied.
- **Find silent parts,** with a loudness limit and a shortest length. The app marks them on the timeline and shows how much would
  go. Nothing is removed until the user confirms, and it is one undo step. This is an edit, not a filter, so it also works
  without re-encoding. The cuts then move to keyframes as always, and the app shows it.
- Then: speed change (with matching audio; needs the tempo change above), area blur, logo
  removal, still image, color adjust, color lookup tables (LUT files), sharpen, denoise, logo and image overlay,
  burned-in subtitles (libass, which needs a font that ships with the app or comes from the phone).
- **Text and titles,** drawn by the same library as subtitles: font, size, color, outline, background, place on the picture, and
  start and end time.
- **Reverse playback** of a segment, with or without its sound. The engine decodes one group of pictures at a time from the
  end. The brief sets a memory limit. A group that does not fit is decoded in several passes, never dropped.
- **Freeze a frame:** the still image above, taken from the current frame and held for a chosen time. The sound pauses or runs on,
  as the user chooses.
- **Speed ramps:** the speed changes smoothly between points on the timeline, and the sound follows. Slow parts repeat frames;
  making new ones in between is not planned.
- **Shapes, arrows and drawing** on the picture, with color, thickness, and start and end time. They stay editable.
- **Blur or pixelate something that moves:** the user marks a face or an object, and the area follows it through the video. The user
  checks the result and corrects it at any frame, because a lost face would show what was meant to be hidden. The
  app says where it lost track and never guesses there. The brief chooses the tracking code, which must fit the GPL.
- **Find scene changes** and suggest cuts there, with a sensitivity setting. As with silent parts, nothing is cut until the user
  confirms, and it also works without re-encoding.
- Then: apply a filter to a time range only; before/after preview; **copy the effects** of one segment to others, all of them or
  only chosen ones.
- Last: stabilizer, and GPU processing for filters too slow on the CPU. Too slow means that the filter alone needs more
  than 125 ms for a 1080p frame on the test phone (8 frames per second), as the median over a clip. Decoding and
  encoding are not counted, because a slow encoder would hide how fast the filter is.

**LUT files:** `.cube` only, 3D, with up to 65 points per side. Others are refused with the reason.

**Filters that look at other frames,** in the still picture:

- Fades and speed change need only the time of the frame.
- An area that follows an object has to be tracked first, with progress and cancel. The result is saved in the project.
- Deinterlacing and denoising also need neighboring frames, so the engine decodes those first. Prefer filters that look
  back a fixed number of frames, as only they can be exact. If one depends on all earlier frames, the brief sets how far to go
  back and the allowed difference, and the app calls the picture "nearly exact".
- The stabilizer has to examine the whole marked part first, with progress and cancel. Until then the still picture says
  that it is not stabilized yet.

**New libraries:** zimg (HDR conversion), libass with FreeType, FriBidi and HarfBuzz (subtitles), and vid.stab (stabilizer),
built like the others in `engine/ffmpeg/build.sh`. The brief for each part checks which are really needed, their size and
their license,
and the first one sets the size limit for this phase. Filters not listed in this phase wait for a later one.

Any picture filter forces a video re-encode. The app must say so.

**Done when:** a filter chain previews and exports with matching results.

**Last step:** the [release on GitHub](#last-step-of-every-phase-the-release-on-github).

## Later phases (not started)

Phases 8 and 9 are plans in short form. The user decides the details when a phase begins, and its `BUILD_PROMPT.md` records them.
The order can change too. The longer plan is in [an old version of this file](https://github.com/SkyDontFall/ReelSeam/blob/f4f404d13a990c386893468129b1972bbd89c74b/ROADMAP.md#phase-6-layers-not-started).

## Autonomous Implementation Mandate (Phase 6 and beyond)

Starting from Phase 6, the implementing agent has **full architectural, technical, and implementation autonomy**. Everything below defines product outcomes, hard invariants, boundaries, and acceptance criteria—not prescriptive implementation recipes.

- **Full ownership of technical choices:** The agent decides internal architecture, rendering/compositing pipelines, storage schemas, concurrency models, IPC mechanisms, UI patterns, caching policies, retention limits, and third-party libraries or ML models.
- **No blocking on external briefs:** Rather than deferring decisions (such as concurrency caps, cache sizes, model selection, or performance thresholds) to separate planning briefs, the agent benchmarks on the target device, selects the best trade-off, documents the rationale in [docs/design-decisions.md](docs/design-decisions.md), and proceeds.
- **Non-negotiable invariants:**
  - **Copying stays the core:** Any edit without effects or layers must continue to export losslessly without re-encoding. Whenever layers, transitions, or effects require re-encoding, the app must clearly inform the user beforehand.
  - **Non-destructive & undoable:** Edits, transitions, overlays, and add-on outputs must preserve original files, integrate cleanly with undo/redo, and reopen identically from saved projects.
  - **Landscape parity:** Every new screen, panel, canvas interaction, and control must work properly in both portrait and landscape orientations.
  - **Offline & private:** Neither the main app nor any add-on may request network access or transmit user data off-device.
  - **GPL-3.0-or-later compliance:** Audit every new library and ML model license before integration, and update `NOTICE.md`, the in-app license screen, and [docs/basic-version.md](docs/basic-version.md) automatically.
- **Autonomous engineering guardrails (apply to Phases 6–9):**
  - **Deterministic golden-media test harness:** Generate synthetic test clips (color bars, burned-in frame timecode, 1 kHz audio beep pulses at known timestamps, dual-camera shifted tracks) so automated tests mathematically verify A/V sync within tolerance (`< 20 ms`), frame-exact transitions, alpha transparency, and chroma key output.
  - **Explicit performance & memory budgets:** Define and verify concrete pass/fail budgets per phase (peak RSS memory ceiling during 4K export, preview frame-drop threshold that triggers quality step-down, and startup recovery latency) and record measured numbers in [docs/design-decisions.md](docs/design-decisions.md).
  - **Project schema migration contract:** Every phase that extends the project format (layers, keyframes, transitions, presets, sidecar captions/masks) must bump the schema version and include automated forward-migration tests loading real fixture files from all prior versions (`v1` through `vN`).
  - **Self-directed quality gate:** Before marking any phase done, run the [design check](docs/design-check.md) (evaluating speed, memory, battery, and simplicity), pass the [phase check](docs/phase-check.md) on desktop and a real phone, fix all regressions, and prepare both debug and signed shipping APKs for release approval.

---

## Phase 6: layers, compositing and motion (done, 29 December 2026)

Until Phase 5, one picture is shown at a time. In this phase, multiple visual layers and audio tracks are combined simultaneously. Requires the Phase 5 effects pipeline. Parts A, B, and C follow the incremental build rules of Phase 4 (each leaves a working app, with one combined design check, phase check, and GitHub release at the end of the phase unless split earlier by the user).

### Part A: transitions, sound mixing and slideshows

- **Multi-track audio mixing:** Mix multiple simultaneous audio sources into a single output track without digital clipping. If automatic attenuation or limiting is applied to prevent clipping, notify the user.
- **Segment transitions:**
  - Support **crossfade** (video and audio), **wipe**, **slide**, and **zoom** between adjacent segments.
  - Transitions consume only existing frames inside the adjacent segments—shortening the total edit by the transition duration and displaying that clearly—and cannot exceed the length of the shorter segment.
  - Cutting, moving, or deleting a segment in a way that invalidates a transition must atomically remove that transition in the same undo step and notify the user.
- **Photo slideshow generator:** Let the user select photos, set their order, per-photo duration, transition type, and optional slow zoom. Respect EXIF orientation tags automatically. The result must materialize as a standard editable timeline project that can be modified further.

### Part B: multi-layer video, graphics and compositing

- **Layer tracks & track controls:** Support multiple overlay tracks above the main video track holding video clips, static images, animated images, or text. Provide per-track **Mute**, **Hide**, and **Lock** toggles so synced tracks cannot be shifted accidentally.
- **Multi-video compositing & direct manipulation:** Support playing and compositing multiple videos simultaneously. Users can move and resize layers directly on the canvas with touch gestures or via exact numeric inputs. Each layer has independent crop, opacity, z-order, start/end timing, and volume controls.
- **Canvas alignment snapping & safe-area guides:** Provide center-line and rule-of-thirds snapping when dragging layers or text on the canvas, plus toggleable safe-area overlays (e.g., 9:16 social/Reels/Shorts margins).
- **Blend modes & basic shape masking:** Support standard layer blend modes (`Multiply`, `Screen`, `Overlay`) and simple geometric masks (rectangle, circle, vignette) with configurable edge feathering.
- **Split-screen layouts:** Provide side-by-side, top-and-bottom, and up to 4-pane grid layouts with draggable divider borders.
- **Animated overlays:** Support GIF and APNG with transparency (play-once or loop). Benchmark and include animated WebP if licensing (`libwebp`) and performance fit cleanly.
- **Adaptive concurrency & preview scaling:** Benchmark concurrent decode and composite throughput on the target phone to set a safe layer concurrency limit. If real-time preview falls behind, dynamically lower preview quality and notify the user. Export quality is never reduced.
- **HDR/SDR consistency:** Mixed HDR and SDR layers must follow the mixed-edit color-space and tone-mapping rules from Phase 5.
- **Audio-based multi-source alignment:** Align two recordings of the same event (e.g., dual cameras or camera plus external recorder) by analyzing their audio tracks. Display a confidence score, leave alignment untouched when no reliable match is found, and measure/report clock drift on long recordings.
- **Background proxy media:** Optionally generate lightweight stand-in copies of heavy source videos in a bounded app cache for smooth editing and playback. Automatically regenerate evicted proxies when needed. Exports, still previews, and frame grabs always use the original source files.

### Part C: keyframed motion, chroma key and audio workflows

- **Keyframe animation with easing:** Animate a layer's position, scale, rotation, and opacity over time via timeline keyframes. Support per-keyframe easing curves (`Linear`, `Ease In`, `Ease Out`, `Ease In-Out`).
- **Green screen (chroma key):** Make a chosen key color transparent with configurable strength/threshold and edge softness.
- **Speech-driven audio ducking:** Automatically lower background music volume when speech is detected, with user-configurable attenuation depth and attack/release speed.
- **Beat detection & rhythm snapping:** Analyze music tracks to place beat markers on the timeline that integrate with Phase 4 snapping. Allow manual tempo (BPM) entry and beat-grid offset shifting for tracks where auto-detection is inaccurate.
- **Live voiceover recording:** Record voiceover directly while the edit plays. Request microphone permission only when the user taps "Record", stop recording immediately if the app leaves the foreground, save the recording as a standalone project-referenced audio file, and compensate for device audio latency so the recording lands where it was spoken.

**Compositing performance mandate:** Before building Part B, benchmark dual-1080p and dual-4K compositing across available decoder options and adopt the rendering path (GPU/OpenGL/Vulkan vs. CPU) that meets performance and memory budgets. Document the findings in [docs/design-decisions.md](docs/design-decisions.md).

**Done when:** Using both real clips and the golden-media test harness, an edit combining a crossfade, two simultaneous videos, a masked/blended layer, a keyframed eased animated overlay, and ducked background music plays smoothly, exports with matching visuals and A/V sync within `< 20 ms`, and reopens identically from a saved project (including backward compatibility with prior project versions).

**Last steps:** the [design check](docs/design-check.md), then the [phase check](docs/phase-check.md), then the [release on GitHub](#after-the-phase-check-the-release-on-github).

---

## Phase 7: batch work and larger projects (done, 30 December 2026)

"Larger projects" has no dependency on the job queue; the agent may implement Parts A, B, and C in whichever order is cleanest.

### Part A: export presets, edit templates and batch naming

- **Export presets:** Save reusable export profiles containing encoder/container settings, audio processing, and filter chains—with no timestamps, file paths, or track indices so they apply to any video. Validate compatibility against each video and device before enqueueing, surfacing unsupported options upfront.
- **Edit templates:** Repeat the cut structure of a single-video, chronologically ordered edit across multiple videos (e.g., trimming identical intros/outros from a series), optionally paired with an export preset.
  - Reject edits containing multiple source videos, layers, or external audio tracks with a clear reason.
  - Store cuts as time offsets (never frame numbers) anchored to either the start or the end of the file, landing on the first frame at or after that time (with standard keyframe snapping for lossless exports).
  - Never guess or silently alter incompatible files: exclude videos that are too short or produce overlapping cuts, explaining why.
  - Show a pre-flight summary of every video's resulting length, adjusted cut points, and errors before execution begins.
- **Batch output naming templates:** Support filename pattern tokens (e.g., `{name}_cut`, `{name}_{date}`, `{index}`) for queued exports and templates while preserving the never-overwrite guarantee from Phase 4.

### Part B: fault-tolerant background job queue

- **Scope:** Queue video exports and audio-only exports in the background. Frame grabs remain immediate and outside the queue.
- **Persistence & survival contract:** Persist queue state after every state transition so the queue satisfies every row below:

| What happens | Required queue behavior | Strike against the running job |
|---|---|---|
| The app is backgrounded or screen turned off | Keeps running | No |
| App crashes, or Android kills it for memory/resources | Preserved; resumes when the user reopens the app (never auto-restarts silently) | Yes |
| Phone restarts or app is updated | Preserved; resumes when the user reopens the app | No (unclear cause counts, e.g., Android 10) |
| User force-stops the app | Preserved; resumes when the user reopens the app | No (unclear cause counts, e.g., Android 10) |
| Android background execution time limit is reached | Pauses cleanly; resumes when the user opens the app | No |
| Insufficient free space before a job starts | Job waits as "needs space"; remaining jobs proceed | No |
| Source video moved, changed, or unreadable | Job waits as "needs its file" (with relink flow); remaining jobs proceed | No |
| Device overheats or battery drops below threshold (if enabled) | Pauses cleanly; resumes when safe or user resumes | No |

- **Thermal & battery-aware throttling:** Provide a user-toggleable guard (using Android thermal status APIs such as `PowerManager.getCurrentThermalStatus()` and battery state) to pause batch exports during overheating or low battery without counting as a strike.
- **Poison-pill protection (two-strike rule):** Interrupted jobs delete their partial outputs and restart from the beginning. After two self-attributable interruptions (crashes, resource kills, or unidentifiable kills on older Android versions), mark the job as failed with the reason so it cannot block the queue forever. Provide a manual "Try again" action that resets strikes to zero. Use `ApplicationExitInfo` on Android 11+ and reliable reboot detection to avoid false strikes.
- **Exactly-once, idempotent output publication:** Persist lifecycle milestones before advancing to the next step so no job is ever lost or exported twice across process death:
  1. Running (recording pending/hidden output file URIs/paths).
  2. Output complete (written, closed, and flushed to storage).
  3. Output published (visible to other apps / MediaStore).
  4. Job finished.
  - On startup, recover Step 1 jobs by deleting unfinished files and re-queuing under strike rules; recover Step 2/3 jobs by idempotently publishing if still pending (`IS_PENDING`) and marking finished with no strike. Handle already-visible or user-deleted outputs gracefully (flagging Step 2 missing files as "result missing" with "Try again").
  - **Startup ordering:** Recovery must finish *before* orphan-file cleanup (`ExportManager.cleanUp`) or new exports begin, and must handle Android 10 safely via the persisted Step 1 output addresses.
- **Storage & URI permission hygiene:**
  - Verify free storage before each queued job starts.
  - Take persistable read permissions when adding media (warning immediately if the source provider disallows it). Manage Android's persistable URI quota carefully: release only permissions acquired by the queue when confirmed unused by any job, active edit, recent file, or saved project (when in doubt, keep it).
- **Android 15+ background time limits:** Handle `mediaProcessing` foreground service timeouts (`Service.onTimeout` / 6 hours per 24 hours in background): stop the active job within the grace window, delete partial output, return it to the front of the queue with no strike, notify the user of remaining jobs and to reopen the app, and auto-resume upon foreground entry. If a single job exhausts an entire background window on its own, classify it as "too long for the background" (requiring foreground execution) so other jobs can proceed. Verify foreground-open exemption on-device.

### Part C: larger projects

- **Collect a project:** Archive a project and all referenced media (videos, sounds, images, and sidecar add-on outputs) into a user-chosen folder by **copying** (never moving) after checking free space. On another phone or fresh install, picking that folder once relinks every asset automatically via metadata (name, size, duration).
- **Reusable intro, outro and watermark:** Save branding assets once for one-tap insertion into any edit or preset-driven batch application. Automatically adapt overlays to the edit's resolution and aspect ratio; intros/outros follow Phase 2 lossless join rules and warn if they force a re-encode.
- **Automatic project versions:** Automatically retain timestamped, edit-only project snapshots (bounded retention chosen and documented by the agent) that users can open as new projects without duplicating media files.

**Done when:** Using debug-only crash-injection hooks (simulating process death at all 4 lifecycle steps, low disk space, and `adb`-shortened Android 15+ FGS timeouts), a queue of 5+ jobs (including a missing-file job) completes every recovery scenario with zero lost or duplicated outputs and accurate strike counts (two force-stops on Android 11+ and two time-limit pauses on any version never fail a job). One edit template executes cleanly across mixed frame rates and lengths (excluding a too-short clip) with batch naming tokens. A collected project (2 videos, external audio, image) reopens after wiping app data or on a second device and exports an identical result.

**Last steps:** the [design check](docs/design-check.md), then the [phase check](docs/phase-check.md), then the [release on GitHub](#after-the-phase-check-the-release-on-github).

---

## Phase 8: captions add-on & unified add-on protocol (done, 31 December 2026)

Automatic on-device speech-to-text captions. Because speech models are large, this ships as a **separate, optional APK** so the main app stays lean. This phase depends only on Phase 5 and the Phase 4 signing key and may be built before Phases 6 and 7.

### Unified ReelSeam Add-On Protocol (v1)

Design one reusable, versioned cross-app contract in Phase 8 that also powers all Phase 9 add-ons without retrofitting:

- **Strict isolation & zero main-app bloat:** The main app works completely without any add-on installed and contains no add-on engines or model weights. Uninstalled add-on menu items explain what the add-on does, its approximate APK size, and where to get it.
- **Signature-locked IPC:** Restrict cross-app communication exclusively to APKs signed with the same Phase 4 release key (`signature`-level Android permission).
- **Large-payload streaming:** Transfer audio, frames, and masks via `ParcelFileDescriptor` / shared memory (never hitting Android's 1 MB Binder limit).
- **Protocol & capability negotiation:** Expose explicit protocol version numbers and capability discovery so version mismatches tell the user clearly which APK to update.
- **Offline, progress, cancellation & crash isolation:** Neither APK may request network access. Progress updates and cancellation match export UX; if an add-on crashes or is killed by Android, the main app's edit remains intact and displays a clear error.

### Captions Add-On Requirements

- **Data minimization:** The main app sends only the edit's audio payload—never video frames or filenames—and receives timestamped captions back.
- **Editing & timeline sync:** Present captions in an editable list inside the main app, supporting SRT export and Phase 5 burn-in subtitles. Subsequent timeline cuts keep captions synchronized with their spoken audio.
- **Silence & speech-segment navigation (optional rough-cut helper):** Leverage caption timestamps to let users jump between spoken segments or highlight/select long silences for quick trimming.
- **Autonomous engine & model selection:** Benchmark on-device engines and models (starting with `whisper.cpp` and competitive GPL-compatible alternatives) on the test phone for APK size, peak heap/native RAM, cold-start inference speed, word error rate, timestamp accuracy, language support, distribution size limits, and licensing. Document the selection and measured smoke-test budgets in [docs/design-decisions.md](docs/design-decisions.md).

**Done when:** With the add-on installed, a known speech test clip produces captions within documented word-error, timing, memory, and speed budgets. Without the add-on, with a mismatched protocol version, and when the add-on is killed mid-job, the main app stays stable and reports what went wrong. Automated APK inspection confirms zero speech-engine code or weights exist in the main app APK.

**Last steps:** the [design check](docs/design-check.md), then the [phase check](docs/phase-check.md), then the [release on GitHub](#after-the-phase-check-the-release-on-github), for both apps.

---

## Phase 9: modular on-device AI add-ons (noise removal built and tested on a phone, the others open)

**Noise removal needs no add-on:** a model of 0.3 MB does it in the main app, without a sidecar file (2 January 2027, decisions 97 and 98 in
[docs/design-decisions.md](docs/design-decisions.md)). The checks are in [docs/phase-9-checks.md](docs/phase-9-checks.md).
The other two are not started. The user chose person background removal as the next one (2 January 2027).

**For later: "best quality" noise removal as an optional add-on** (the user's choice, 2 January 2027; not started, no date). DeepFilterNet3 did clearly
better on the desktop than the model in the app: PESQ 3.18 against 2.39, with 2.17 for no noise removal. But it needs about 17 times as long, and its
program has 27 MB. The model in the app stays as it is, and works without the add-on. First measure speed and memory on a phone. The numbers are in decision 97.

Each capability below ships as its own standalone APK built on the **ReelSeam Add-On Protocol v1** from Phase 8, inheriting all signature-security, offline, versioning, progress/cancel, crash-isolation, and on-device memory/speed smoke-test requirements. Add-ons ship independently in the order chosen by the user.

| Add-on | Main app sends | Add-on returns | Requires |
|---|---|---|---|
| **Speech background noise removal** | Audio of one track | Cleaned audio of exact identical duration | Phase 8 |
| **Person background removal (no green screen)** | Downscaled frames of one chosen clip (no filename) | Per-frame alpha segmentation mask | Phases 6 & 8 |
| **Caption translation** | Timestamped caption text | Translated text preserving timestamps | Phase 8 |

- **Non-destructive & portable results:** Original media is never altered. Cleaned audio, segmentation masks, and translations are toggleable, undoable, and stored as sidecar data alongside the project so exports produce identical results even if the add-on is later removed—and travel automatically when a project is collected in Phase 7.
- **Controls & privacy notices:**
  - **Noise removal:** Support wet/dry blending with the original track. *(Autonomy note: if benchmarking finds a GPL-compatible noise-suppression model small enough to bundle into the main app with negligible APK impact, document the numbers and decide or propose direct integration.)*
  - **Background removal:** Show a clear one-time notice the first time video frames leave the main app for this add-on. Support mask edge softness/feathering.
  - **Caption translation:** Present translations as editable drafts alongside the original text with a clear notice that machine translations may be inaccurate. Decide the cleanest packaging strategy for language-pair models.
- **Autonomous engine & model selection:** Benchmark candidate engines/models on real hardware for size, peak memory, latency, output quality, and GPL compatibility before implementation, documenting budgets and trade-offs in [docs/design-decisions.md](docs/design-decisions.md).

**Done when (for each add-on):** Output on test clips meets documented quality, A/V sync, peak-memory, and speed budgets; exports succeed identically after uninstalling the add-on; and the main app handles absent add-ons, protocol mismatches, and mid-run kills cleanly.

**Last steps:** the [design check](docs/design-check.md), then the [phase check](docs/phase-check.md), then the [release on GitHub](#after-the-phase-check-the-release-on-github), for the main app and the add-on.

---

## Idea: a small version for very basic use (not decided)

Maintain clean library boundaries so a stripped-down variant can be built later. Update [docs/basic-version.md](docs/basic-version.md) whenever any phase adds a library (recording what it does, its size impact, what breaks without it, and code entry points).

## Not planned

Not possible or not allowed on Android:

| Avidemux feature | Why not | Instead |
|---|---|---|
| Downloadable plugins | Google Play does not allow apps to download native code | Features built in, or an add-on that the user installs as its own app (Phases 8 and 9) |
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
| Joining numbered split files automatically | Android gives an app only the files the user picks. Finding the other parts would need access to the whole folder, to save one selection of a few files. Image sequences do ask for the folder, because they have hundreds | Select all parts at once to append |
| Artistic filters, 360 flattening | Low value | On request |
| Translated interface | English only for now | None |

## License

Open source, GPL-3.0-or-later. x264, x265 and FFmpeg's GPL filters (for example `eq`, `hqdn3d` and `delogo`) can be used. Anyone who receives the app must be offered its source.

Before a new library or ML model goes in, verify that the license of the version used is compatible with GPL-3.0-or-later. Then add it to `NOTICE.md`, the in-app license screen, and its source links. Planned so far: x264, x265, SVT-AV1 and libvpx (Phase 4), and zimg, libass, FreeType, FriBidi, HarfBuzz and vid.stab (Phase 5). Animated WebP needs libwebp (Phase 4). Each add-on of Phases 8 and 9 maintains its own attribution list for its engine and model weights.

Patent licensing for codecs is separate from the GPL and worth checking before wide distribution.