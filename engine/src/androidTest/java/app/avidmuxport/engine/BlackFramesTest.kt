// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BlackFramesTest {
    /** Frames 40 to 49 and 100 of these clips are black. */
    @Test
    fun findsBlackFramesAcrossFiles() {
        for (name in listOf("h264.mp4", "hevc10.mkv", "fullrange.mp4")) Clips.open("black/$name").use { black ->
            Clips.open("h264_bf.mp4").use { other ->
                val t = Timeline.of(listOf(black.whole(), other.whole(), black.whole()))
                assertEquals(name, 40, t.findBlack(0, backward = false))
                assertEquals(name, 41, t.findBlack(40, backward = false))
                assertEquals(name, 340, t.findBlack(100, backward = false))
                assertEquals(name, 100, t.findBlack(340, backward = true))
                assertNull(name, t.findBlack(400, backward = false))
            }
        }
    }
}
