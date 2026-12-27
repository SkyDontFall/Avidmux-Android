// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FrameRateTest {
    @Test
    fun typedRatesAreExact() {
        for ((text, rate) in mapOf(
            "25" to "25/1", " 12,5 " to "25/2", "0.1" to "1/10", "240" to "240/1", "24." to "24/1", "10.125" to "81/8", "30.00" to "30/1",
            "23.976" to "24000/1001", "23.98" to "24000/1001", "29.97" to "30000/1001", "47.952" to "48000/1001", "59.94" to "60000/1001", "119.88" to "120000/1001",
            "29.9" to "299/10", "59.9" to "599/10",
        )) assertEquals(text, rate, "${FrameRate.parse(text)}")
        for (wrong in listOf("", ".", ".5", "0", "0.09", "241", "240.001", "-25", "1e2", "25 fps", "30000/1001", "٢٥", "9999")) assertNull(wrong, FrameRate.parse(wrong))
        for (rate in listOf(FrameRate(30000, 1001), FrameRate(1, 10))) assertEquals(rate, FrameRate.read("$rate"))
        for (wrong in listOf("", "25", "0/1", "1/0", "a/b", "25/1/", "1/11", "241/1", "99999999999/1")) assertNull(wrong, FrameRate.read(wrong))
    }

    @Test
    fun lengths() {
        assertEquals(6_000_000, FrameRate(25, 1).durationUs(150))
        assertEquals(1_001_000, FrameRate(30000, 1001).durationUs(30))
    }
}
