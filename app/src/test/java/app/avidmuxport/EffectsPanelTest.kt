// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import app.avidmuxport.engine.Crop
import app.avidmuxport.engine.Effects
import app.avidmuxport.engine.Fade
import app.avidmuxport.engine.Fill
import app.avidmuxport.engine.PictureSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The panel in which the user chooses effects. */
class EffectsPanelTest : ScreenTest() {
    private val effects get() = draft.timeline.segments.map { it.effects }

    private fun tap(text: String) {
        screen.onNodeWithText(text).performScrollTo().performClick()
        screen.waitForIdle()
    }

    /** Opens the menu that shows [now], and takes [then]. If several show it, [which] of them, from the top. */
    private fun pick(now: String, then: String, which: Int = 0) {
        screen.onAllNodesWithText(now)[which].performScrollTo().performClick()
        screen.waitForIdle()
        screen.onAllNodesWithText(then).run { get(fetchSemanticsNodes().size - 1) }.performScrollTo().performClick()
        screen.waitForIdle()
    }

    @Test
    fun oneVideo() {
        open("h264_bf.mp4")
        press("Effects: none")
        screen.onNodeWithText("This segment").assertDoesNotExist()
        tap("Turn right")
        assertEquals(listOf(Effects(turn = 90)), effects)
        waitFor("picture") { state.picture?.run { width to height } == 360 to 640 }
        tap("Mirror")
        tap("Turn left")
        assertEquals("a turn is what the user sees", listOf(Effects(turn = 180, mirrored = true)), effects)
        pick("Nothing cut off", "1:1")
        assertEquals(Crop(140, 0, 360, 360), effects[0].crop)
        screen.onNodeWithText("1:1, 360×360").assertExists()
        picture("effects")
        // The numbers count from the sides of the picture as it is seen.
        screen.onNodeWithContentDescription("Cut off top in pixels").performScrollTo().performTextReplacement("20")
        screen.onNodeWithContentDescription("Cut off top in pixels").performImeAction()
        screen.waitForIdle()
        assertEquals(Crop(140, 20, 360, 340), effects[0].crop)
        assertEquals(PictureSize(360, 340), state.output!!.size)
        screen.onNodeWithText("This picture has another shape than the result:").assertDoesNotExist()
        pick("360×340", "1920×1080", 1) // The first one is the crop.
        assertEquals(PictureSize(1920, 1080), draft.canvas)
        tap("Cut off the edges")
        assertEquals(Fill.Cut, effects[0].fill)
        pick("None", "1 s")
        assertEquals(Fade(0, 1_000_000), effects[0].fadeIn)
        pick("Black", "White")
        assertEquals(Fade(0, 1_000_000, Fade.WHITE), effects[0].fadeIn)
        picture("effects_more")
        press("Undo")
        assertEquals(Fade(0, 1_000_000), effects[0].fadeIn)
        tap("Remove these effects")
        assertEquals(listOf(Effects.NONE), effects)
        press("Close")
        screen.onNodeWithContentDescription("Effects: none").assertIsDisplayed()
    }

    @Test
    fun severalSegments() {
        open("h264_bf.mp4", "insert.mp4")
        val first = draft.timeline.framesOf(0).count()
        // Two parts of the first video, and the other one after them.
        mark(40..59)
        model.deleteMarked()
        model.goTo(10)
        press("Effects: none")
        tap("Turn right")
        assertEquals("all of this video", listOf(90, 90, 0), effects.map { it.turn })
        tap("This segment")
        tap("Flip")
        assertEquals(listOf(true, false, false), effects.map { it.flipped })
        pick("None", "0.5 s")
        assertEquals(listOf(Fade(0, 500_000), null, null), effects.map { it.fadeIn })
        // A part of a segment gets its own.
        press("Close")
        mark(50..69)
        press("Effects: turn, mirror, fade")
        tap("Marked part")
        tap("Mirror")
        assertEquals(listOf(0..39, 60..69, 70..89, 90..<first), draft.timeline.segments.dropLast(1).map { it.frames })
        assertEquals(listOf(false, false, true, false, false), effects.map { it.mirrored })
        picture("effects_segments")
    }

    /** The first or the last frame is only the color, whatever is cut away later. */
    @Test
    fun fadesAtBothEnds() {
        open("h264_bf.mp4")
        mark(10..60)
        model.keepMarked()
        val index = draft.timeline.segments[0].source.index
        model.changeFade(draft.timeline.all, null, true, 400_000, Fade.BLACK)
        model.changeFade(draft.timeline.all, null, false, 100_000_000, Fade.WHITE)
        assertEquals(Fade(index.startUs(10), index.startUs(20)), effects[0].fadeIn)
        assertEquals("no longer than the segment", Fade(index.startUs(10), index.startUs(60), Fade.WHITE), effects[0].fadeOut)
        model.goTo(0)
        mark(0..4)
        model.deleteMarked()
        assertEquals("a cut leaves the other frames as they were", Fade(index.startUs(10), index.startUs(20)), effects[0].fadeIn)
        model.changeFade(draft.timeline.all, null, true, 0, Fade.BLACK)
        assertNull(effects[0].fadeIn)
    }
}
