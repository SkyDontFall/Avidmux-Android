// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class MarkersTest {
    @Test
    fun markersMove() {
        assertEquals(15..20, (10..20).withStart(15))
        assertEquals(5..20, (10..20).withStart(5))
        assertEquals(20..20, (10..20).withStart(20))
        assertEquals(10..15, (10..20).withEnd(15))
        assertEquals(10..30, (10..20).withEnd(30))
        assertEquals(10..10, (10..20).withEnd(10))
    }

    @Test
    fun markersSetInTheWrongOrderSwap() {
        assertEquals(20..35, (10..20).withStart(35))
        assertEquals(3..10, (10..20).withEnd(3))
    }
}
