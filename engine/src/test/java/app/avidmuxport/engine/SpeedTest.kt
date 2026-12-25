// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedTest {
    private val a = FakeFootage("a", 100)
    private val b = FakeFootage("b", 30, LongArray(31) { it * 33_333L })

    @Test
    fun timesFollowTheSpeed() {
        val draft = Draft(Timeline.of(listOf(Segment(a, 0..99), Segment(b, 0..29))))
        val fast = draft.withSpeed(50..99, null, Speed(200))
        assertEquals(listOf(0..49, 50..99, 0..29), fast.timeline.segments.map { it.frames })
        assertEquals(2_000_000L + 1_000_000 + 999_990, fast.timeline.durationUs)
        assertEquals(2_200_000L, fast.timeline.startUs(60))
        assertEquals(2_220_000L, fast.timeline.endUs(60))
        assertEquals("chapters count by the new times", 2_200_000L, fast.goTo(60).withName("x").exportChapters().single().startUs)
        assertEquals("only this video", listOf(300, 100), draft.withSpeed(draft.timeline.all, a, Speed(300)).timeline.segments.map { it.speed.percent })
        assertEquals("the parts belong together again", draft, fast.withSpeed(50..99, null, Speed.NORMAL))
        assertEquals("the same frames", draft.timeline.all.map { draft.timeline.sourceFrame(it) }, fast.timeline.all.map { fast.timeline.sourceFrame(it) })
    }

    /** Rounding never leads to the frame before or after. */
    @Test
    fun eachFrameIsFoundAtItsTime() {
        for (percent in Speed.RANGE) for (video in listOf(a, b)) {
            val timeline = Timeline.of(listOf(Segment(a, 7..9), Segment(video, 3..29, speed = Speed(percent))))
            for (frame in timeline.all) {
                assertEquals("$percent, start of $frame", frame, timeline.frameAt(timeline.startUs(frame)))
                assertEquals("$percent, near the end of $frame", frame, timeline.frameAt(timeline.endUs(frame) - 10))
            }
            assertEquals(timeline.durationUs, timeline.endUs(timeline.lastFrame))
        }
    }

    @Test
    fun aFadeTakesAsLongAsTheUserSays() {
        val draft = Draft(Timeline.of(a)).withSpeed(0..99, null, Speed(200)).withFade(0..99, null, true, 500_000, Fade.BLACK)
        assertEquals(Fade(0, 1_000_000), draft.timeline.segments[0].effects.fadeIn)
        assertEquals(500_000L, draft.fadeUs(0..99, null, true))
        assertNull(draft.fadeUs(0..99, null, false))
    }

    /** Slow parts keep all frames with their times. Fast ones would have too many. */
    @Test
    fun onlyFastPartsNeedARate() {
        val draft = Draft(Timeline.of(b))
        assertNull(draft.exportRate(b))
        assertNull(draft.withSpeed(0..9, null, Speed(50)).exportRate(b))
        val fast = draft.withSpeed(0..9, null, Speed(150))
        assertEquals(FrameRate(30, 1), fast.exportRate(b))
        assertEquals(FrameRate(25, 1), fast.copy(rate = FrameRate(25, 1)).exportRate(b))
        assertNull("not in the marked part", fast.mark(10..20).exportRate(b))
    }

    @Test
    fun whatTheUserTypes() {
        assertEquals(listOf(150, 75, 25, 400, 200, 80), listOf("1.5", "0,75", " 0.25× ", "4", "2x", "0.8").map(Speed::parse))
        for (text in listOf("", "0", "0.24", "4.01", "-1", "1.234", "fast", "10")) assertNull(text, Speed.parse(text))
        assertEquals(listOf("0.25×", "0.8×", "1×", "1.5×", "3×", "1.05×"), listOf(25, 80, 100, 150, 300, 105).map { Speed(it).label })
        assertEquals(Speed.NORMAL, Speed.of(100, keepsPitch = false))
        assertTrue(Speed.of(200, false) != Speed.of(200, true))
    }
}
