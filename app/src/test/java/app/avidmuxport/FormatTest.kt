// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FormatTest {
    @Test
    fun typedTimes() {
        assertEquals(83_500_000L, parseTime("83.5"))
        assertEquals(83_500_000L, parseTime(" 1:23,5 "))
        assertEquals(3_723_456_000L, parseTime("1:02:03.456"))
        assertEquals(7_000_000L, parseTime("0:07."))
        for (wrong in listOf("", ":", "1:", ":5", "abc", "-5", "1:2:3:4", "1.5:20", "1e3", "NaN", "٣")) assertNull(wrong, parseTime(wrong))
        for (us in listOf(0L, 59_999_000L, 3_600_000_000L, 5_025_123_000L)) assertEquals(us, parseTime(formatTime(us)))
    }
}
