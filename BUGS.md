# Bug list

A bug is a result that does not agree with a requirement in `BUILD_PROMPT.md` (each phase has its own, see the git
history) or `ROADMAP.md`.

This file has the full write-up of open bugs only. When a bug is fixed, move its write-up to
[BUGS_FIXED.md](BUGS_FIXED.md) and leave one line with its number and title under "Fixed". Read a write-up there only
if something similar happens again. A bug that comes back moves back here and is open again. Numbers are never reused.

Each write-up has: status, requirement, steps, expected, actual, cause, test.

## Open

### 35. Hidden lines of a video from the phone's encoder can hold old bytes from memory

- **Status:** open. The user decided on 26 December 2026 to release 0.4.0 with it, and to repair it in Phase 5. Found on 26 December 2026, when the check of the phone's encoder skipped itself on a phone with Android 16
- **Requirement:** The phone's encoder gets exactly the pictures of the edit (Phase 4, Part D). The same export makes the same file, if the encoder can do that.
- **Steps:** Export `size_1920x1080.mp4` several times with the phone's HEVC encoder at 6000 kbit/s and compare the packets. Then do it with a shorter side of 180.
- **Expected:** The same packets each time, except for what the encoder itself does: measured alone, with the same bytes in the whole buffer, this phone's encoder made another
  file in 6 of 1442 runs. That is not this bug.
- **Actual:** At 1080 lines, 4 of 4 exports differed in one run, and 1 of 6 in another. At 180 lines, 4 of 4. With 720 and 144 lines, all 35 of the same runs were alike.
  The frames, their number and their times are right. Two exports of 180 lines differed in the visible picture by 58 to 67 dB, at most 7 of 255 steps in the frames that were
  looked at, which nobody sees. Below the picture, in lines that players cut off, one file had values up to 255 that belong to no frame. Where they come from is not known.
- **Cause:** FFmpeg's `mediacodecenc.c` rounds the size up to a multiple of 16 and tells the encoder to encode all of it, so 1080 lines become 1088 and 180 become 192.
  `copy_frame_to_buffer` fills only the lines of the picture (also with our patch `0001`). The rest keeps what was in the buffer before, and the encoder encodes it and spends bits on it.
  With the encoder alone, 8 exports of 180 lines had 8 different contents there and made 8 different files. When these lines were cleared, all 8 were the same.
  From the code, columns have the same problem if the width is not a multiple of 16, and so does the phone's H.264 encoder. Neither was measured.
- **Possible repair, not made:** In patch `0001`, repeat the last line and column of the picture up to the size that the encoder was given. This needs a new build of FFmpeg.
- **Test:** `HardwareDecodingTest.thePhonesEncoderMakesTheSameFile` skips itself because of this. After the repair it should pass on that phone, apart from the rare other file of the encoder.
  `HardwareDecodingTest.thePhonesEncoderGetsTheSamePictures` proves the requirement for the phone's decoder with sizes that have no such lines.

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
