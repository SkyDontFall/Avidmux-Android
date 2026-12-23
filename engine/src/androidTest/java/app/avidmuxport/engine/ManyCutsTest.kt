// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import java.util.concurrent.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Edits with 24 segments of one video. */
class ManyCutsTest {
    /** Parts of 19 to 25 frames from all over the video, wherever they start. */
    private fun scattered(source: VideoSource) = List(24) { i ->
        val first = (i * 53 + 7) % (source.index.count - 45)
        Segment(source, first..first + 19 + i % 7)
    }

    /** Whole groups of pictures from all over the video. */
    private fun groups(source: VideoSource) = List(24) { i ->
        val starts = (0..source.index.lastFrame).filter { source.index.canJoinAt(it) }
        val first = starts[(i * 3 + i / 5) % starts.size]
        Segment(source, first..source.index.copyEndFrom(first)!!)
    }

    private fun check(name: String, source: VideoSource, segments: List<Segment>, out: VideoSource) {
        val all = source.codes(0..source.index.lastFrame)
        val codes = out.codes(0..out.index.lastFrame)
        assertEquals("$name frames", segments.flatMap { all.slice(it.frames) }, codes)
        val starts = segments.runningFold(0) { at, s -> at + s.frames.count() }
        assertEquals("$name audio tracks", source.info.audio.size, out.info.audio.size)
        for (t in out.info.audio.indices) {
            val error = out.syncError(t, codes, starts)
            println("$name track $t: sound off by ${"%.1f".format(error * 1000)} ms at worst")
            assertTrue("$name: sound is off by $error s", error < 0.05)
        }
    }

    @Test
    fun copiesOfManyGroups() = checkClips(
        listOf("h264_bf.mp4", "h264_nobf.mkv", "h264_opengop.mp4", "hevc_bf.mp4", "hevc_bf.ts", "two_audio.mkv", "vfr.mp4", "xvid.avi"),
    ) { source, name ->
        val segments = groups(source)
        for (container in Container.entries) exported(Edit(source, segments, ExportMode.Copy), container) { out, file ->
            val plan = Exporter.planSound(Edit(source, segments, ExportMode.Copy), container)
            assertTrue("$name: sound is converted: $plan", plan.all { it.format == null })
            check("$name $container", source, segments, out)
            assertArrayEquals(
                "$name packets",
                segments.flatMap { Native.videoPacketHashes(source.handle, it.frames.first, it.frames.last).asList() }.toLongArray(),
                Native.videoPacketHashes(out.handle, 0, out.index.lastFrame),
            )
            if (container == Container.Mp4) checkIndexFirst(file)
            checkOnPhone("$name $container", out, file)
        }
    }

    /** The phone's own decoder returns every frame, in order. */
    private fun checkOnPhone(name: String, out: VideoSource, file: java.io.File) {
        // Phones need not have a decoder for the other formats.
        if (out.info.codec != "h264" && out.info.codec != "hevc") return
        val times = phoneDecodes(file)
        assertEquals("$name: frames from the phone's decoder", out.index.count, times.size)
        assertEquals("$name: order", times.sorted(), times)
    }

    @Test
    fun reencodingWithTheOriginalSound() = checkClips(
        listOf("h264_bf.mp4", "h264_bf.ts", "two_audio.mkv", "xvid.avi", "hevc_bf.mov"),
    ) { source, name ->
        val segments = scattered(source)
        val container = Container.defaultFor(source.info)
        val edit = Edit(source, segments, ExportMode.Reencode, Sound.Original)
        val plan = Exporter.planSound(edit, container)
        assertTrue("$name: sound is converted: $plan", plan.all { it.format == null })
        exported(edit, container) { out, file ->
            check(name, source, segments, out)
            for (t in source.info.audio.indices) {
                assertEquals("$name codec", source.info.audio[t].codec, out.info.audio[t].codec)
                val known = Native.audioPacketHashes(source.handle, t).toSet()
                val copied = Native.audioPacketHashes(out.handle, t)
                assertTrue("$name: sound packets were changed", copied.isNotEmpty() && copied.all { it in known })
            }
            if (container == Container.Mp4) checkIndexFirst(file)
            checkOnPhone(name, out, file)
        }
    }

    @Test
    fun convertedSoundStaysInSync() = checkClips(listOf("h264_bf.mp4", "vfr.mkv", "mpeg2_offset.ts")) { source, name ->
        val segments = scattered(source)
        exported(Edit(source, segments, ExportMode.Reencode), Container.Mp4) { out, _ -> check(name, source, segments, out) }
    }

    @Test
    fun soundFromSeveralVideosHasToBeConverted() {
        Clips.open("h264_bf.mp4").use { source ->
            Clips.open("insert.mp4").use { clip ->
                val plan = Exporter.planSound(Edit.insert(source, clip, 10).copy(sound = Sound.Original), Container.Mp4).single()
                assertTrue("$plan", plan.format != null && plan.reason != null)
            }
        }
    }

    @Test
    fun movingTheIndexCanBeCancelled() {
        Clips.open("size_3840x2160.mp4").use { source ->
            // About 200 MB, as a phone moves a small file faster than the engine reports progress.
            val edit = Edit(source, List(30) { source.whole() }, ExportMode.Copy)
            var last = 0.0
            assertThrows(CancellationException::class.java) {
                Clips.export(edit, Container.Mp4) { last = it; it < 0.6 }
            }
            assertTrue("cancelled at $last", last in 0.6..0.999)
        }
    }

    private fun checkIndexFirst(file: java.io.File) {
        val order = boxes(file)
        assertTrue("$order", "moov" in order && order.indexOf("moov") < order.indexOf("mdat"))
    }
}
