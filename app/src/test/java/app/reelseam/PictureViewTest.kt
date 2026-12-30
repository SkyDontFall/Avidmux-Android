// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.content.pm.ActivityInfo
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** Zooming into the picture, the handle that resizes it, and full screen. */
class PictureViewTest : ScreenTest() {
    private fun exists(label: String) = screen.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty()
    private val picture get() = screen.onNodeWithContentDescription("Current frame")

    /** Where the picture is, with what lies outside of the view. The usual functions leave out that it is enlarged. */
    private fun bounds(): DpRect {
        val place = picture.fetchSemanticsNode().layoutInfo.coordinates
        val from = place.localToRoot(Offset.Zero)
        val to = place.localToRoot(Offset(place.size.width.toFloat(), place.size.height.toFloat()))
        return with(screen.density) { DpRect(from.x.toDp(), from.y.toDp(), to.x.toDp(), to.y.toDp()) }
    }

    private fun openAndLook(name: String = "h264_bf.mp4") {
        open(name)
        waitFor("picture") { state.picture != null }
        closePlayProblem()
        screen.waitForIdle()
    }

    private fun pinch(by: Float) {
        picture.performTouchInput {
            down(0, center - Offset(40f, 0f)); down(1, center + Offset(40f, 0f))
            repeat(10) { updatePointerBy(0, Offset(-by / 10, 0f)); updatePointerBy(1, Offset(by / 10, 0f)); move() }
            up(0); up(1)
        }
        screen.waitForIdle()
    }

    @Test
    fun whatIsUnderTheFingersStaysThere() {
        val view = Size(1000f, 1600f)
        val picture = PictureZoom.fit(16 / 9f, view)
        assertEquals(Size(1000f, 562.5f), picture)
        assertEquals(Size(900f, 1600f), PictureZoom.fit(9 / 16f, view))
        /** Which point of the picture, from its middle, is at this place of the view. */
        fun PictureZoom.under(at: Offset) = Offset((at.x - x * picture.width) / scale, (at.y - y * picture.height) / scale)
        val finger = Offset(200f, 50f)
        val near = PictureZoom().after(finger, Offset.Zero, 5f, picture, view)
        assertEquals(5f, near.scale)
        assertEquals(finger.x, near.under(finger).x, 0.01f)
        assertEquals(finger.y, near.under(finger).y, 0.01f)
        val moved = near.after(finger, Offset(-30f, 20f), 1.2f, picture, view)
        assertEquals("the point moves with the fingers", finger.x, moved.under(finger + Offset(-30f, 20f)).x, 0.01f)
        // Not beyond the edges, and not out of the middle while there is room around it.
        val edge = near.after(finger, Offset(99_999f, 99_999f), 1f, picture, view)
        assertEquals((5000f - 1000f) / 2, edge.x * picture.width, 0.01f)
        assertEquals((2812.5f - 1600f) / 2, edge.y * picture.height, 0.01f)
        assertEquals(0f, PictureZoom().after(finger, Offset(50f, 50f), 2f, picture, view).y)
        assertEquals("all of it again", PictureZoom(), near.after(finger, Offset(3f, 3f), 0.01f, picture, view))
        assertEquals(PictureZoom.MAX, near.after(finger, Offset.Zero, 1000f, picture, view).scale)
    }

    @Test
    fun pinchingEnlargesThePictureUntilItIsReset() {
        openAndLook()
        val before = bounds()
        pinch(80f)
        val large = bounds()
        assertTrue("$large", large.width > before.width * 2)
        picture("zoomed_picture")
        picture.performTouchInput { down(center); repeat(5) { moveBy(Offset(30f, 0f)) }; up() }
        screen.waitForIdle()
        assertTrue("one finger moves it", bounds().left > large.left)
        val moved = bounds()
        model.step(10)
        waitFor("next picture") { state.pictureFrame?.frame == 10 }
        assertEquals("it stays", moved, bounds())
        assertEquals("the edit knows nothing of it", false, state.hasUnsavedEdits)
        press2("Show the whole picture")
        assertEquals(before, bounds())
        picture.performTouchInput { doubleClick() }
        screen.waitForIdle()
        assertEquals(before.width.value * PictureZoom.TAPPED, bounds().width.value, 0.6f)
        picture.performTouchInput { doubleClick() }
        screen.waitForIdle()
        assertEquals(before, bounds())
        pinch(80f)
        open("noaudio.mp4")
        waitFor("other picture") { state.pictureFrame?.source == state.main!!.source }
        assertFalse("another video starts anew", exists("Show the whole picture"))
    }

    /** For what lies over the picture, where nothing scrolls. */
    private fun press2(label: String) {
        screen.onNodeWithContentDescription(label).performClick()
        screen.waitForIdle()
    }

    private fun drag(label: String, x: Int, y: Int) {
        screen.onNodeWithContentDescription(label).performTouchInput {
            down(center)
            repeat(20) { moveBy(Offset(x.dp.toPx() / 20, y.dp.toPx() / 20)) }
            up()
        }
        screen.waitForIdle()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi")
    fun theHandleResizesThePictureAndRemembersIt() {
        openAndLook("size_1080x1920.mp4")
        val own = bounds().height
        drag("Size of the picture", 0, 260)
        val large = bounds().height
        assertTrue("$own to $large", large > own + 100.dp)
        assertEquals("one of the sizes", 0.7f, SettingsStore(screen.activity).settings.value.pictureHeight)
        assertEquals(558f, large.value, 1f) // without the thin frame
        picture("large_picture")
        press("More") // the controls can still be scrolled to
        choose("Mark everything".also { screen.runOnUiThread { model.goTo(5); model.setStart() }; screen.waitForIdle() })
        turn("w800dp-h360dp-land-xhdpi")
        val wide = bounds()
        turn("w360dp-h800dp-port-xhdpi")
        assertEquals("each direction has its own size", large, bounds().height)
        assertTrue(wide.width > 100.dp)
        drag("Size of the picture", 0, -500)
        assertEquals(198f, bounds().height.value, 1f)
        screen.onNodeWithContentDescription("Size of the picture").performSemanticsAction(SemanticsActions.SetProgress) { it(0.45f) }
        screen.waitForIdle()
        assertEquals("back to its own size", own, bounds().height)
        assertEquals(0f, model.settings.value.pictureHeight)
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land-xhdpi")
    fun theHandleWorksOnAWideScreen() {
        openAndLook()
        val own = bounds().width
        drag("Size of the picture", -140, 0)
        assertEquals(318f, bounds().width.value, 1f) // without the thin frame
        drag("Size of the picture", 300, 0)
        assertEquals("the controls keep their room", own, bounds().width)
    }

    @Test
    fun fullScreen() {
        openAndLook()
        press2("Full screen")
        assertEquals("a wide video turns the screen", ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, screen.activity.requestedOrientation)
        turn("w800dp-h360dp-land-xhdpi")
        picture("full_screen")
        assertEquals(360f, bounds().height.value, 1f)
        assertFalse(exists("Undo"))
        press2("Next frame")
        assertEquals(1, draft.frame)
        press2("Set start")
        screen.onNodeWithContentDescription("Position").performTouchInput { down(center); up() }
        val middle = draft.frame
        assertTrue("$middle", middle in 70..80)
        press2("Set end")
        assertEquals(1..<middle, draft.markers.frames)
        val timeline = screen.onNodeWithContentDescription("Position")
        timeline.performTouchInput {
            down(0, center - Offset(100f, 0f)); down(1, center + Offset(100f, 0f))
            repeat(10) { updatePointerBy(0, Offset(-20f, 0f)); updatePointerBy(1, Offset(20f, 0f)); move() }
            up(0); up(1)
        }
        assertEquals("pinching the timeline does not move the position", middle, draft.frame)

        val bar = screen.onNodeWithContentDescription("Move these buttons")
        val before = bar.getUnclippedBoundsInRoot()
        drag("Move these buttons", -50, -120)
        val after = bar.getUnclippedBoundsInRoot()
        // A finger has to move a little before it counts as moving.
        assertEquals(before.left.value - 50, after.left.value, 20f)
        assertEquals(before.top.value - 120, after.top.value, 20f)
        picture("full_screen_moved")

        picture.performTouchInput { down(Offset(20f, 20f)); up() }
        screen.mainClock.advanceTimeBy(1_000)
        screen.waitForIdle()
        assertFalse("a tap hides the controls", exists("Next frame") || exists("Position"))
        pinch(80f)
        assertTrue(bounds().width > 1000.dp)
        picture("full_screen_zoomed")
        press2("Show the whole picture")
        picture.performTouchInput { down(Offset(20f, 20f)); up() }
        screen.mainClock.advanceTimeBy(1_000)
        screen.waitForIdle()
        assertEquals("the bar is where it was left", after, screen.onNodeWithContentDescription("Move these buttons").getUnclippedBoundsInRoot())
        screen.onNodeWithContentDescription("Next frame").assertIsDisplayed()

        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        screen.waitForIdle()
        assertTrue(exists("Undo"))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, screen.activity.requestedOrientation)
        press2("Full screen")
        assertEquals("the bar remembers its place", after, screen.onNodeWithContentDescription("Move these buttons").getUnclippedBoundsInRoot())
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land-xhdpi")
    fun anUprightVideoTurnsTheScreenUpright() {
        openAndLook("size_1080x1920.mp4")
        press2("Full screen")
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, screen.activity.requestedOrientation)
        turn("w360dp-h800dp-port-xhdpi")
        picture("full_screen_upright")
        for (label in listOf("Set start", "Previous frame", "Play", "Next frame", "Set end", "Leave full screen", "Move these buttons"))
            screen.onNodeWithContentDescription(label).assertIsDisplayed()
        press2("Leave full screen")
        assertTrue(exists("Undo"))
    }
}
