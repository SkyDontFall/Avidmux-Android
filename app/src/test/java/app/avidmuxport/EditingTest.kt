// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.inspector.WindowInspector
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.IdlingPolicies
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [HostParcelFileDescriptor::class])
class EditingTest {
    @get:Rule(order = 0) val host = HostEngine()
    @get:Rule(order = 1) val screen = createAndroidComposeRule<MainActivity>()

    @Before
    fun failSoon() = IdlingPolicies.setMasterPolicyTimeout(10, TimeUnit.SECONDS)

    private val model get() = ViewModelProvider(screen.activity)[EditorViewModel::class.java]
    private val state get() = model.state.value
    private val draft get() = state.draft!!

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 8_000
        while (!condition()) {
            assertTrue("Timed out: $what, ${state.message}", System.currentTimeMillis() < end)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        screen.waitForIdle()
    }

    private fun picture(name: String) {
        val folder = System.getenv("SCREENSHOTS") ?: return
        screen.waitForIdle()
        val main = screen.activity.window.decorView
        val bitmap = Bitmap.createBitmap(main.width, main.height, Bitmap.Config.ARGB_8888)
        // Menus and sheets are windows of their own.
        for (view in WindowInspector.getGlobalWindowViews()) Canvas(bitmap).run {
            val at = IntArray(2).also(view::getLocationOnScreen)
            translate(at[0].toFloat(), at[1].toFloat())
            view.draw(this)
        }
        File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun open(vararg names: String) {
        model.open(names.map(host::clip))
        waitFor("opened") { state.opening == null && state.draft != null }
    }

    private fun press(label: String) {
        screen.onNodeWithContentDescription(label).performScrollTo().performClick()
        screen.waitForIdle()
    }

    private fun choose(text: String) {
        screen.onNodeWithText(text).performClick()
        screen.waitForIdle()
    }

    /** The source frames of the edit, as file name and range. */
    private fun parts() = draft.timeline.segments.map { "${state.videos.getValue(it.source).name.substringBefore('.')} ${it.frames}" }

    private fun mark(range: IntRange) {
        model.goTo(range.first); model.setStart(); model.goTo(range.last); model.setEnd()
        screen.waitForIdle()
    }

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
        screen.onNodeWithText("Open the new video?").assertIsDisplayed()
        choose("Cancel")
        assertEquals(10..20, draft.marked)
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
        repeat(4) { press("Zoom in") }
        picture("zoomed")
        // Every frame is now wide enough for a finger: neighbors differ by exactly one.
        val hit = mutableListOf<Int>()
        for (dp in listOf(-60, -20, 20, 60)) {
            timeline.performTouchInput { down(center + Offset(dp.dp.toPx(), 0f)); up() }
            hit += draft.frame
        }
        assertEquals(listOf(1, 1, 1), hit.zipWithNext { a, b -> b - a })
    }

    @Test
    fun exportSheet() {
        open("h264_bf.mp4", "insert.mp4")
        mark(100..180)
        screen.onNodeWithText("Export…").performScrollTo().performClick()
        screen.waitForIdle()
        picture("export")
        screen.onNodeWithText("The marked part, frames 100–180", substring = true).assertExists()
    }

    private fun goTo(item: String) {
        screen.onNodeWithText("Go to…").performScrollTo().performClick()
        choose(item)
    }

    @Test
    fun movingAround() {
        open("h264_bf.mp4")
        press("Forward 2 s")
        assertEquals(50, draft.frame)
        press("Forward 60 s")
        assertEquals(149, draft.frame)
        press("Back 1 s")
        assertEquals(124, draft.frame)
        press("Back 4 s")
        assertEquals(24, draft.frame)
        mark(30..59)
        press("Delete marked part")
        mark(10..99)
        goTo("First frame")
        assertEquals(0, draft.frame)
        goTo("Next cut")
        assertEquals(30, draft.frame)
        goTo("End marker")
        assertEquals(99, draft.frame)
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
}
