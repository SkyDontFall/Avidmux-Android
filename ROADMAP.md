# Long-term roadmap

Goal: bring the useful parts of Avidemux's feature set to Android, as a new app rather than a code
port. Each phase ships a working app. Start a phase only when the one before it passes on a real phone.

`BUILD_PROMPT.md` covers the current phase, Phase 3. Lists of FFmpeg features and licenses below should
be checked against the FFmpeg version actually built.

**Where things stand:** Phases 1 and 2 are done. Phase 3 is built, but its check on a phone is not complete, so
Phase 4 cannot start yet.

What the headings say:

- **Not started:** planned only.
- **Built, phone check open:** the features are in the app, but not all of them are proven on a phone.
- **Done:** the phase check has passed, with the date.

"Done when" below names the hardest result of a phase or part, not all of it. A phase is done only when the phase check has
shown every requirement of its brief and of this file, one by one, in `docs/phase-N-checks.md`.

## Last step of every phase: the phase check

Every phase ends with the check in [docs/phase-check.md](docs/phase-check.md): test everything
the phase asks for, on the desktop first and then on a real phone, note and fix bugs, and repeat until a full
round finds none. Only then is the phase marked "done" here. Every new `BUILD_PROMPT.md` must list it as its last milestone.

**The design check comes just before it:** [docs/design-check.md](docs/design-check.md) questions why things were done
the way they were and whether there is a better way: faster, lighter on memory and battery, simpler or cleaner. The
phase check then tests what it changed. Every new `BUILD_PROMPT.md` must list it as the milestone before the last.

**Landscape too:** in every phase, everything must work properly in landscape mode as well as portrait. The
phase check ends by testing this.

**Which phones:** a phase needs one real phone, the one available. That proves the app on that phone only, and every
document says so. Do not claim that hardware encoding or decoding works on phones in general before the phone tests
have passed on phones with chips from at least two makers.

## Phase 1: the four basics (done, 23 December 2026, checked together with Phase 2)

Lossless trim, frame-exact trim, insert with re-encode, frame grab, background export.
Formats: MP4, MOV, MKV, TS and AVI in; MP4 and MKV out. See `README.md` for known limitations.

## Phase 2: real editing (done, 23 December 2026)

All tests pass on a Xiaomi 23049PCD8I (Snapdragon 7+ Gen 2, Android 17), version 0.2.2. `docs/phase-2-checks.md` lists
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
  6, or it fails for a reason the app cannot detect beforehand, remove the experiment and list it under "Not planned".

**Done when:** a multi-cut edit exports losslessly and reopens from a saved project.

**Last step:** the [phase check](docs/phase-check.md).

## Phase 3: audio (built, phone check open)

Version 0.3.0. The desktop tests passed when it was built. The phone check began and found bugs 8 to 13 (`BUGS.md`), all fixed
since, but no full round without new bugs is recorded. The design check is open too.
[docs/phase-3-checks.md](docs/phase-3-checks.md) lists what is missing. **Phase 4 waits until this is done.**

- Pick, keep or remove audio tracks; track language labels.
- Save only the audio track, copied without re-encoding where a suitable file type exists.
- Add external audio files.
- Time shift, gain, normalize, resample, channel mixing and remapping.
- Audio-only re-encode while video is copied (AAC, AC3, FLAC, PCM; Opus and MP3 with extra libraries).
- Moved to Phase 5: compression (DRC), 3-band EQ, tempo and pitch change.

**Done when:** audio stays in sync through a multi-segment export with a shifted track, and every row of
[docs/phase-3-checks.md](docs/phase-3-checks.md) has passed: track choice, added files, processing, each codec and
container, saving only the audio, and preview.

**Last steps:** the [design check](docs/design-check.md), then the [phase check](docs/phase-check.md).

## Phase 4: formats and encoder settings (not started, waits for Phase 3)

Four parts, built in this order. Each has its own "done when" and leaves a working app to try out, but **a part is not
released on its own.** The design check and the phase check come once, after the last part, and only then is there a release.

If a part gets stuck, or the finished ones should be released sooner, the user can decide to move the remaining parts
to a later phase. `BUILD_PROMPT.md` then ends with the parts that are built, and both checks run on those before the
release, as for any phase. After Part A, ask the user which they want, because the screen changes need none of the
later parts.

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
- Videos can be opened with full access, with limited access and with none. With limited access, the button adds more videos
  to the picker. Taking the access away in Android's settings does not crash the app or lose the edit.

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
  is not offered. The table names the phones.

**Done when:** every entry in the brief's list is either offered, with its checks passed, or marked "no" or "untested" with
the reason. "Untested" is allowed only if the test phone lacks the hardware, so it does not hold up the phase. Entries added
later do not reopen this part.

### Part C: encoder settings

- Encoder controls: codec, bitrate or quality, keyframe interval, resolution.
- Saved defaults for export settings.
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
file shows the chosen codec, resolution and keyframe interval. How close the bitrate must be is set in the brief.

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

**Last steps:** the [design check](docs/design-check.md), then the [phase check](docs/phase-check.md).

## Phase 5: video filters (not started)

"First", "then" and "last" below are parts, with the same rules as in Phase 4. The brief gives each a "done when".

- First: crop (with automatic black-border detection), resize, rotate, flip, pad, frame-rate change,
  deinterlace, fades.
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
- Then: sound filters: compression (DRC), 3-band EQ, tempo and pitch change.
- Then: speed change (with matching audio; needs the tempo change above), area blur, logo
  removal, still image, color adjust, color lookup tables (LUT files), sharpen, denoise, logo and image overlay,
  burned-in subtitles (libass, which needs a font that ships with the app or comes from the phone).
- Then: apply a filter to a time range only; before/after preview.
- Last: stabilizer, and GPU processing for filters too slow on the CPU. Too slow means that the filter alone needs more
  than 125 ms for a 1080p frame on the test phone (8 frames per second), as the median over a clip. Decoding and
  encoding are not counted, because a slow encoder would hide how fast the filter is.

**LUT files:** `.cube` only, 3D, with up to 65 points per side. Others are refused with the reason.

**Filters that look at other frames,** in the still picture:

- Fades and speed change need only the time of the frame.
- Deinterlacing and denoising also need neighboring frames, so the engine decodes those first. Prefer filters that look
  back a fixed number of frames, as only they can be exact. If one depends on all earlier frames, the brief sets how far to go
  back and the allowed difference, and the app calls the picture "nearly exact".
- The stabilizer has to examine the whole marked part first, with progress and cancel. Until then the still picture says
  that it is not stabilized yet.

**New libraries:** zimg (HDR conversion), libass with FreeType, FriBidi and HarfBuzz (subtitles), and vid.stab (stabilizer),
built like the others in `engine/ffmpeg/build.sh`. The brief for each part checks which are really needed, their size and
their license,
and the first one sets the size limit for this phase. Filters not listed in this phase wait for a later one.

Any filter forces a video re-encode. The app must say so.

**Done when:** a filter chain previews and exports with matching results.

**Last steps:** the [design check](docs/design-check.md), then the [phase check](docs/phase-check.md).

## Phase 6: batch work (not started)

- **Job queue** that runs in the background.
- **Presets: how to export.** A preset holds export settings, sound processing and filter chains. It holds no times, files or
  track numbers, so it fits any video. What a video or phone cannot do is shown before the job is added.
- **Edit templates: which part to keep.** A separate feature that repeats the cuts of one edit on many videos, for example
  to remove the same intro and outro from a series. A preset can be added to it.
  - Only an edit of a single video, with its parts in their original order, can become a template. Edits with several
    videos or added audio files cannot, and the app says why.
  - Each cut is stored as a time, not a frame number, so frame rates may differ. The user chooses for each whether it
    counts from the start or from the end of the video. It falls on the first frame at or after that time; a lossless
    export then snaps it as always.
  - A video too short for a cut, or whose cuts would overlap, is not changed or guessed at. It is left out, with the reason.
  - Before anything starts, a list shows every video with its resulting length, moved cuts and problems.

**What the queue survives.** It is saved after every change.

| What happens | The queue | Strike against the running job |
|---|---|---|
| The app is left, or the screen turned off | Keeps running | No |
| The app crashes, or Android ends it for using too much memory or other resources | Is kept, and continues when the user opens the app, not by itself | Yes |
| The phone restarts, or the app is updated | The same | No, but an unclear reason counts, as on Android 10 |
| The user force-stops the app | The same | No, but an unclear reason counts, as on Android 10 |
| Android's time limit is reached | Pauses, and continues when the user opens the app | No |
| There is too little free space for a job | That job waits as "needs space", and the others go on | No |
| A video was moved, changed or can no longer be read | That job waits as "needs its file", and the others go on. The user locates the video, as in projects | No |

**Interrupted jobs** start again from their beginning, and their unfinished files are deleted.

- **Two strikes:** a job is marked as failed when it was running during two interruptions that it may have caused
  itself: a crash, or Android ending the app for using too much memory or other resources.
  Otherwise one bad job could block the queue forever.
- **Not counted:** Android's time limit (see below), anything the user does, such as a force stop or closing the app, and a
  restart or an app update.
- Android 11 and newer tell the app why it ended
  ([ApplicationExitInfo](https://developer.android.com/reference/android/app/ApplicationExitInfo)). How exact that is
  depends on the phone, and Android 10 says nothing. An unclear reason counts, because an endless crash is worse than a
  job that has to be started again by hand. The brief says how a restart of the phone is recognized.
- A failed job stays in the list with the reason and a "Try again" button, which sets the count back to zero.

**No job is lost or done twice.** Android cannot publish a file and save the queue in one step, so the queue saves each step
before the next begins:

1. The job is running, with the address of each hidden output file.
2. The output is complete: written, closed and flushed to storage.
3. The file is published, so that other apps see it.
4. The job is finished.

When the app starts, a job found at step 1 has its files deleted and starts again, by the rules above. A job found at
step 2 or 3 only has its files published, if they are not yet, and is marked as finished; it gets no strike.

- **Publishing twice does no harm:** look at the file first. Still hidden (`IS_PENDING`): publish it. Already visible:
  change nothing, not even the name. Gone at step 3: the user deleted it, so the job is finished and is not repeated.
  Gone at step 2: it cannot be known whether the user deleted it or it was never visible, so the job waits as "result
  missing" with a "Try again" button.
- **Order at the start:** today's clean-up (`ExportManager.cleanUp`) deletes every hidden file, complete ones too, and
  begins as soon as `ExportManager` is created. It has to wait until the recovery is done, and new exports have to
  wait for both.
- **Android 10:** that clean-up does nothing there, because Android 10 cannot list hidden files safely. The recovery deletes
  unfinished files by the addresses saved in step 1, so it works there too.

**What the queue takes:** video exports and exports of only the sound. Frame grabs are short and stay outside it.

**Free space** is checked before each job starts, as the engine does for videos today, because earlier jobs fill the storage.

**Access to the videos:**

- Take lasting read permission when a video is added. If the other app does not allow that, say so then.
- Android limits how many such permissions an app can hold, and the app never gives any back today. The brief checks
  the number.
- The queue gives back only a permission that it took itself, and only if no job, recent file, current edit or project
  uses the video. Project files can lie anywhere, so the app remembers the videos of every project it saved or opened.
  In doubt, keep it.

**Android's time limit.** From Android 15 on, a foreground service of the type `mediaProcessing`, which exports use, may
run 6 hours in 24 hours in the background. Android then calls `Service.onTimeout`, and the service must stop within
seconds or the app crashes. Opening the app resets the time. Source:
[Foreground service timeouts](https://developer.android.com/develop/background-work/services/fgs/timeout). Today a single
export then fails with a message (`ExportService.onTimeout`). The queue must do more:

- **Pause:** stop the running job, delete its unfinished file and put it back at the front. The other jobs stay in the
  queue.
- **No strike:** the limit counts all jobs together, so a good job can be hit only because others ran before it.
- **A job too long for the background:** if a job began with the full time and used it all alone, trying again in the
  background cannot work. It is set aside as "too long for the background", the others go on, and the user can start it while
  keeping the app open. The brief first tests that an open app is not stopped by the limit.
- **Tell the user:** a notification says that Android's time limit paused the queue, how many jobs are left, and to
  open the app to continue.
- **Continue:** by itself as soon as the app is opened, never from the background, where Android refuses the start.
- **Test:** the page above gives the `adb` commands that shorten the limit.

**Done when:** a queue of at least five jobs, one of them with a missing file, gets through each row of the table
above and Android's time limit, with no job lost or done twice, and reports each job's result. A test ends the app at
each of the four steps above. On Android 11 or newer, two force stops do not fail a job. Reaching the time limit twice
does not fail one on any version. One template is applied to videos of different lengths and frame rates, one of them
too short.

**Last steps:** the [design check](docs/design-check.md), then the [phase check](docs/phase-check.md).

## Not planned

Not possible or not allowed on Android:

| Avidemux feature | Why not | Instead |
|---|---|---|
| Downloadable plugins | Google Play does not allow apps to download native code | Features built in |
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
FreeType, FriBidi, HarfBuzz and vid.stab (Phase 5).

Patent licensing for codecs is separate from the GPL and worth checking before wide distribution.
