// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CopyPlanTest {
    /** Clean cuts every 30 frames. */
    private val a = FakeFootage("a", 150, keys = intArrayOf(0, 30, 60, 90, 120))
    private val b = FakeFootage("b", 100, keys = intArrayOf(0, 50))

    private fun plan(vararg parts: Pair<Footage, IntRange>) = CopyPlan.of(parts.map { Segment(it.first, it.second) })
    private fun CopyPlan.ranges() = segments.map { it.frames }

    @Test
    fun cleanCutsStayWhereTheyAre() {
        val p = plan(a to 0..29, b to 50..99, a to 60..119)!!
        assertEquals(emptyList<MovedCut>(), p.moves)
        assertEquals(p.chosen, p.segments)
    }

    @Test
    fun eachUncleanCutMovesToTheNearestCleanPlace() {
        val p = plan(a to 0..32, a to 88..149, b to 10..99)!!
        assertEquals(listOf(0..29, 90..149, 0..99), p.ranges())
        assertEquals(
            listOf(MovedCut(0, true, 32, 29), MovedCut(1, false, 88, 90), MovedCut(2, false, 10, 0)), p.moves,
        )
        assertEquals(listOf(-3, 2, -10), p.moves.map { it.shift })
    }

    @Test
    fun shortSegmentsKeepSomethingOfWhatWasChosen() {
        // The nearest start would be 60, which is past the segment.
        assertEquals(listOf(0..49, 30..59), plan(b to 0..49, a to 50..55)!!.ranges())
    }

    @Test
    fun aSmallGapCanVanish() {
        val p = plan(a to 0..33, a to 38..149)!!
        assertEquals(listOf(0..149), p.ranges())
        assertEquals(1, p.vanished)
        assertEquals(2, p.moves.size)
    }

    @Test
    fun aSingleSegmentKeepsEveryChosenFrame() {
        val p = plan(a to 31..61)!!
        assertEquals(listOf(30..89), p.ranges())
        assertEquals(listOf(-1, 28), p.moves.map { it.shift })
    }

    @Test
    fun impossibleWithoutACleanStart() {
        val late = FakeFootage("late", 20, keys = intArrayOf(15))
        assertNull(plan(a to 0..29, late to 0..9))
    }
}
