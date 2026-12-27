// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class IndexTest {
    /** Every frame of every clip shows the number it should, in order and after random jumps. */
    @Test
    fun previewShowsExactlyTheIndexedFrame() {
        val problems = CopyOnWriteArrayList<String>()
        // rot90.mp4 has its barcode turned; see rotationIsApplied.
        Clips.all().filter { it.name != "rot90.mp4" }.parallelStream().forEach { file ->
            val opened = try { Clips.open(file) } catch (e: EngineException) { problems += "${file.name}: ${e.message}"; return@forEach }
            opened.use { source ->
                StillDecoder(source).use { decoder ->
                    val seen = (0..source.index.lastFrame).map { decoder.render(it, 640).barcode() }
                    if (seen.zipWithNext().any { (a, b) -> b <= a }) problems += "${file.name}: order $seen"
                    val jumps = listOf(seen.size - 1, 0, seen.size / 2, 1, seen.size / 3, seen.size / 3 - 1)
                    StillDecoder(source).use { other ->
                        for (n in jumps) {
                            val got = other.render(n, 640).barcode()
                            if (got != seen[n]) problems += "${file.name}: jump to $n gave $got, not ${seen[n]}"
                        }
                    }
                    println("${file.name}: ${seen.size} frames, ${seen.first()}..${seen.last()}")
                }
            }
        }
        assertEquals(emptyList<String>(), problems.toList())
    }

    /** WMV 3, VC-1 and VP6: the same picture for a frame, however it was reached. That it is the right one is up to sample_test. */
    @Test
    fun publicSamplesShowTheSameFrameHoweverItIsReached() {
        val frames = mapOf("vc1_fields.mkv" to 30, "vc1_wmapro.mkv" to 120, "vc1_wmapro.wmv" to 120, "vp6.flv" to 174, "vp6_alpha.flv" to 93, "wmv3.mkv" to 24, "wmv3.wmv" to 24)
        assertEquals(frames.keys.toList(), Clips.samples().map { it.name })
        for (file in Clips.samples()) Clips.open(file).use { source ->
            assertEquals(file.name, frames[file.name], source.index.lastFrame + 1)
            val inOrder = StillDecoder(source).use { d -> (0..source.index.lastFrame).map { d.render(it, 640).pixels() } }
            assertTrue("${file.name}: something moves", inOrder.distinct().size > inOrder.size / 2)
            StillDecoder(source).use { d ->
                for (n in listOf(source.index.lastFrame, 3, source.index.lastFrame / 2, 0, 2, 1))
                    assertEquals("${file.name} frame $n", inOrder[n], d.render(n, 640).pixels())
            }
        }
    }

    private fun Bitmap.pixels(): Int = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }.contentHashCode()

    @Test
    fun withoutADecoderTheFileIsRefusedByName() {
        val error = assertThrows(EngineException::class.java) { Clips.open("refused/ffv1.mkv") }
        assertEquals("This app cannot decode FFV1 video.", error.message)
    }

    @Test
    fun rotationIsApplied() {
        Clips.open("rot90.mp4").use { source ->
            assertEquals(270, source.info.rotation)
            StillDecoder(source).use {
                val b = it.render(5, 640)
                assertEquals(360 to 640, b.width to b.height)
            }
        }
    }

    @Test
    fun aStreamThatCannotBeRewoundIsRefused() {
        val (from, to) = ParcelFileDescriptor.createPipe()
        to.use {
            val error = assertThrows(EngineException::class.java) { from.use { VideoSource.open(it) } }
            assertTrue(error.message, error.message!!.startsWith("This file is a stream that cannot be rewound."))
        }
    }

    @Test
    fun startTimesAreRelativeToTheFirstFrame() {
        Clips.open("mpeg2_offset.ts").use {
            assertEquals(0L, it.index.startUs(0))
            assertEquals(40_000L, it.index.startUs(1))
            assertEquals(6_000_000L, it.index.durationUs)
        }
    }
}
