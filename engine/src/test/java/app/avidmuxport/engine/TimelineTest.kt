// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineTest {
    private val a = FakeFootage("a", 100)
    private val b = FakeFootage("b", 30, LongArray(31) { it * 33_333L })

    /** Frames of uneven length. */
    private val v = FakeFootage("v", 5, longArrayOf(0, 10, 500, 510, 600, 1000), intArrayOf(0, 3))

    private fun timeline(vararg parts: Pair<Footage, IntRange>) = Timeline.of(parts.map { Segment(it.first, it.second) })

    /** Every frame as source and source frame: the plainest possible model of an edit. */
    private fun Timeline.frames() = all.map { sourceFrame(it) }

    @Test
    fun framesMapToTheirSourceAndBack() {
        val t = timeline(a to 10..19, b to 0..4, a to 50..50)
        assertEquals(16, t.frameCount)
        assertEquals(listOf(10, 15), t.cuts)
        assertEquals(SourceFrame(a, 10), t.sourceFrame(0))
        assertEquals(SourceFrame(a, 19), t.sourceFrame(9))
        assertEquals(SourceFrame(b, 0), t.sourceFrame(10))
        assertEquals(SourceFrame(a, 50), t.sourceFrame(15))
        for (f in t.all) assertEquals(f, t.frameOf(t.segmentAt(f), t.sourceFrame(f).frame))
        assertEquals("before the segment", 10, t.frameOf(1, -3))
        assertEquals("after the segment", 14, t.frameOf(1, 29))
    }

    @Test
    fun timesFollowOnAcrossCuts() {
        val t = timeline(v to 1..2, b to 3..4, v to 4..4)
        assertEquals(listOf(0L, 490L, 500L, 33_833L, 67_166L), t.all.map { t.startUs(it) })
        assertEquals(67_566L, t.durationUs)
        for (f in 1..t.lastFrame) assertEquals(t.startUs(f), t.endUs(f - 1))
        assertEquals(t.durationUs, t.endUs(t.lastFrame))
        for (f in t.all) {
            assertEquals(f, t.frameAt(t.startUs(f)))
            assertEquals(f, t.frameAt(t.endUs(f) - 1))
        }
        assertEquals(0, t.frameAt(-5))
        assertEquals(t.lastFrame, t.frameAt(1_000_000))
    }

    @Test
    fun partsThatContinueEachOtherAreOneSegment() {
        assertEquals(1, timeline(a to 0..9, a to 10..19).segments.size)
        assertEquals(2, timeline(a to 0..9, a to 11..19).segments.size)
        assertEquals(2, timeline(a to 0..9, b to 10..19).segments.size)
        val whole = Timeline.of(a)
        val taken = whole.slice(20..39)
        assertEquals("pasting back what was cut undoes the cut", whole, whole.without(20..39)!!.withInserted(taken, 20))
    }

    @Test
    fun keyframesAcrossCuts() {
        val t = timeline(a to 5..14, b to 9..11, a to 21..29, a to 40..41)
        assertEquals(listOf(5, 11, 22), t.all.filter { t.isKeyframe(it) })
        assertEquals(listOf(5, 11, 22), generateSequence(t.keyframeAfter(0)) { t.keyframeAfter(it) }.toList())
        assertEquals(listOf(22, 11, 5), generateSequence(t.keyframeBefore(23)) { t.keyframeBefore(it) }.toList())
        assertNull(t.keyframeBefore(5))
        assertNull(t.keyframeAfter(22))
    }

    @Test
    fun cutsBeforeAndAfter() {
        val t = timeline(a to 0..9, b to 0..9, a to 20..29)
        assertEquals(10, t.cutAfter(0))
        assertEquals(20, t.cutAfter(10))
        assertNull(t.cutAfter(20))
        assertEquals(10, t.cutBefore(20))
        assertNull(t.cutBefore(10))
    }

    @Test
    fun framesAfterTheEndDoNotCount() {
        val t = timeline(a to 0..9, b to 0..9)
        assertEquals(t.slice(15..19), t.slice(15..40))
        assertEquals(emptyList<Segment>(), t.slice(20..40))
        assertEquals(t.without(15..19), t.without(15..40))
        assertEquals(listOf(100, 100, 200), t.changed(15..40, null) { it.copy(motion = Motion(Speed.of(200, true))) }.segments.map { it.speed.percent })
    }

    @Test
    fun removingEverythingIsRefused() {
        assertNull(Timeline.of(a).without(0..99))
        assertEquals(1, Timeline.of(a).without(0..98)!!.frameCount)
    }

    /** Compares hundreds of random edits with the same operations on a plain list of frames. */
    @Test
    fun operationsMatchAPlainListOfFrames() {
        val random = Random(1)
        repeat(300) {
            var t = Timeline.of(a)
            var plain = t.frames()
            repeat(12) {
                val from = random.nextInt(t.frameCount)
                val range = from..random.nextInt(from, t.frameCount)
                assertEquals(plain.slice(range), Timeline.of(t.slice(range)).frames())
                when (random.nextInt(3)) {
                    0 -> t.without(range)?.let {
                        t = it
                        plain = plain.filterIndexed { i, _ -> i !in range }
                    }
                    1 -> {
                        val at = random.nextInt(t.frameCount + 1)
                        val parts = if (random.nextBoolean()) t.slice(range) else listOf(b.whole())
                        val added = Timeline.of(parts).frames()
                        t = t.withInserted(parts, at)
                        plain = plain.take(at) + added + plain.drop(at)
                    }
                    else -> {
                        val i = random.nextInt(t.segments.size)
                        val to = random.nextInt(t.segments.size)
                        val parts = List(t.segments.size) { plain.slice(t.framesOf(it)) }.toMutableList()
                        val moving = t.slice(t.framesOf(i))
                        parts.add(to, parts.removeAt(i))
                        t.without(t.framesOf(i))?.let { t = it.withInserted(moving, parts.take(to).sumOf { p -> p.size }) }
                        plain = parts.flatten()
                    }
                }
                assertEquals(plain, t.frames())
                assertTrue(t.segments.zipWithNext().none { (x, y) -> x.source == y.source && x.frames.last + 1 == y.frames.first })
            }
        }
    }

    /** Searches for source frames in [marked], the way the native search does. */
    private fun Timeline.find(range: IntRange, backward: Boolean, marked: Set<SourceFrame>, seen: MutableList<Double> = mutableListOf()) =
        findIn(range, backward, { seen += it; true }) { segment, frames, progress ->
            progress.onProgress(1.0)
            frames.filter { SourceFrame(segment.source, it) in marked }.let { if (backward != segment.motion.reversed) it.lastOrNull() else it.firstOrNull() } ?: -1
        }

    @Test
    fun searchesGoThroughTheSegmentsInOrder() {
        val t = timeline(a to 50..59, b to 0..9, a to 20..29)
        val marked = setOf(SourceFrame(a, 52), SourceFrame(a, 25), SourceFrame(a, 28), SourceFrame(a, 70), SourceFrame(b, 25))
        assertEquals(2, t.find(t.all, false, marked))
        assertEquals("b's frame 25 is not in the edit", 25, t.find(3..29, false, marked))
        assertEquals(28, t.find(26..29, false, marked))
        assertNull(t.find(29..29, false, marked))
        assertEquals(25, t.find(0..27, true, marked))
        assertEquals(2, t.find(0..24, true, marked))
        assertNull(t.find(0..1, true, marked))
        assertNull(t.find(30..29, false, marked))
        val seen = mutableListOf<Double>()
        t.find(5..24, false, emptySet(), seen)
        assertEquals(listOf(0.25, 0.75, 1.0), seen)
    }
}
