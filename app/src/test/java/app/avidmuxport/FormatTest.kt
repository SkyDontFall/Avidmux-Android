// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import app.avidmuxport.engine.Effort
import app.avidmuxport.engine.NewPicture
import app.avidmuxport.engine.Quality
import app.avidmuxport.engine.SoundCodec
import app.avidmuxport.engine.SoundFormat
import app.avidmuxport.engine.VideoEncoder
import app.avidmuxport.engine.VideoSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun typedShapes() {
        assertEquals(16 to 9, parseShape("16:9"))
        assertEquals(16 to 9, parseShape(" 1920 x 1080 "))
        assertEquals(239 to 100, parseShape("2,39:1"))
        assertEquals(1 to 10, parseShape("1/10"))
        for (wrong in listOf("", "16", "16:", ":9", "0:1", "1:0", "-4:3", "1:2:3", "11:1", "a:b", "99999:99998")) assertNull(wrong, parseShape(wrong))
    }

    @Test
    fun sampleRatesAreShownAsTheyAre() {
        for ((rate, text) in mapOf(48_000 to "48", 44_100 to "44.1", 22_050 to "22.05", 11_025 to "11.025", 8_000 to "8")) {
            assertEquals("AAC, stereo, $text kHz, 128 kbit/s", SoundFormat(SoundCodec.Aac, rate, 2, 128, 16).label)
        }
    }

    @Test
    fun typedBitrates() {
        for ((text, kbps) in mapOf("8" to 8000, "0.05" to 50, "2.75" to 2750, "400" to 400_000)) assertEquals(kbps, parseBitrate(text))
        for (wrong in listOf("", "0", "0.04", "401", "-3", "NaN", "Infinity", "1e99", "x")) assertNull(wrong, parseBitrate(wrong))
    }

    @Test
    fun typedFileSizes() {
        for ((text, bytes) in mapOf("25" to 25_000_000L, "0.1" to 100_000L, "7.5" to 7_500_000L, "100000" to 100_000_000_000L)) assertEquals(bytes, parseFileSize(text))
        for (wrong in listOf("", "0", "0.09", "100001", "-3", "NaN", "Infinity", "1e99", "x")) assertNull(wrong, parseFileSize(wrong))
    }

    @Test
    fun furtherTriesAreCounted() {
        assertEquals("", ExportState.Running("a", 0.5f).tryText)
        assertEquals("try 2 of 3, ", ExportState.Running("a", 0.5f, 2).tryText)
    }

    @Test
    fun encodersThatNeedMuchMemory() {
        val large = NewPicture("av1", 3840, 2160)
        assertNull(memoryWarning(VideoEncoder.PhoneHevc, large, 0))
        assertNull(memoryWarning(VideoEncoder.SvtAv1, large, 3_000_000_000))
        val warning = memoryWarning(VideoEncoder.SvtAv1, large, 2_000_000_000)!!
        assertTrue(warning, warning.startsWith("SVT-AV1 (AV1) needs about 2.9 GB of memory for a picture of this size, but only 2 GB are free."))
    }

    @Test
    fun encoderSettingsInOneLine() {
        assertEquals("Automatic", VideoSettings().summary())
        assertEquals("Automatic, 12.5 Mbit/s, 1080p", VideoSettings(kbps = 12_500, effort = Effort.Slow, side = 1080).summary())
        assertEquals("x264 (H.264), good quality", VideoSettings(VideoEncoder.X264).summary())
        assertEquals("Automatic, at most 7.5 MB", VideoSettings(fileSize = 7_500_000).summary())
        assertEquals("SVT-AV1 (AV1), small file, slow, a keyframe every 10 seconds", VideoSettings(VideoEncoder.SvtAv1, quality = Quality.Small, effort = Effort.Slow, keyframes = 10).summary())
    }
}
