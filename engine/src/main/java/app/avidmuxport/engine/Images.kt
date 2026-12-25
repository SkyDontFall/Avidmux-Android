// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.os.ParcelFileDescriptor
import java.math.BigInteger
import java.util.Locale
import kotlin.math.abs

/** Opens pictures for the engine: a file descriptor that it closes, or -1. Called on any thread. */
internal fun interface ImageOpener {
    fun open(index: Int): Int
}

/** Numbered pictures that become one video. The order is that of the lists. */
class ImageFiles(val names: List<String>, val sizes: List<Long>, val rate: FrameRate, private val open: (Int) -> ParcelFileDescriptor?) {
    internal val opener = ImageOpener { i ->
        try {
            open(i)?.detachFd() ?: -1
        } catch (_: Exception) {
            // Whatever went wrong, the engine names the picture and goes on with the others.
            -1
        }
    }
}

/** How many [pictures] are shown in how many [seconds], as whole numbers, so that 29.97 a second are exact. */
data class FrameRate(val pictures: Int, val seconds: Int) {
    init {
        require(pictures in 1..1_000_000 && seconds in 1..1_000_000 && 10L * pictures >= seconds && pictures <= 240L * seconds) { "bad rate $this" }
    }

    /** How long this many frames take. */
    fun durationUs(frames: Int): Long = frames * 1_000_000L * seconds / pictures

    /** Such as 30000/1001, which [read] understands. */
    override fun toString() = "$pictures/$seconds"

    companion object {
        /** What the user typed: from 0.1 to 240, such as 25 or 12.5. 23.976, 29.97 and 59.94 mean the exact rates of television. */
        fun parse(text: String): FrameRate? {
            val clean = text.trim().replace(',', '.')
            if (!Regex("[0-9]{1,3}(\\.[0-9]{0,3})?").matches(clean)) return null
            val thousandths = (clean.substringBefore('.') + clean.substringAfter('.', "").padEnd(3, '0')).toInt()
            if (thousandths !in 100..240_000) return null
            for (whole in listOf(24, 30, 48, 60, 120, 240))
                if (thousandths % 1000 != 0 && abs(thousandths - whole * 1_000_000 / 1001.0) < 5) return FrameRate(whole * 1000, 1001)
            val shared = BigInteger.valueOf(thousandths.toLong()).gcd(BigInteger.valueOf(1000)).toInt()
            return FrameRate(thousandths / shared, 1000 / shared)
        }

        /** The usual rate next to this many pictures a second. */
        fun near(perSecond: Double): FrameRate = parse("%.3f".format(Locale.ROOT, perSecond.coerceIn(1.0, 240.0)))!!

        fun read(text: String): FrameRate? = try {
            text.split('/').takeIf { it.size == 2 }?.let { (pictures, seconds) -> FrameRate(pictures.toInt(), seconds.toInt()) }
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
