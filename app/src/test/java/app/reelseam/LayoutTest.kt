// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import app.reelseam.engine.Container
import app.reelseam.engine.Edit
import app.reelseam.engine.ExportMode
import app.reelseam.engine.Level
import app.reelseam.engine.changed
import java.util.concurrent.CountDownLatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Rows, the "Go to…" panel, messages, and the name of the exported file. */
class LayoutTest : ScreenTest() {
    private fun exists(name: String) = screen.onAllNodes(hasText(name) or hasContentDescription(name)).fetchSemanticsNodes().isNotEmpty()

    private fun export(container: Container = Container.Mp4) =
        model.export(Edit(state.main!!.source, draft.exportSegments, ExportMode.Copy, tracks = draft.sound), container)

    private fun saved(): ExportState.Saved {
        waitFor("exported") { model.exportState.value is ExportState.Saved }
        return model.exportState.value as ExportState.Saved
    }

    /** What the screen of version 0.3.0 offered while editing. */
    private fun everythingCanBeReached() {
        open("h264_bf.mp4", "insert.mp4")
        for (name in listOf(
            "About and licenses", "Save project", "Open", "Position", "Previous keyframe", "Previous frame", "Play", "Next frame", "Next keyframe",
            "Set start", "Set end", "Go to…", "Undo", "Redo", "Cut marked part", "Copy marked part", "Paste before this frame", "Delete this segment",
            "More", "Split", "Layers", "Effects: none", "Audio: 1 track", "Add video", "Save frame", "Export…",
        )) assertTrue(name, exists(name))
        goTo("Last frame")
        for (name in listOf(-60, -4, -2, -1).map { "Back ${-it} s" } + listOf(1, 2, 4, 60).map { "Forward $it s" } + listOf(
            "Time…", "First frame", "Last frame", "Start marker", "End marker", "Previous cut", "Next cut", "Previous black frame", "Next black frame",
        )) assertTrue(name, exists(name))
        assertFalse("covered controls are not read out", exists("Undo"))
        press("Close")
        press("More")
        for (name in listOf(
            "Keep only the marked part", "Mark everything", "Paste at the end", "Move this segment earlier", "Move this segment later",
            "Reset to source", "Zoom in on the timeline", "Zoom out",
        )) assertTrue(name, exists(name))
        screen.onNodeWithText("Show all controls").performScrollTo().performClick()
        screen.waitForIdle()
        for (name in listOf("Zoom in", "Zoom out", "Back 60 s", "Forward 4 s", "Audio: 1 track")) assertTrue(name, exists(name))
        picture("all_controls_${screen.activity.resources.configuration.orientation}")
        press("Forward 60 s")
        screen.onNodeWithText("Audio: 1 track").performScrollTo().assertIsDisplayed()
        assertTrue("kept when the app starts again", SettingsStore(screen.activity).settings.value.showAll)
    }

    @Test
    fun everythingCanBeReachedInPortrait() = everythingCanBeReached()

    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun everythingCanBeReachedInLandscape() = everythingCanBeReached()

    /** A message, the panel and an export change neither the size nor the place of the picture, and lie beside it. */
    private fun nothingMovesThePicture() {
        open("h264_bf.mp4")
        waitFor("picture") { state.picture != null }
        closePlayProblem()
        screen.waitForIdle()
        fun shown() = screen.onNodeWithContentDescription("Current frame").getUnclippedBoundsInRoot()
        val before = shown()
        fun check(what: String, text: String) {
            screen.waitForIdle()
            picture("over_${what}_${screen.activity.resources.configuration.orientation}")
            assertEquals(what, before, shown())
            val message = screen.onNode(hasText(text, substring = true)).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("$what $message over $before", message.top >= before.bottom || message.left >= before.right)
        }
        press("Delete marked part")
        check("message", "at least one frame has to stay")
        model.dismissMessage()
        goTo("Last frame")
        check("panel", "Previous black frame")
        host.media.gate = CountDownLatch(1)
        export()
        check("export", "Exporting h264_bf.mp4")
        press("Close")
        for (end in listOf("Undo", "Add video", "Set start")) {
            screen.onNode(hasText(end) or hasContentDescription(end)).performScrollTo()
            check("export_at_$end", "Exporting h264_bf.mp4")
            screen.onNodeWithText("Cancel").assertIsDisplayed()
        }
        host.media.gate.countDown()
        saved()
        check("saved", "Saved to Movies/ReelSeam/h264_bf.mp4")
    }

    @Test
    fun nothingMovesThePictureInPortrait() = nothingMovesThePicture()

    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun nothingMovesThePictureInLandscape() = nothingMovesThePicture()

    @Test
    fun oneTapSplits() {
        open("h264_bf.mp4")
        screen.onNodeWithText("Split").performScrollTo().assertIsNotEnabled()
        model.goTo(12)
        screen.waitForIdle()
        screen.onNodeWithText("Split").performScrollTo().performClick()
        screen.waitForIdle()
        assertEquals(12, draft.timeline.segments[1].frames.first)
        picture("split")
        press("Undo")
        assertEquals(1, draft.timeline.segments.size)
    }

    @Test
    fun aTapChoosesTheSegmentToDelete() {
        for ((place, left) in listOf(0.2f to 50..149, 0.8f to 0..49)) {
            open("h264_bf.mp4")
            model.goTo(50)
            model.setEnd()
            screen.waitForIdle()
            screen.onNodeWithText("Split").performScrollTo().performClick()
            screen.onNodeWithContentDescription("Position").performScrollTo().performTouchInput { click(Offset(width * place, height / 2f)) }
            screen.waitForIdle()
            picture("chosen_$place")
            press("Delete this segment")
            assertEquals(listOf(left), draft.timeline.segments.map { it.frames })
            model.reset()
        }
    }

    @Test
    fun panelsSwitchWithoutClosing() {
        open("h264_bf.mp4")
        goTo("Last frame")
        press("Effects: none")
        screen.onNodeWithContentDescription("Brightness").performScrollTo().assertIsDisplayed()
        press("Close")
        assertTrue(exists("Undo"))
    }

    @Test
    fun savedGoesAwayByItselfButStaysReachable() {
        open("h264_bf.mp4")
        press("More")
        screen.onNodeWithText("Open the last saved file").assertIsNotEnabled()
        choose("Mark everything".also { model.setStart(); model.goTo(5); model.setStart(); screen.waitForIdle() })
        export()
        val saved = saved()
        screen.waitForIdle()
        screen.mainClock.advanceTimeBy(SHORT_MESSAGE_MS - 500)
        assertTrue(exists("Saved to ${saved.place}"))
        screen.mainClock.advanceTimeBy(1_000)
        assertEquals(ExportState.Idle, model.exportState.value)
        assertFalse(exists("Saved to ${saved.place}"))
        press("More")
        choose("Open the last saved file")
        val view = shadowOf(screen.activity).nextStartedActivity
        assertEquals(listOf(Intent.ACTION_VIEW, saved.uri, "video/mp4"), listOf(view.action, view.data, view.type))
    }

    @Test
    fun whatTheUserHasToKnowStays() {
        open("sounds/loud.mp4")
        model.changeSound { all -> all.changed(0) { it.copy(level = Level.Gain(12.0)) } }
        export()
        assertTrue(saved().note!!.contains("clipping"))
        screen.waitForIdle()
        screen.mainClock.advanceTimeBy(10 * SHORT_MESSAGE_MS)
        assertTrue(model.exportState.value is ExportState.Saved)
        choose("OK")
        assertEquals(ExportState.Idle, model.exportState.value)

        model.saveProject(Uri.parse("content://documents/none/x.reelseam"))
        waitFor("refused") { state.message != null }
        screen.mainClock.advanceTimeBy(10 * SHORT_MESSAGE_MS)
        assertTrue(state.message!!.startsWith("The project could not be saved there."))
        model.saveProject(host.document("x.reelseam"))
        waitFor("saved") { state.done == "Saved as x.reelseam." }
        screen.mainClock.advanceTimeBy(SHORT_MESSAGE_MS + 500)
        assertEquals(null, state.done)
    }

    @Test
    fun theUserChoosesTheName() {
        open("h264_bf.mp4")
        choose("Export…")
        screen.onNode(hasSetTextAction() and hasText("h264_bf")).performScrollTo().performTextReplacement("a/b: \"c\"?")
        screen.waitForIdle()
        picture("name")
        assertTrue("replaced where the user sees it", exists("a_b_ _c__"))
        screen.onNodeWithText("Export without re-encoding").performScrollTo().performClick()
        assertEquals("Movies/ReelSeam/a_b_ _c__.mp4", saved().place)
        assertEquals("the same edit keeps the name", "a_b_ _c__", state.exportName)
        model.choose(state.export.copy(name = "  "))
        assertEquals("h264_bf", state.exportName)
        model.saveCurrentFrame(PictureFormat.Png)
        waitFor("picture") { (model.exportState.value as? ExportState.Saved)?.mimeType == "image/png" }
        assertEquals("Pictures/ReelSeam/h264_bf_frame000000.png", saved().place)
    }

    @Test
    fun namesThatAndroidTakes() {
        assertEquals("Ünï 🎬.v2", fileName("Ünï 🎬.v2"))
        assertEquals("_hidden", fileName(".hidden"))
        assertEquals("a_________b_", fileName("a\"*/:<>?\\|b\n"))
        assertEquals("cut between two characters", "🎬".repeat(50), fileName("🎬".repeat(5000)))
    }

    @Test
    fun aboutNamesAvidemux() {
        screen.onNodeWithContentDescription("About and licenses").performClick()
        screen.waitForIdle()
        picture("about")
        screen.onNode(hasText("Inspired by Avidemux", substring = true)).assertIsDisplayed()
        assertTrue(exists("Inspired by Avidemux, the video editor for computers. This app is a separate project and contains none of its code. https://avidemux.org"))
    }

    /** Another app can hand over a video while this page is open. */
    @Test
    fun theInformationGivesWayToWhatOpens() {
        open("h264_bf.mp4")
        screen.onNodeWithContentDescription("About and licenses").performClick()
        assertTrue(exists("Show diagnostic log"))
        open("insert.mp4")
        assertFalse("the video is hidden", exists("Show diagnostic log"))

        mark(0..20)
        model.deleteMarked()
        screen.onNodeWithContentDescription("About and licenses").performClick()
        model.open(listOf(host.clip("h264_bf.mp4")))
        assertEquals(1, state.received.size)
        waitFor("the question") { exists("Replace") }
    }
}
