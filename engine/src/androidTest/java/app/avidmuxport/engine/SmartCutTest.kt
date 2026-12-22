// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Experiment, not part of the app: frame-exact cuts that re-encode only the frames around each cut with
 * this phone's encoder and copy the rest. A failure is a finding, see docs/smart-cut.md.
 */
class SmartCutTest {
    private val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir

    private fun export(edit: Edit, container: Container): File =
        File.createTempFile("smart", "." + container.extension, cache).also { file ->
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE).use { Exporter.export(edit, container, it) }
        }

    private fun smartCut(clip: String, container: Container) = Clips.open(clip).use { source ->
        val name = "$clip to ${container.label}"
        // The middle starts and ends where a lossless cut can.
        val middle = source.index.snapForCopy(60..70)!!
        val wanted = middle.first - 13..middle.last + 9
        val sound = if (source.info.audio.isEmpty()) Sound.Aac else Sound.Original
        val ends = listOf(wanted.first..<middle.first, middle.last + 1..wanted.last).map {
            export(Edit(source, listOf(Segment(source, it)), ExportMode.Reencode, sound), Container.Mkv)
        }
        val encoded = ends.map(Clips::open)
        try {
            val parts = listOf(encoded[0].whole(), Segment(source, middle), encoded[1].whole())
            assertNull(name, Exporter.joinProblem(parts, container) { if (it == source) "The video" else "What the encoder made" })
            val file = export(Edit(source, parts, ExportMode.Copy), container)
            try {
                Clips.open(file).use { assertEquals(name, wanted.toList(), it.codes(0..it.index.lastFrame)) }
                val times = phoneDecodes(file)
                assertEquals("$name: frames from the phone's decoder", wanted.count(), times.size)
                assertEquals("$name: order", times.sorted(), times)
            } finally {
                file.delete()
            }
        } finally {
            encoded.forEach { it.close() }
            ends.forEach { it.delete() }
        }
    }

    @Test fun withoutBFrames() = Container.entries.forEach { smartCut("h264_nobf.mp4", it) }
    @Test fun withBFrames() = Container.entries.forEach { smartCut("h264_bf.mp4", it) }
    @Test fun fromMkv() = Container.entries.forEach { smartCut("h264_bf.mkv", it) }
    @Test fun withTaggedColors() = Container.entries.forEach { smartCut("fullrange709.mp4", it) }
    @Test fun withoutSound() = Container.entries.forEach { smartCut("noaudio.mp4", it) }
}
