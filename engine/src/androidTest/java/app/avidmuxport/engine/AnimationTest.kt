// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** GIF and animated WebP, as Android shows them. */
class AnimationTest {
    private val folder = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir

    private fun <T> written(animation: Animation, segments: List<Segment>, use: (File) -> T): T {
        val file = File.createTempFile("moving", "." + animation.type.extension, folder)
        try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE).use { animation.write(segments, it) }
            return use(file)
        } finally {
            file.delete()
        }
    }

    @Test
    fun androidPlaysThem() {
        for (name in listOf("h264_bf.mp4", "hdr10.mkv", "vfr.mp4")) Clips.open(name).use { source ->
            val segments = listOf(Segment(source, 7..40))
            val (width, height) = Animation.sizeOf(source.info, 320)
            for (type in AnimationType.entries) for (plays in listOf(0, 1, 3)) {
                val animation = Animation(type, width, height, if (plays == 1) 10 else null, plays)
                written(animation, segments) { file ->
                    val what = "$name as $animation"
                    val moving = ImageDecoder.decodeDrawable(ImageDecoder.createSource(file))
                    assertTrue(what, moving is AnimatedImageDrawable)
                    val again = (moving as AnimatedImageDrawable).repeatCount
                    assertEquals(what, if (plays == 0) AnimatedImageDrawable.REPEAT_INFINITE else plays - 1, again)
                    val first = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, _, _ -> decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE }
                    assertEquals(what, width to height, first.width to first.height)
                    assertEquals(what, source.codes(7..7).single(), first.barcode())
                    val expected = animation.expectedBytes(segments)
                    println("$what: ${file.length()} bytes, expected $expected")
                    assertTrue("$what: expected $expected bytes instead of ${file.length()}", abs(expected.toDouble() / file.length() - 1) < 0.6)
                }
            }
        }
    }

    /** How long a usual one takes. */
    @Test
    fun speed() {
        Clips.open("size_1920x1080.mp4").use { source ->
            val segments = listOf(Segment(source, 0..source.index.lastFrame))
            for (type in AnimationType.entries) {
                val (width, height) = Animation.sizeOf(source.info, 480)
                val animation = Animation(type, width, height, 12)
                val start = System.nanoTime()
                val expected = animation.expectedBytes(segments)
                val asked = System.nanoTime()
                written(animation, segments) { println("$type of ${segments[0].durationUs / 1000} ms: ${it.length()} bytes, expected $expected; size in ${(asked - start) / 1_000_000} ms, file in ${(System.nanoTime() - asked) / 1_000_000} ms") }
            }
        }
    }
}
