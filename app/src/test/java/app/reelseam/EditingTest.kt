// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.reelseam.engine.Area
import app.reelseam.engine.Timeline
import app.reelseam.engine.VideoSource
import app.reelseam.engine.findBlack
import app.reelseam.engine.follow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EditingTest : ScreenTest() {
    @Test
    fun openingShowsTheFirstFrame() {
        picture("welcome")
        open("h264_bf.mp4")
        assertEquals(listOf("h264_bf 0..149"), parts())
        waitFor("still") { state.pictureFrame?.frame == 0 }
        picture("opened")
        assertEquals("nothing to lose yet", false, state.hasUnsavedEdits)
    }

    @Test
    fun editingWithTheButtons() {
        open("h264_bf.mp4")
        mark(20..39)
        press("Copy marked part")
        press("Cut marked part")
        assertEquals(listOf("h264_bf 0..19", "h264_bf 40..149"), parts())
        assertEquals(20, draft.frame)
        press("Paste before this frame")
        assertEquals("pasted back in place there is no cut", listOf("h264_bf 0..149"), parts())
        press("Undo")
        press("Undo")
        assertEquals(listOf("h264_bf 0..149"), parts())
        press("Redo")
        assertEquals(2, parts().size)
        press("More")
        choose("Move this segment earlier")
        assertEquals(listOf("h264_bf 40..149", "h264_bf 0..19"), parts())
        mark(100..119)
        press("More")
        picture("more")
        choose("Keep only the marked part")
        assertEquals(listOf("h264_bf 140..149", "h264_bf 0..9"), parts())
        press("More")
        choose("Reset to source")
        assertEquals(listOf("h264_bf 0..149"), parts())
        press("Undo")
        assertEquals("reset can be undone", 2, parts().size)
    }

    @Test
    fun aDamagedFrameIsNamedAndNotReplacedByAnother() {
        val file = File(host.documents, "damaged.mov")
        val bytes = File(clips, "mjpeg.mov").readBytes()
        // Each frame of this clip is a JPEG picture, which starts with FF D8 FF.
        val starts = (0..bytes.size - 3).filter { bytes[it] == 0xFF.toByte() && bytes[it + 1] == 0xD8.toByte() && bytes[it + 2] == 0xFF.toByte() }
        assertEquals(150, starts.size)
        bytes.fill(0, starts[50], starts[51])
        file.writeBytes(bytes)
        model.open(listOf(host.document("damaged.mov")))
        waitFor("opened") { state.opening == null && state.draft != null }
        waitFor("still") { state.picture != null }
        model.goTo(50)
        waitFor("the problem") { state.pictureProblem != null }
        assertNull("no other frame is shown", state.picture)
        screen.onNodeWithText("Frame 50 could not be decoded.", substring = true).assertIsDisplayed()
        picture("damaged frame")
        model.goTo(51)
        waitFor("the next frame") { state.picture != null }
        assertEquals(51, state.pictureFrame?.frame)
        assertNull(state.pictureProblem)
        mark(50..50)
        press("Delete marked part")
        assertEquals("without it the video is whole again", listOf("damaged 0..49", "damaged 51..149"), parts())
    }

    @Test
    fun theWholeVideoCannotBeRemoved() {
        open("h264_bf.mp4")
        press("Delete marked part")
        assertEquals(listOf("h264_bf 0..149"), parts())
        screen.onNodeWithText("at least one frame has to stay", substring = true).assertIsDisplayed()
    }

    @Test
    fun severalFiles() {
        open("h264_bf.mp4", "size_1080x1920.mp4")
        val first = draft.timeline.segments[0].source.index.count
        val second = draft.timeline.segments[1].source.index.count
        assertEquals(listOf(first), draft.timeline.cuts)
        model.goTo(first + 5)
        waitFor("still of the second file") { state.pictureFrame?.let { it.source != state.main!!.source && it.frame == 5 } == true }
        picture("joined")
        model.insert(listOf(host.clip("rot90.mp4"), host.clip("h264_bf.mp4")))
        waitFor("inserted") { state.opening == null }
        assertEquals(
            listOf("h264_bf 0..${first - 1}", "size_1080x1920 0..4", "rot90 0..${count("rot90")}", "h264_bf 0..${first - 1}", "size_1080x1920 5..${second - 1}"),
            parts(),
        )
        assertEquals("a file that is open is not opened again", 3, state.videos.size)
        picture("inserted")
    }

    private fun count(name: String) = state.videos.values.first { it.name.startsWith(name) }.source.index.lastFrame

    @Test
    fun aFileThatCannotBeOpenedIsReportedAndTheOthersStay() {
        open("h264_bf.mp4")
        model.append(listOf(host.clip("missing.mp4"), host.clip("insert.mp4")))
        waitFor("appended") { state.opening == null }
        assertEquals(2, parts().size)
        assertTrue(state.message, state.message!!.startsWith("missing.mp4: "))
    }

    @Test
    fun unusedVideosAreClosedOnlyWhenNothingNeedsThem() {
        open("h264_bf.mp4")
        model.append(listOf(host.clip("insert.mp4")))
        waitFor("appended") { state.opening == null }
        press("Undo")
        assertEquals("redo still needs it", 2, state.videos.size)
        mark(0..9)
        press("Cut marked part")
        assertEquals(1, state.videos.size)
        press("Undo")
        assertEquals(listOf("h264_bf 0..149"), parts())
    }

    @Test
    fun anotherVideoAsksBeforeReplacingAnEdit() {
        open("h264_bf.mp4")
        mark(10..20)
        model.open(listOf(host.clip("insert.mp4")))
        screen.waitForIdle()
        screen.onNodeWithText("Open the new file?").assertIsDisplayed()
        choose("Cancel")
        assertEquals(10..20, draft.markers.frames)
        model.open(listOf(host.clip("insert.mp4")))
        choose("Add to the end")
        waitFor("appended") { state.opening == null }
        assertEquals(2, parts().size)
        model.open(listOf(host.clip("insert.mp4")))
        choose("Replace")
        waitFor("replaced") { state.opening == null && parts().size == 1 }
        assertEquals("insert.mp4", state.main!!.name)
        assertEquals(1, state.videos.size)
    }

    @Test
    fun touchingTheTimeline() {
        open("h264_bf.mp4")
        val timeline = screen.onNodeWithContentDescription("Position")
        timeline.performTouchInput { down(center); up() }
        assertTrue("${draft.frame}", draft.frame in 72..78)
        val before = draft.frame
        timeline.performTouchInput {
            down(0, center - Offset(100f, 0f)); down(1, center + Offset(100f, 0f))
            repeat(10) { updatePointerBy(0, Offset(-20f, 0f)); updatePointerBy(1, Offset(20f, 0f)); move() }
            up(0); up(1)
        }
        assertEquals("zooming does not move the current frame", before, draft.frame)
        press("More")
        repeat(4) { choose("Zoom in on the timeline") }
        choose("Mark everything")
        picture("zoomed")
        // Every frame is now wide enough for a finger: neighbors differ by exactly one.
        val hit = mutableListOf<Int>()
        for (dp in listOf(-60, -20, 20, 60)) {
            timeline.performTouchInput { down(center + Offset(dp.dp.toPx(), 0f)); up() }
            hit += draft.frame
        }
        assertEquals(listOf(1, 1, 1), hit.zipWithNext { a, b -> b - a })
    }

    /** Opening another video closes this one, even while a search still reads it. */
    @Test
    fun aSearchOutlivesItsVideo() {
        val fd = screen.activity.contentResolver.openFileDescriptor(host.clip("h264_bf.mp4"), "r")!!
        val source = fd.use { VideoSource.open(it) }
        val found = Timeline.of(source).findBlack(0, backward = false) { source.close(); true }
        assertNull(found)
    }

    @Test
    fun followingAnAreaOutlivesItsVideo() {
        val fd = screen.activity.contentResolver.openFileDescriptor(host.clip("h264_bf.mp4"), "r")!!
        val source = fd.use { VideoSource.open(it) }
        val found = source.follow(0..source.index.count - 1, Area(0.4, 0.4, 0.2, 0.2)) { source.close(); true }
        assertTrue(found.path.isNotEmpty())
    }

    @Test
    fun anotherVideoDuringASearch() {
        open("size_3840x2160.mp4")
        repeat(5) { round ->
            model.goTo(draft.timeline.lastFrame)
            model.findBlack(backward = true)
            waitFor("searching") { state.searching != null }
            val next = if (round % 2 == 0) "insert.mp4" else "size_3840x2160.mp4"
            model.open(listOf(host.clip(next)))
            waitFor("opened") { state.opening == null && state.main?.name == next && state.searching == null }
        }
        assertEquals(1, state.videos.size)
    }

    @Test
    fun jpegOfDeepVideoSaysWhatIsLost() {
        open("hdr10.mp4")
        choose("Save frame")
        choose("JPEG, smaller file")
        screen.onNodeWithText("JPEG cannot hold this HDR video's 10-bit brightness range", substring = true).assertIsDisplayed()
        assertEquals("nothing is saved before the answer", ExportState.Idle, model.exportState.value)
        choose("Save JPEG")
        waitFor("saved") { model.exportState.value is ExportState.Saved }
        assertEquals("image/jpeg", (model.exportState.value as ExportState.Saved).mimeType)
    }

    @Test
    fun movingAround() {
        open("h264_bf.mp4")
        choose("Go to…")
        press("Forward 2 s")
        assertEquals(50, draft.frame)
        press("Forward 60 s")
        assertEquals(149, draft.frame)
        press("Back 1 s")
        assertEquals(124, draft.frame)
        press("Back 4 s")
        assertEquals(24, draft.frame)
        press("Close")
        mark(30..59)
        press("Delete marked part")
        mark(10..99)
        goTo("First frame")
        assertEquals(0, draft.frame)
        goTo("Next cut")
        assertEquals(30, draft.frame)
        goTo("End marker")
        assertEquals("the first frame after the marked part", 100, draft.frame)
        goTo("Previous cut")
        assertEquals(30, draft.frame)
        goTo("Start marker")
        assertEquals(10, draft.frame)
        goTo("Last frame")
        assertEquals(119, draft.frame)
        // A text field in a dialog never becomes idle in Robolectric, so this leaves out the dialog.
        model.goToTime(parseTime("0:02.4")!!)
        assertEquals(60, draft.frame)
    }

    @Test
    fun sceneChanges() {
        open("h264_bf.mp4")
        findScenes()
        screen.onNodeWithText("No scene changes").assertIsDisplayed()
        screen.onNodeWithText("Set markers").assertIsNotEnabled()
        screen.onNodeWithText("Cancel").performClick()
        screen.waitForIdle()
        assertEquals(null, state.scenes)
        assertEquals("nothing changed", false, state.hasUnsavedEdits)
        // Frames 40 to 49 and 100 are black.
        open("black/h264.mp4")
        findScenes()
        screen.onNodeWithText("3 scene changes").assertIsDisplayed()
        screen.onNodeWithText("Set markers").performClick()
        screen.waitForIdle()
        assertEquals(listOf(40 to "Scene 1", 50 to "Scene 2", 100 to "Scene 3"), draft.named.map { it.frame to it.name })
        assertEquals("nothing is cut", 1, draft.timeline.segments.size)
        press("Close")
        press("Undo")
        assertEquals(0, draft.named.size)
    }

    /** Another app can send a video while the dialog is open. */
    @Test
    fun whatWasFoundBelongsToItsVideo() {
        open("black/h264.mp4")
        findScenes()
        open("insert.mp4")
        assertEquals(null, state.scenes)
    }

    /** The crop counts after straightening, where black borders lean. */
    @Test
    fun bordersOfAStraightenedPartAreLeft() {
        open("h264_bf.mp4")
        model.changeEffects(draft.timeline.all, null) { it.effects.straightened(20, it.source.info) }
        val before = draft
        model.removeBorders(draft.timeline.all, null)
        waitFor("answer") { state.message != null }
        assertTrue(state.message!!, state.message!!.startsWith("This part is left as it is"))
        assertEquals(before, draft)
    }

    /** As the video stream of a file that was cut out somewhere. */
    @Test
    fun aVideoWithoutKeyframesHasDetails() {
        open("damaged/no_keyframe.mkv")
        val source = state.main!!.source
        assertEquals(0, source.index.keyframeCount)
        assertEquals("none", infoParts(source.info, source.index, null, emptyList()).flatMap { it.lines }.single { it.first == "Keyframes" }.second)
    }

    private fun findScenes() {
        closePlayProblem()
        // The panel stays open for the next video.
        if (screen.onAllNodesWithText("Find scene changes…").fetchSemanticsNodes().isEmpty()) choose("Go to…")
        screen.onNodeWithText("Find scene changes…").performScrollTo().performClick()
        waitFor("searched") { state.scenes != null }
    }

    @Test
    fun blackFrames() {
        open("black/h264.mp4", "h264_bf.mp4", "black/hevc10.mkv")
        goTo("Next black frame")
        waitFor("first") { draft.frame == 40 }
        model.goTo(101)
        goTo("Next black frame")
        waitFor("in the third file") { draft.frame == 340 }
        goTo("Previous black frame")
        waitFor("back in the first file") { draft.frame == 100 && state.searching == null }
        model.goTo(41)
        goTo("Previous black frame")
        waitFor("the one before") { draft.frame == 40 && state.searching == null }
        goTo("Previous black frame")
        waitFor("none") { state.message == "There is no black frame before this one." }
        model.goTo(101)
        model.findBlack(backward = false)
        waitFor("searching") { state.searching != null }
        choose("Cancel")
        waitFor("stopped") { state.searching == null }
        assertEquals(101, draft.frame)
    }

    /** In a part that runs backwards, the black frames lie the other way round, and the search meets them in the order of the edit. */
    @Test
    fun blackFramesInAReversedPart() {
        open("black/h264.mp4")
        val last = draft.timeline.lastFrame
        model.changeMotion(draft.timeline.all, null) { it.copy(reversed = true) }
        // The source is black in frame 100 and in frames 40 to 49.
        for (frame in listOf(last - 100, last - 49, last - 48)) {
            goTo("Next black frame")
            waitFor("black $frame") { draft.frame == frame && state.searching == null }
        }
        model.goTo(last)
        for (frame in listOf(last - 40, last - 41)) {
            goTo("Previous black frame")
            waitFor("black $frame before") { draft.frame == frame && state.searching == null }
        }
    }

    /** ExoPlayer does not even list a picture in one of these formats, and would play the sound alone. */
    @Test
    fun aPictureThatThePlayerDoesNotKnowIsSaid() {
        for (name in listOf("prores.mov", "mpeg2.mov", "dnxhr.mkv", "mpeg1.mpg")) {
            open(name)
            screen.onNodeWithText("This phone cannot play $name", substring = true).assertExists()
        }
    }
}
