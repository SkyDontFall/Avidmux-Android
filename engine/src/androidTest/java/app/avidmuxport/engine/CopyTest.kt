// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import java.util.concurrent.CancellationException
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CopyTest {
    /** Trims every clip and proves the output holds the same compressed video and the right frames. */
    @Test
    fun losslessTrimKeepsPacketsAndFrames() {
        val problems = CopyOnWriteArrayList<String>()
        val done = CopyOnWriteArrayList<String>()
        Clips.all().parallelStream().forEach { file ->
            Clips.open(file).use { source ->
                val n = source.index.lastFrame
                for (container in Container.entries) {
                    val name = "${file.name}->${container.label}"
                    if (container.isRaw || Exporter.pictureProblem(source, container) != null) continue
                    val tracks = if (container == Container.Flv) minOf(1, source.info.audio.size) else source.info.audio.size
                    try {
                        val whole = Edit.losslessTrim(source, n / 3..n / 2)!!
                        val edit = if (tracks == source.info.audio.size) whole else whole.copy(tracks = whole.soundTracks.take(tracks))
                        val kept = edit.segments.single().frames
                        assertTrue("$name range", kept.first <= n / 3 && kept.last >= n / 2)
                        Clips.export(edit, container).use { out ->
                            assertEquals("$name frame count", kept.count(), out.index.count)
                            assertArrayEquals(
                                "$name packets",
                                Native.videoPacketHashes(source.handle, kept.first, kept.last),
                                Native.videoPacketHashes(out.handle, 0, out.index.lastFrame),
                            )
                            assertEquals("$name rotation", source.info.rotation, out.info.rotation)
                            assertEquals("$name audio tracks", tracks, out.info.audio.size)
                            assertEquals("$name transfer", source.info.transfer, out.info.transfer)
                            if (source.info.rotation == 0) assertEquals(
                                "$name frames", source.codes(kept), out.codes(0..out.index.lastFrame),
                            )
                        }
                        done += name
                    } catch (e: Throwable) {
                        problems += "$name: ${e.message}"
                    }
                }
            }
        }
        println("Trimmed ${done.size} clip and container pairs")
        assertEquals(emptyList<String>(), problems.toList())
        assertTrue(done.size >= 300)
    }

    @Test
    fun cutsBetweenKeyframesAreRefused() {
        Clips.open("h264_bf.mp4").use { source ->
            val edit = Edit(source, listOf(Segment(source, 5..20)), ExportMode.Copy)
            assertThrows(EngineException::class.java) { Clips.export(edit, Container.Mp4) }
        }
    }

    @Test
    fun cancelStopsTheExport() {
        Clips.open("h264_bf.mp4").use { source ->
            val edit = Edit.losslessTrim(source, 0..source.index.lastFrame)!!
            assertThrows(CancellationException::class.java) { Clips.export(edit, Container.Mp4) { false } }
        }
    }
}
