// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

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
            Clips.open(file).use { source ->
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
