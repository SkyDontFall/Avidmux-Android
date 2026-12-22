// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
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

    /** Plays the video track through MediaCodec as a player would. Returns the times of all pictures. */
    private fun phoneDecodes(file: File): List<Long> {
        val extractor = MediaExtractor()
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { extractor.setDataSource(it.fileDescriptor) }
        val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        val times = mutableListOf<Long>()
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var sent = false
            val end = System.currentTimeMillis() + 30_000
            while (true) {
                assertTrue("The decoder stopped after ${times.size} frames", System.currentTimeMillis() < end)
                val input = if (sent) -1 else codec.dequeueInputBuffer(5_000)
                if (input >= 0) {
                    val size = extractor.readSampleData(codec.getInputBuffer(input)!!, 0)
                    sent = size < 0
                    codec.queueInputBuffer(
                        input, 0, size.coerceAtLeast(0), extractor.sampleTime.coerceAtLeast(0),
                        if (sent) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0,
                    )
                    extractor.advance()
                }
                val output = codec.dequeueOutputBuffer(info, 5_000)
                if (output < 0) continue
                if (info.size > 0) times += info.presentationTimeUs
                codec.releaseOutputBuffer(output, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return times
            }
        } finally {
            codec.release()
            extractor.release()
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
