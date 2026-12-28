# Bug list

A bug is a result that does not agree with a requirement in `BUILD_PROMPT.md` (each phase has its own, see the git
history) or `ROADMAP.md`.

This file has the full write-up of open bugs only. When a bug is fixed, move its write-up to
[BUGS_FIXED.md](BUGS_FIXED.md) and leave one line with its number and title under "Fixed". Read a write-up there only
if something similar happens again. A bug that comes back moves back here and is open again. Numbers are never reused.

Each write-up has: status, requirement, steps, expected, actual, cause, test.

## Open

### 39. On a phone, a GIF layer shows almost nothing

- **Status:** open. Fix in the build script, not yet tested on the phone.
- **Requirement:** a GIF layer shows the pictures of its file at their times.
- **Steps:** on a phone, add a GIF as a layer.
- **Expected:** each picture of the GIF, as on the desktop.
- **Actual:** only a few lines of it, and its length is wrong (29.3 s for a GIF of 4 s).
- **Cause:** the phone's FFmpeg was built without the GIF parser, so the reader handed out blocks of 1,024 bytes instead of pictures. The desktop's FFmpeg has all parsers, so no desktop test could see it.
- **Test:** `LayersPhoneTest#animationsAreReadAndExported`.

## Fixed

- [1](BUGS_FIXED.md#1-a-search-for-black-frames-can-crash-the-app-when-its-video-is-closed). A search for black frames can crash the app when its video is closed
- [2](BUGS_FIXED.md#2-turning-the-phone-answers-the-question-about-the-last-edit). Turning the phone answers the question about the last edit
- [3](BUGS_FIXED.md#3-the-wrong-still-picture-after-stopping-at-the-current-frame). The wrong still picture after stopping at the current frame
- [4](BUGS_FIXED.md#4-the-app-can-crash-when-one-short-export-follows-another). The app can crash when one short export follows another
- [5](BUGS_FIXED.md#5-the-app-crashes-and-loses-the-export-when-many-have-the-same-name). The app crashes and loses the export when many have the same name
- [6](BUGS_FIXED.md#6-joined-h264-videos-in-mp4-have-the-tag-avc1-not-avc3). Joined H.264 videos in MP4 have the tag `avc1`, not `avc3`
- [7](BUGS_FIXED.md#7-in-landscape-some-channels-cannot-be-reached-when-choosing-each-one). In landscape, some channels cannot be reached when choosing each one
- [8](BUGS_FIXED.md#8-the-app-offers-ac3-in-mkv-which-android-cannot-read-and-leaves-out-opus-and-flac-in-mp4-which-it-can). The app offers AC3 in MKV, which Android cannot read, and leaves out Opus and FLAC in MP4, which it can
- [9](BUGS_FIXED.md#9-the-app-does-not-say-that-android-cannot-open-ac3-and-e-ac3-files). The app does not say that Android cannot open AC3 and E-AC3 files
- [10](BUGS_FIXED.md#10-a-wav-file-saved-without-conversion-can-be-over-01-s-too-long). A WAV file saved without conversion can be over 0.1 s too long
- [11](BUGS_FIXED.md#11-turning-the-phone-closes-sheets-and-dialogs-and-loses-a-file-being-chosen). Turning the phone closes sheets and dialogs, and loses a file being chosen
- [12](BUGS_FIXED.md#12-the-keyboard-covers-the-end-of-the-language-dialog). The keyboard covers the end of the language dialog
- [13](BUGS_FIXED.md#13-adding-an-audio-file-closes-the-audio-sheet). Adding an audio file closes the audio sheet
- [14](BUGS_FIXED.md#14-an-export-can-lose-its-end-and-still-report-success-if-its-file-cannot-be-read-any-more). An export can lose its end and still report success, if its file cannot be read any more
- [15](BUGS_FIXED.md#15-the-app-crashes-when-export-is-tapped-after-a-video-can-no-longer-be-read). The app crashes when "Export…" is tapped after a video can no longer be read
- [16](BUGS_FIXED.md#16-in-landscape-a-tall-keyboard-covers-what-belongs-to-the-field-one-types-into). In landscape, a tall keyboard covers what belongs to the field one types into
- [17](BUGS_FIXED.md#17-the-sample-rate-in-the-description-of-a-track-is-not-the-one-in-its-menu). The sample rate in the description of a track is not the one in its menu
- [18](BUGS_FIXED.md#18-the-last-half-second-of-an-edit-has-no-sound-when-playing-starts-there). The last half second of an edit has no sound when playing starts there
- [20](BUGS_FIXED.md#20-when-a-frame-cannot-be-decoded-the-picture-of-another-frame-stays). When a frame cannot be decoded, the picture of another frame stays
- [21](BUGS_FIXED.md#21-a-video-whose-file-states-another-shape-of-the-pixels-than-the-video-itself-cannot-be-copied). A video whose file states another shape of the pixels than the video itself cannot be copied
- [22](BUGS_FIXED.md#22-sound-tracks-that-ffmpeg-cannot-read-count-as-audio-tracks). Sound tracks that FFmpeg cannot read count as audio tracks
- [23](BUGS_FIXED.md#23-the-last-frame-of-a-vp9-video-in-mp4-can-get-a-wrong-length). The last frame of a VP9 video in MP4 can get a wrong length
- [24](BUGS_FIXED.md#24-a-re-encoded-video-can-be-cut-without-re-encoding-only-at-its-start). A re-encoded video can be cut without re-encoding only at its start
- [25](BUGS_FIXED.md#25-a-re-encoded-picture-of-another-size-can-get-slightly-different-colors). A re-encoded picture of another size can get slightly different colors
- [26](BUGS_FIXED.md#26-some-videos-play-without-a-picture-and-the-app-does-not-say-why). Some videos play without a picture and the app does not say why
- [27](BUGS_FIXED.md#27-a-project-with-several-large-subtitle-files-is-saved-but-cannot-be-opened-again). A project with several large subtitle files is saved, but cannot be opened again
- [28](BUGS_FIXED.md#28-with-large-text-on-a-small-phone-buttons-break-inside-words-and-texts-are-cut-off). With large text on a small phone, buttons break inside words and texts are cut off
- [29](BUGS_FIXED.md#29-after-saving-an-audio-track-the-audio-sheet-hides-the-progress-and-the-outcome). After saving an audio track, the audio sheet hides the progress and the outcome
- [30](BUGS_FIXED.md#30-the-page-about-and-licenses-hides-a-video-that-another-app-hands-over). The page "About and licenses" hides a video that another app hands over
- [31](BUGS_FIXED.md#31-in-landscape-the-label-of-the-language-field-loses-its-last-word). In landscape, the label of the language field loses its last word
- [32](BUGS_FIXED.md#32-in-landscape-the-end-of-a-long-question-cannot-be-read). In landscape, the end of a long question cannot be read
- [33](BUGS_FIXED.md#33-small-pictures-show-a-frame-that-is-not-there). Small pictures show a frame that is not there
- [34](BUGS_FIXED.md#34-the-position-line-cannot-reach-the-end). The position line cannot reach the end
- [35](BUGS_FIXED.md#35-hidden-lines-of-a-video-from-the-phones-encoder-can-hold-old-bytes-from-memory). Hidden lines of a video from the phone's encoder can hold old bytes from memory

Not a bug: 19, the markers include the frame at the end marker, not as in Avidemux. That is the rule of the Phase 1
brief. On 24 December 2026 the user decided to change the rule in Phase 4, Part A.

Before this list began, without a number (see the
[table](BUGS_FIXED.md#fixed-before-this-list-began)):

- Colors shifted when re-encoding, as FFmpeg ignored the encoder's stride and slice height
- Exports did not start in the background, as `ServiceCompat` dropped the service type
- Hidden files stayed behind when Android killed the app during an export
- The MP4 index was written after the media data
- Frame-exact exports always converted the sound
- Markers set in the wrong order shrank the range to one frame
- Later parts of a copy could start on a keyframe that needs earlier frames
- Android's reader found no video in joined H.264 MP4 files (`avc3`)
- [37](BUGS_FIXED.md#37-mixing-channels-could-damage-memory-and-crash-the-app). Mixing channels could damage memory and crash the app
- [36](BUGS_FIXED.md#36-with-large-text-the-effects-panel-broke-words-and-cut-off-buttons). With large text, the Effects panel broke words and cut off buttons
- [38](BUGS_FIXED.md#38-a-search-for-black-frames-can-find-the-wrong-frame-in-a-reversed-part-with-several-black-frames). A search for black frames can find the wrong frame in a reversed part with several black frames
