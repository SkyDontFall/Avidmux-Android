# Bug list

A bug is a result that does not agree with a requirement in `BUILD_PROMPT.md` (each phase has its own, see the git
history) or `ROADMAP.md`.

This file has the full write-up of open bugs only. When a bug is fixed, move its write-up to
[BUGS_FIXED.md](BUGS_FIXED.md) and leave one line with its number and title under "Fixed". Read a write-up there only
if something similar happens again. A bug that comes back moves back here and is open again. Numbers are never reused.

Each write-up has: status, requirement, steps, expected, actual, cause, test.

## Open

Both were reported by the user on 24 December 2026. Neither has been reproduced with a test yet. What stands under "Cause" comes
from reading the code of `47d0073`.

### 18. The sound of a very short video sometimes does not play

- **Status:** open
- **Requirement:** Playing the edit uses its sound, and changes are heard without exporting (`BUILD_PROMPT.md`, "Hearing the result").
- **Steps:** Open a video with sound and cut it in the app until 0.160 s are left (4 frames at 25 per second). Play it several times. The
  user says that the sound is missing sometimes, also when it is played many times quickly one after the other.
- **Expected:** The sound is heard every time.
- **Actual:** Sometimes there is no sound.
- **Cause:** Not known. Look first at the start of Android's audio output: it may wait until its buffer is full, and 0.160 s may be
  less than the buffer holds. Then only the end of the sound starts it. `onEnded` in `EditorViewModel` calls `pause()` at that
  moment, which may stop it before anything is heard. Find out which lengths fail, and whether a short last part after a cut
  fails too.
- **Test:** None yet. `PlayTest` only plays edits of several seconds, and it counts the sound buffers handed to the output, not what is
  heard. So a test must show that the output really played, over many repeats. If that is not practical, by hand: play an edit of
  4 frames 20 times, with a beep in it. Passes if the beep is heard 20 times.

### 19. The markers select whole frames, not points in time as in Avidemux

- **Status:** open. The user has to decide the rule first, see "Conflict".
- **Requirement:** The start and end markers select a part of the edited result (Phase 2 brief, `git show 60d2c7a:BUILD_PROMPT.md`).
- **Steps:** Open a video and zoom in until single frames can be seen. Go to a frame and tap "Set start". Go to another and tap "Set end".
- **Expected:** As in Avidemux: the current position and both markers are points in time. The selection goes from the start marker up to the
  end marker, and the frame at the end marker is not part of it.
- **Actual:** The current position is a line with a shaded box as wide as the frame, so it looks like a selection with a start and an end.
  The user reports that "Set start" selects the next frame instead of the first one.
- **Cause:** `Draft.marked` is a range of frames that includes both ends. "Set end" therefore puts its line at the end of the current frame,
  which is where the next frame starts (`TimelineView.drawTimeline`), while "Set start" puts it at the start of the current frame. So the
  two buttons mark different places at the same position. In the code, "Set start" takes the current frame, not the next one.
  Likely why the user saw the next one: "Set start" at a place after the end marker swaps the two, so the new marker is the end marker
  and its line stands behind the current frame. The user does not remember where the end marker was. Not tried on the phone yet.
- **Conflict:** The Phase 1 brief wants the end frame included (`git show a4c646d:BUILD_PROMPT.md`, "Frame-exact trim"), and Avidemux leaves it
  out. If the markers become points in time, there must still be a way to select the last frame, and these change with them: "Set
  end", "Go to…", the "Marked" line, cut, copy, delete, "Keep only the marked part", exports of the marked part, and saved projects.
- **Test:** None yet. `DraftTest.markersMove` and `markersSetInTheWrongOrderSwap` check today's rule and change with it. Add one that sets both
  markers at the same place, and one in `EditingTest` that zooms in, taps on a frame and sets the start there.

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
