// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.avidmuxport.engine.Container
import app.avidmuxport.engine.Crop
import app.avidmuxport.engine.Effects
import app.avidmuxport.engine.Fade
import app.avidmuxport.engine.Fill
import app.avidmuxport.engine.PictureSize
import app.avidmuxport.engine.StillDecoder
import app.avidmuxport.engine.VideoEncoder
import app.avidmuxport.engine.VideoSettings
import app.avidmuxport.engine.VideoSource
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What effects do to the still picture and to everything that is saved, with the real engine. */
class EffectsTest : ScreenTest() {
    private fun still(): Bitmap {
        val wanted = state.currentFrame
        waitFor("picture") { state.pictureFrame == wanted }
        return state.picture!!
    }

    /** How different two pictures of the same size are, 0 to 255 on average. */
    private fun difference(a: Bitmap, b: Bitmap): Double {
        assertEquals("size", a.width to a.height, b.width to b.height)
        var sum = 0L
        var count = 0
        for (y in 1..<a.height step 3) for (x in 1..<a.width step 3) {
            val (one, two) = a.getPixel(x, y) to b.getPixel(x, y)
            sum += abs(Color.red(one) - Color.red(two)) + abs(Color.green(one) - Color.green(two)) + abs(Color.blue(one) - Color.blue(two))
            count += 3
        }
        return sum.toDouble() / count
    }

    @Test
    fun theStillPictureIsTurnedAndCropped() {
        open("h264_bf.mp4")
        model.goTo(40)
        val before = still()
        model.changeEffects(draft.timeline.all) { Effects(turn = 90, crop = Crop(20, 40, 200, 300)) }
        val after = still()
        assertEquals(200 to 300, after.width to after.height)
        // The pixel x, y came from left, bottom - ....
        for ((x, y) in listOf(0 to 0, 150 to 20, 199 to 299, 64 to 200)) {
            val (one, two) = after.getPixel(x, y) to before.getPixel(y + 40, 359 - (x + 20))
            assertTrue("$x, $y: ${Integer.toHexString(one)} ${Integer.toHexString(two)}", listOf(one, two).map(Color::green).let { (g, h) -> abs(g - h) } <= 6)
        }
        model.undo()
        assertEquals("undone", 0.0, difference(before, still()), 0.0)
        model.redo()
        assertEquals(0.0, difference(after, still()), 0.0)
        // A fade goes from black to the picture as it is.
        model.undo()
        model.goTo(60)
        val end = still()
        model.changeEffects(draft.timeline.all) { Effects(fadeIn = Fade(draft.timeline.startUs(40), draft.timeline.startUs(60))) }
        assertEquals("where the fade ends", 0.0, difference(end, still()), 0.0)
        val black = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        val half = model.goTo(50).run { difference(black, still()) }
        assertTrue("$half in the middle", half > 0.3 * difference(black, before) && half < 0.7 * difference(black, before))
        model.goTo(40)
        assertEquals("where the fade begins", 0.0, difference(black, still()), 0.0)
    }

    /** Fast and slow parts: the right frames at their times, and as long as the timeline says. Without a chosen rate, the fast part gives some up. */
    @Test
    fun anExportHasTheSpeed() {
        open("h264_bf.mp4")
        model.changeSpeed(0..49, null, 200); model.changeSpeed(100..149, null, 50)
        assertEquals(1_000_000L + 2_000_000 + 4_000_000, draft.timeline.durationUs)
        assertTheExportFollowsTheTimeline("speed", listOf(3, 20, 40, 60, 74, 76, 120, 174))
    }

    /** From slow to fast, backwards, and frames that stay. */
    @Test
    fun anExportGoesBackwardsAndStops() {
        open("h264_bf.mp4")
        model.changeSpeed(0..49, null, 50, 200)
        model.changeMotion(50..99, null) { it.copy(reversed = true, silent = true) }
        model.goTo(140); model.freeze(300_000, soundGoesOn = true)
        model.goTo(120); model.freeze(1_000_000, soundGoesOn = false)
        assertEquals(1_600_000L + 4_000_000 + 1_000_000, draft.timeline.durationUs)
        assertTheExportFollowsTheTimeline("speed, backwards, no sound, frozen picture", listOf(3, 20, 38, 42, 60, 88, 100, 112, 124, 140, 150, 157, 164))
    }

    private fun assertTheExportFollowsTheTimeline(uses: String, frames: List<Int>) {
        val length = draft.timeline.durationUs
        model.choose(state.export.copy(container = Container.Mp4, video = VideoSettings(VideoEncoder.X264, kbps = 20_000)))
        choose("Export…")
        val button = "Re-encode and export"
        waitFor("ready") { screen.onAllNodesWithText(button).fetchSemanticsNodes().isNotEmpty() }
        waitFor("enabled") { runCatching { screen.onNodeWithText(button).assertIsEnabled() }.isSuccess }
        screen.onNodeWithText("This edit uses: $uses.", substring = true).assertExists()
        screen.onNodeWithText("The result has 25 frames per second.").assertExists()
        screen.onNodeWithText(button).performScrollTo().performClick()
        waitFor("saved") { model.exportState.value.let { it !is ExportState.Running && it != ExportState.Idle } }
        val saved = model.exportState.value as ExportState.Saved
        screen.activity.contentResolver.openFileDescriptor(saved.uri, "r")!!.use { VideoSource.open(it) }.use { result ->
            assertEquals(length.toDouble(), result.index.durationUs.toDouble(), 1000.0)
            assertEquals((length / 40_000).toInt(), result.index.count)
            StillDecoder(result).use { new ->
                StillDecoder(state.main!!.source).use { old ->
                    for (n in frames) {
                        val at = draft.timeline.frameAt(n * 40_000L + 20_000)
                        val shown = draft.timeline.sourceFrame(at).frame
                        val off = listOf(at - 1, at, at + 1).filter { it in draft.timeline.all }.minOf { difference(old.render(draft.timeline.sourceFrame(it).frame), new.render(n)) }
                        assertTrue("frame $n: $off", off < 4)
                        // The number in the picture tells it from others.
                        assertTrue("frame $n is not any one", difference(old.render((shown + 60) % 150), new.render(n)) > off + 1)
                    }
                }
            }
        }
    }

    /** Two videos, one of them stored turned, each with its own effects, and a size that fits neither. */
    @Test
    fun anExportHasTheStillPictures() {
        open("rot90.mp4", "insert.mp4")
        val first = draft.timeline.framesOf(0)
        model.changeEffects(first) { Effects(turn = 270, mirrored = true, crop = Crop(16, 32, 400, 300), fadeIn = Fade(0, 400_000)) }
        model.changeEffects(first.last + 1..draft.timeline.lastFrame) { Effects(flipped = true, fill = Fill.Cut) }
        model.chooseSize(PictureSize(480, 270))
        for (container in listOf(Container.Mp4, Container.Ts)) {
            model.choose(state.export.copy(container = container, video = VideoSettings(VideoEncoder.X264, kbps = 20_000)))
            choose("Export…")
            val button = "Re-encode and export"
            waitFor("ready") { screen.onAllNodesWithText(button).fetchSemanticsNodes().isNotEmpty() }
            waitFor("enabled") { runCatching { screen.onNodeWithText(button).assertIsEnabled() }.isSuccess }
            screen.onNodeWithText("Effects change the picture itself", substring = true).assertExists()
            screen.onNodeWithText(button).performScrollTo().performClick()
            waitFor("saved") { model.exportState.value.let { it !is ExportState.Running && it != ExportState.Idle } }
            assertTrue("${model.exportState.value}", model.exportState.value is ExportState.Saved)
            screen.onNodeWithText("Compare").performClick()
            waitFor("comparison") { state.comparison != null && state.opening == null }
            val comparison = state.comparison!!
            assertEquals(480 to 270, comparison.result.info.run { width to height })
            for (n in listOf(0, 5, first.last, first.last + 1, first.last + 20)) {
                val both = runBlocking { model.compared(comparison, n, false) }
                assertEquals("the whole picture", 1f to 1f, both.width to both.height)
                val off = difference(both.original, both.new)
                assertTrue("$container, frame $n: $off", off < 4)
            }
            val other = runBlocking { model.compared(comparison, 5, false).original to model.compared(comparison, first.last + 1, false).new }
            assertTrue("other frames differ", difference(other.first, other.second) > 15)
            model.endComparison()
        }
    }
}
