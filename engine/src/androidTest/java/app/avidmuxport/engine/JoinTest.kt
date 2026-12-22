// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lossless joins of different files, decoded by the engine and by the phone's own decoder. */
class JoinTest {
    private val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir

    private fun join(segments: List<Segment>, container: Container, check: (File, VideoSource) -> Unit) {
        val file = File.createTempFile("join", "." + container.extension, cache)
        try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE).use {
                Exporter.export(Edit(segments[0].source as VideoSource, segments, ExportMode.Copy), container, it)
            }
            Clips.open(file).use { check(file, it) }
        } finally {
            file.delete()
        }
    }

    private fun checkJoins(codec: String, kind: String, risky: Boolean) {
        for (extension in listOf("mp4", "mkv", "ts")) for (container in Container.entries) {
            val name = "${codec}_$kind.$extension to ${container.label}"
            Clips.open("pairs/${codec}_first.mp4").use { a ->
                Clips.open("pairs/${codec}_$kind.$extension").use { b ->
                    val parts = listOf(Segment(a, 30..89), Segment(b, 0..99), Segment(a, 0..29), Segment(b, 60..99))
                    assertNull(name, Exporter.joinProblem(parts, container) { "" })
                    assertEquals(name, risky, Exporter.isRiskyJoin(parts))
                    join(parts, container) { file, out ->
                        assertEquals(name, 230, out.index.count)
                        val packets = parts.flatMap { s ->
                            Native.videoPacketHashes((s.source as VideoSource).handle, s.frames.first, s.frames.last).toList()
                        }
                        assertArrayEquals(name, packets.toLongArray(), Native.videoPacketHashes(out.handle, 0, 229))
                        val codes = parts.flatMap { s -> s.frames.map { if (s.source == b) it + 1000 else it } }
                        assertEquals(name, codes, out.codes(0..229))
                        val times = phoneDecodes(file)
                        assertEquals("$name: frames from the phone's decoder", 230, times.size)
                        assertEquals("$name: order", times.sorted(), times)
                    }
                }
            }
        }
    }

    @Test fun h264WithIdenticalSettings() = checkJoins("h264", "same", risky = false)
    @Test fun hevcWithIdenticalSettings() = checkJoins("hevc", "same", risky = false)
    @Test fun h264WithDifferentParameterSets() = checkJoins("h264", "sets", risky = true)
    @Test fun hevcWithDifferentParameterSets() = checkJoins("hevc", "sets", risky = true)

    @Test
    fun anyOtherDifferenceIsRefused() {
        for (property in listOf("size", "format", "color", "range", "depth", "profile", "shape", "rate", "layout", "sound", "number", "rotation"))
            Clips.open("pairs/h264_first.mp4").use { a ->
                Clips.open("pairs/other_$property.mp4").use { b ->
                    val problem = Exporter.joinProblem(listOf(a.whole(), b.whole()), Container.Mp4) { if (it == a) "A" else "B" }
                    assertNotNull(property, problem)
                    assertTrue(problem, problem!!.startsWith("B cannot follow A without re-encoding: "))
                }
            }
    }
}
