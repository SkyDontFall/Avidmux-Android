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
        val fast = draft.withSpeed(50..99, null, 200)
        assertEquals(listOf(0..49, 50..99, 0..29), fast.timeline.segments.map { it.frames })
        assertEquals(2_000_000L + 1_000_000 + 999_990, fast.timeline.durationUs)
        assertEquals(2_200_000L, fast.timeline.startUs(60))
        assertEquals(2_220_000L, fast.timeline.endUs(60))
        assertEquals("chapters count by the new times", 2_200_000L, fast.goTo(60).withName("x").exportChapters().single().startUs)
        assertEquals("only this video", listOf(300, 100), draft.withSpeed(draft.timeline.all, a, 300).timeline.segments.map { it.speed.percent })
        assertEquals("the parts belong together again", draft, fast.withSpeed(50..99, null, 100))
        assertEquals("the same frames", draft.timeline.all.map { draft.timeline.sourceFrame(it) }, fast.timeline.all.map { fast.timeline.sourceFrame(it) })
    }

    /** Rounding never leads to the frame before or after. */
    @Test
    fun eachFrameIsFoundAtItsTime() {
        val ramps = listOf(25 to 400, 400 to 25, 100 to 130, 333 to 77).map { (from, to) -> Speed(from, ramp = Ramp(to, 300_001, 800_003)) }
        val motions = (Speed.RANGE.map { Speed(it) } + ramps).flatMap { listOf(Motion(it), Motion(it, reversed = true), Motion(it, still = 2)) }
        for (motion in motions) for (video in listOf(a, b)) {
            val timeline = Timeline.of(listOf(Segment(a, 7..9), Segment(video, 3..29, motion = motion), Segment(a, 5..5, motion = Motion(holdUs = 1_234_567))))
            for (frame in timeline.all) {
                assertEquals("$motion, start of $frame", frame, timeline.frameAt(timeline.startUs(frame)))
                assertEquals("$motion, end of $frame", frame, timeline.frameAt(timeline.endUs(frame) - 1))
            }
            assertEquals(timeline.durationUs, timeline.endUs(timeline.lastFrame))
        }
    }

    @Test
    fun aFadeTakesAsLongAsTheUserSays() {
        val draft = Draft(Timeline.of(a)).withSpeed(0..99, null, 200).withFade(0..99, null, true, 500_000, Fade.BLACK)
        assertEquals(Fade(0, 1_000_000), draft.timeline.segments[0].effects.fadeIn)
        assertEquals(500_000L, draft.fadeUs(0..99, null, true))
        assertNull(draft.fadeUs(0..99, null, false))
    }

    /** The speed changes evenly with the time that is seen. Whatever is cut, each frame keeps its speed. */
    @Test
    fun aRampGoesFromOneSpeedToTheOther() {
        val draft = Draft(Timeline.of(a)).withSpeed(0..99, null, 100, 300)
        assertEquals("4 s at 2× on average", 2_000_000L, draft.timeline.durationUs)
        assertEquals("1 s at 1.5× on average", 1_500_000.0, draft.timeline.segments[0].speed.placeOf(1_000_000.0), 0.001)
        fun Timeline.lengthOf(frame: Int) = endUs(frame) - startUs(frame)
        assertEquals(40_000.0, draft.timeline.lengthOf(0).toDouble(), 800.0)
        assertEquals(13_333.0, draft.timeline.lengthOf(99).toDouble(), 100.0)
        val cut = draft.mark(20..59).deleteMarked()!!.timeline
        for (frame in 0..19) assertEquals("$frame", draft.timeline.lengthOf(frame), cut.lengthOf(frame))
        for (frame in 20..59) assertEquals("$frame", draft.timeline.lengthOf(frame + 40).toDouble(), cut.lengthOf(frame).toDouble(), 1.0)
        assertEquals("1× to 3×", draft.timeline.segments[0].speed.label)
        assertEquals(FrameRate(25, 1), draft.exportRate(a))
        assertNull("slower only", Draft(Timeline.of(a)).withSpeed(0..99, null, 100, 50).exportRate(a))
    }

    @Test
    fun backwards() {
        val draft = Draft(Timeline.of(a))
        val back = draft.withMotion(10..19, null) { it.motion.copy(reversed = true) }
        fun Draft.shown() = timeline.all.map { timeline.sourceFrame(it).frame }
        assertEquals((0..9) + (19 downTo 10) + (20..99), back.shown())
        assertEquals("a cut in it", (0..9) + (19 downTo 17) + (12 downTo 10) + (20..99), back.mark(13..16).deleteMarked()!!.shown())
        assertEquals("split and together again", back, back.withSpeed(13..16, null, 200).withSpeed(13..16, null, 100))
        assertEquals("forwards again", draft, back.withMotion(10..19, null) { it.motion.copy(reversed = false) })
        for (frame in back.timeline.all) {
            assertEquals("$frame", back.timeline.all.lastOrNull { it < frame && back.timeline.isKeyframe(it) }, back.timeline.keyframeBefore(frame))
            assertEquals("$frame", back.timeline.all.firstOrNull { it > frame && back.timeline.isKeyframe(it) }, back.timeline.keyframeAfter(frame))
        }
        // What the user sees first is the first speed and the fade in, also backwards.
        val ramp = back.withSpeed(10..19, null, 100, 300).timeline
        assertTrue(ramp.run { endUs(10) - startUs(10) > 2 * (endUs(19) - startUs(19)) })
        val fading = back.withFade(10..19, null, true, 200_000, Fade.BLACK)
        assertEquals(Fade(560_000, 760_000), fading.timeline.segments[1].effects.fadeOut)
        assertEquals(200_000L, fading.fadeUs(10..19, null, true))
        assertNull(fading.fadeUs(10..19, null, false))
    }

    @Test
    fun aFrozenFrame() {
        val draft = Draft(Timeline.of(a)).goTo(30)
        fun Draft.shown() = timeline.all.map { timeline.sourceFrame(it).frame }
        val pause = draft.freeze(2_000_000, soundGoesOn = false)!!
        assertEquals("what follows comes later", 6_000_000L, pause.timeline.durationUs)
        assertEquals((0..30) + (30..99), pause.shown())
        assertEquals(1_200_000L to 3_200_000L, pause.timeline.run { startUs(30) to endUs(30) })
        assertNull("no copy of a picture that stays", CopyPlan.of(pause.timeline.segments))
        assertEquals("other changes leave it alone", pause.timeline.segments[1], pause.withSpeed(pause.timeline.all, null, 200).timeline.segments[1])
        assertEquals("some players do not like a frame that stays", FrameRate(25, 1), pause.exportRate(a))
        val over = draft.freeze(500_000, soundGoesOn = true)!!
        assertEquals(4_000_000L, over.timeline.durationUs)
        assertEquals((0..29) + List(13) { 30 } + (43..99), over.shown())
        assertEquals("only up to the end", (0..29) + List(70) { 30 }, draft.freeze(9_000_000, soundGoesOn = true)!!.shown())
        assertNull(draft.withMotion(0..99, null) { it.motion.copy(reversed = true) }.freeze(500_000, soundGoesOn = true))
    }

    /** Slow parts keep all frames with their times. Fast ones would have too many. */
    @Test
    fun onlyFastPartsNeedARate() {
        val draft = Draft(Timeline.of(b))
        assertNull(draft.exportRate(b))
        assertNull(draft.withSpeed(0..9, null, 50).exportRate(b))
        val fast = draft.withSpeed(0..9, null, 150)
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
