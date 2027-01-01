// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.os.Looper
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** Ends the screen while a second file is being opened. */
class ClosingTest : ScreenTest() {
    @Test
    fun endingTheScreenWhileOpening() = ending(true)

    @Test
    fun endingTheScreenWithNothingOpening() = ending(false)

    private fun ending(second: Boolean) {
        val seen = CopyOnWriteArrayList<Throwable>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> seen += e }
        try {
            val slow = host.document("slow.mp4", "h264_bf.mp4")
            if (second) {
                host.whileReading {
                    model.open(listOf(host.clip("h264_bf.mkv"), slow))
                    waitFor("first file") { state.videos.size == 1 }
                    runCatching { screen.activityRule.scenario.close() }.exceptionOrNull()?.let { seen += it }
                }
            } else {
                open("h264_bf.mkv")
                runCatching { screen.activityRule.scenario.close() }.exceptionOrNull()?.let { seen += it }
            }
            repeat(300) {
                runCatching { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)) }.exceptionOrNull()?.let { seen += it }
                Thread.sleep(10)
            }
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
        seen.forEach { it.printStackTrace() }
        assertEquals(emptyList<Throwable>(), seen.toList())
    }
}
