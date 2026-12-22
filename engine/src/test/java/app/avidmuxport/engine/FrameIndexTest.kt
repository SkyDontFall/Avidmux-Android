// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameIndexTest {
    /** 100 frames, 40 ms each, a keyframe every 30. */
    private val closed = FrameIndex(
        LongArray(101) { it * 40_000L }, intArrayOf(0, 30, 60, 90), intArrayOf(0, 30, 60, 90),
        intArrayOf(29, 59, 89, 99),
    )

    /** Open GOPs: two frames before each keyframe belong to it and are lost when cutting there. */
    private val open = FrameIndex(
        LongArray(101) { it * 40_000L }, intArrayOf(0, 30, 60, 90), intArrayOf(0, 30, 90),
        intArrayOf(27, 57, 87, 99),
    )

    @Test
    fun frameAtUsesRealTimesNotAFrameRate() {
        val variable = FrameIndex(longArrayOf(0, 10, 500, 510, 600), intArrayOf(0), intArrayOf(0), intArrayOf(3))
        assertEquals(0, variable.frameAt(-5))
        assertEquals(0, variable.frameAt(9))
        assertEquals(1, variable.frameAt(10))
        assertEquals(1, variable.frameAt(499))
        assertEquals(2, variable.frameAt(500))
        assertEquals(3, variable.frameAt(599))
        assertEquals(3, variable.frameAt(10_000))
        assertEquals(500, variable.endUs(1))
        assertEquals(600, variable.durationUs)
    }

    @Test
    fun keyframeStepping() {
        assertTrue(closed.isKeyframe(30))
        assertFalse(closed.isKeyframe(31))
        assertEquals(30, closed.keyframeBefore(60))
        assertEquals(60, closed.keyframeBefore(61))
        assertNull(closed.keyframeBefore(0))
        assertEquals(60, closed.keyframeAfter(30))
        assertEquals(30, closed.keyframeAfter(29))
        assertNull(closed.keyframeAfter(90))
    }

    @Test
    fun snappingKeepsEverythingChosen() {
        assertEquals(30..59, closed.snapForCopy(35..50))
        assertEquals(30..59, closed.snapForCopy(30..59))
        assertEquals(30..89, closed.snapForCopy(59..60))
        assertEquals(0..99, closed.snapForCopy(0..99))
        assertEquals(90..99, closed.snapForCopy(95..95))
        for (a in 0..99) for (b in a..99) {
            val s = closed.snapForCopy(a..b)!!
            assertTrue(s.first <= a && s.last >= b)
        }
    }

    @Test
    fun snappingWithOpenGops() {
        assertEquals(30..57, open.snapForCopy(35..50))
        // Frame 58 belongs to the next group, so that group is needed too.
        assertEquals(30..87, open.snapForCopy(35..58))
        // 60 is a keyframe but not a clean place to start a copy.
        assertEquals(30..87, open.snapForCopy(60..70))
    }

    @Test
    fun snappingWithoutEarlierCutPoint() {
        val late = FrameIndex(LongArray(11) { it * 1L }, intArrayOf(5), intArrayOf(5), intArrayOf(4, 9))
        assertEquals(5..9, late.snapForCopy(0..2))
        val none = FrameIndex(LongArray(11) { it * 1L }, intArrayOf(), intArrayOf(), intArrayOf(9))
        assertNull(none.snapForCopy(0..9))
    }
}
