// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.geometry.Offset
import app.avidmuxport.engine.Container
import app.avidmuxport.engine.Look
import app.avidmuxport.engine.VideoEncoder
import app.avidmuxport.engine.VideoSettings
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.util.ReflectionHelpers

/** An export beside its original. */
class CompareTest : ScreenTest() {
    private fun export(container: Container = Container.Mp4, look: Look = Look(), side: Int = 0, button: String = "Re-encode and export") {
        model.choose(state.export.copy(container = container, look = look, video = VideoSettings(VideoEncoder.X264, side = side)))
        choose("Export…")
        waitFor("ready") { screen.onAllNodesWithText(button).fetchSemanticsNodes().isNotEmpty() }
        waitFor("enabled") { runCatching { screen.onNodeWithText(button).assertIsEnabled() }.isSuccess }
        screen.onNodeWithText(button).performScrollTo().performClick()
        waitFor("saved") { model.exportState.value.let { it !is ExportState.Running && it != ExportState.Idle } }
        assertTrue("${model.exportState.value}", model.exportState.value is ExportState.Saved)
    }

    private fun compare(): Comparison {
        screen.onNodeWithText("Compare").performClick()
        waitFor("comparison") { state.comparison != null && state.opening == null }
        return state.comparison!!
    }

    private fun compared(comparison: Comparison, frame: Int) = runBlocking { model.compared(comparison, frame, false) }

    /** How far the new picture is from the original at its place, 0 to 255 on average. */
    private fun ComparedFrame.difference(): Double {
        val expected = Bitmap.createBitmap(new.width, new.height, Bitmap.Config.ARGB_8888)
        Canvas(expected).run {
            drawColor(Color.BLACK)
            val w = new.width * this@difference.width
            val h = new.height * this@difference.height
            drawBitmap(original, null, RectF((new.width - w) / 2, (new.height - h) / 2, (new.width + w) / 2, (new.height + h) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        var sum = 0L
        var count = 0
        for (y in 2..<new.height step 5) for (x in 2..<new.width step 5) {
            sum += abs(Color.green(expected.getPixel(x, y)) - Color.green(new.getPixel(x, y)))
            count++
        }
        return sum.toDouble() / count
    }

    /** Frames of both videos, wherever the file is turned and shaped, or the picture itself where the file cannot say it. */
    @Test
    fun bothShowTheSameFrameAtTheSamePlace() {
        for ((container, look, side) in listOf(
            Triple(Container.Mp4, Look(), 240), Triple(Container.Mkv, Look(90), 0), Triple(Container.Mov, Look(270, 4, 3), 0), Triple(Container.Ts, Look(), 0),
        )) {
            open("rot90.mp4", "insert.mp4")
            mark(120..169)
            model.keepMarked()
            export(container, look, side)
            val comparison = compare()
            assertEquals(50, comparison.original.frameCount)
            for (n in listOf(0, 29, 30, 49)) {
                val off = compared(comparison, n).difference()
                assertTrue("$container $look, frame $n: $off", off < 5)
            }
            val wrong = compared(comparison, 10).run { ComparedFrame(0, original, width, height, compared(comparison, 40).new) }
            assertTrue("other frames differ", wrong.difference() > 20)
            model.endComparison()
            // Without an edit, the next videos open without a question.
            model.undo()
        }
    }

    @Test
    fun theScreen() {
        open("h264_bf.mp4")
        mark(20..119)
        export(side = 240)
        picture("saved_with_compare")
        compare()
        val line = screen.onNodeWithContentDescription("Line between the original and the new file")
        waitFor("pictures") { screen.onAllNodesWithText("New file").fetchSemanticsNodes().isNotEmpty() }
        picture("compare")
        screen.onNodeWithText("Frame 0").assertExists()
        screen.onNodeWithContentDescription("Previous frame").assertIsNotEnabled()
        screen.onNodeWithContentDescription("Next frame").performClick()
        screen.onNodeWithText("Frame 1").assertExists()
        fun at() = line.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        assertEquals(0.5f, at())
        line.performTouchInput { swipeRight(centerX, centerX + 200f) }
        assertTrue("${at()}", at() > 0.6f)
        line.performSemanticsAction(SemanticsActions.SetProgress) { it(0.25f) }
        assertEquals(0.25f, at())
        screen.onNodeWithContentDescription("Frame").performSemanticsAction(SemanticsActions.SetProgress) { it(99f) }
        screen.onNodeWithText("Frame 99").assertExists()
        screen.onNodeWithContentDescription("Next frame").assertIsNotEnabled()
        screen.onNodeWithContentDescription("The new file").performTouchInput {
            pinch(center + Offset(60f, 0f), center + Offset(160f, 0f), center - Offset(60f, 0f), center - Offset(160f, 0f))
        }
        screen.onNodeWithContentDescription("Show the whole picture").assertExists()
        picture("compare_zoomed")
        turn("w800dp-h360dp-land-xhdpi")
        screen.onNodeWithText("Frame 99").assertExists()
        picture("compare_landscape")
        screen.onNodeWithContentDescription("Close the comparison").performClick()
        waitFor("closed") { state.comparison == null }
        // It can be opened again later.
        press("More")
        screen.onNodeWithText("Compare it with the original").performScrollTo().performClick()
        waitFor("comparison") { state.comparison != null && state.opening == null }
    }

    /** Each one that is open can keep up to 160 MB of pictures. */
    @Test
    fun noDecoderStaysOpen() {
        open("h264_bf.mp4")
        export(side = 240)
        val comparison = compare()
        compared(comparison, 10)
        val stills = ReflectionHelpers.getField<Any>(ReflectionHelpers.getField<Any>(model, "comparedStills"), "stills")
        val decoders = ReflectionHelpers.getField<Map<*, *>>(stills, "decoders")
        assertEquals("the original and the new file", 2, decoders.size)
        model.endComparison()
        waitFor("closed") { decoders.isEmpty() }
    }

    @Test
    fun onlyWhatCanBeCompared() {
        open("h264_bf.mp4")
        press("More")
        screen.onNodeWithText("Compare it with the original").performScrollTo().assertIsNotEnabled()
        androidx.test.espresso.Espresso.pressBack()
        export(button = "Export without re-encoding")
        screen.onAllNodesWithText("Compare").assertCountEquals(0)
        model.dismissExport()
        export()
        compare()
        // Opening something else closes the originals.
        open("insert.mp4")
        assertNull(state.comparison)
        press("More")
        screen.onNodeWithText("Compare it with the original").performScrollTo().assertIsNotEnabled()
    }
}
