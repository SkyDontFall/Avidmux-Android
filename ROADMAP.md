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

When a phase is done, it is released on [GitHub](https://github.com/SkyDontFall/Avidmux-Android/releases), with the user's OK.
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
- Subtitles that are pictures, data tracks, attached files and further video tracks are named and left out. The app does not show subtitles over the picture.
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
  their order. The app says all this before the export and saves them to `Download/AvidmuxPort`, not among the videos.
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

## Phase 5: video filters (not started)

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

Phases 6 to 9 are directions only. What each one contains, how it works, its limits and when it is done are all open. The user
decides that when the phase begins, and its `BUILD_PROMPT.md` records it. The order can change too.

### Phase 6: layers

Show more than one picture and hear more than one sound at a time: for example transitions, overlays and background music.

### Phase 7: batch work and larger projects

Make it easier to export many videos, to repeat the same work, and to keep and move large projects.

### Phase 8: captions

Turn speech into captions, probably as an add-on beside the main app.

### Phase 9: more add-ons

Other functions that may be too large for the main app, such as removing noise, removing backgrounds or translating captions.

## Idea: a small version for very basic use (not decided)

The user wants to be able to make a stripped-down app later. [docs/basic-version.md](docs/basic-version.md) lists what each library does, its size,
what is lost without it, and where to start in the code. Update it when a phase adds a library.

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

Open source, GPL-3.0-or-later. x264, x265 and FFmpeg's GPL filters (for example `eq`, `hqdn3d` and
`delogo`) can be used. Anyone who receives the app must be offered its source.

Before a new library goes in, check that the license of the version used fits the GPL. Then add it to `NOTICE.md`, the
license screen and its source links. Planned so far: x264, x265, SVT-AV1 and libvpx (Phase 4), and zimg, libass,
FreeType, FriBidi, HarfBuzz and vid.stab (Phase 5). Animated WebP needs libwebp (Phase 4).
An add-on that is its own app has its own list.

Patent licensing for codecs is separate from the GPL and worth checking before wide distribution.
