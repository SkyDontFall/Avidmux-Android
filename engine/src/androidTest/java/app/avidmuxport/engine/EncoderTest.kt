// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone's encoders and those in the app, with the user's settings. encoder_test on the desktop has more on the latter. */
class EncoderTest {
    private val problems = mutableListOf<String>()
    private val encoders = VideoEncoder.usable() - VideoEncoder.Auto - InstrumentationRegistry.getArguments().getString("without").orEmpty().split(',').mapNotNull { n -> VideoEncoder.entries.find { it.name == n } }.toSet()

    /** Notes what goes wrong, so that one run shows everything. */
    private fun attempt(name: String, run: () -> String) {
        val text = try { run() } catch (e: Throwable) { "FAILS: $e".also { problems += "$name: ${e.message}" } }
        println("$name: $text")
    }

    /** With a folder for the notes of two passes. */
    private fun <T> encoded(edit: Edit, container: Container, use: (VideoSource, File) -> T): T {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file = File.createTempFile("out", "." + container.extension, cache)
        val notes = File(cache, "passes").apply { deleteRecursively(); mkdirs() }
        try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE).use { Exporter.export(edit, container, it, null, notes) }
            return Clips.open(file).use { use(it, file) }
        } finally {
            file.delete()
            notes.deleteRecursively()
        }
    }

    private fun phoneCodes(file: File): List<Int>? = runCatching { mutableListOf<Int>().also { phoneDecodes(file, it) } }.getOrNull()

    /** Every frame at its place for FFmpeg and for the phone's own decoder, with the codec, size and keyframes that were chosen. */
    @Test
    fun everyEncoderInEveryFileType() {
        Clips.open("h264_bf.mp4").use { source ->
            val range = 31..105
            val want = source.codes(range)
            for (encoder in encoders) for (c in Container.entries.filterNot { it.isRaw }) for (side in listOf(0, 240)) {
                val edit = Edit(source, listOf(Segment(source, range)), ExportMode.Reencode, video = VideoSettings(encoder, effort = Effort.Fast, keyframes = 1, side = side))
                if (Exporter.encodeProblem(edit, c) != null) continue
                attempt("$encoder in ${c.label}, ${if (side == 0) "same size" else "${side}p"}") {
                    encoded(edit, c) { out, file ->
                        assertEquals(encoder.codec, out.info.codec)
                        assertEquals("size", if (side == 0) 640 to 360 else 426 to 240, out.info.width to out.info.height)
                        assertEquals("frames", want, out.codes(0..out.index.lastFrame))
                        val keys = out.index.keyframesIn(0..out.index.lastFrame)
                        assertTrue("keyframes $keys", (keys + out.index.count).zipWithNext().all { (a, b) -> b - a <= 26 })
                        if (!c.androidFinds(encoder.codec!!)) return@encoded "Android does not find it"
                        // Android's reader leaves out the last packet of every TS file, which can be a frame shortly before the last one.
                        val lost = if (c == Container.Ts) (want - phoneCodes(file).orEmpty().toSet()).also { assertTrue("lost $it", it.size == 1 && it[0] > 100) } else emptyList()
                        assertEquals("the phone's decoder", want - lost.toSet(), phoneCodes(file))
                        "right, keyframes $keys"
                    }
                }
            }
        }
        assertEquals(emptyList<String>(), problems)
    }

    /** Ten bits and the colors of HDR are kept, or the app says before that they are not. */
    @Test
    fun deepColors() {
        for (name in listOf("hdr10.mp4", "hevc10.mov")) Clips.open(name).use { source ->
            val range = 10..39
            val want = source.codes(range)
            for (encoder in encoders) for (c in listOf(Container.Mp4, Container.Mkv)) attempt("$name with $encoder in ${c.label}") {
                val edit = Edit(source, listOf(Segment(source, range)), ExportMode.Reencode, video = VideoSettings(encoder, effort = Effort.Fast))
                val warned = Exporter.reencodeWarnings(edit, c).any { "can only keep 8 bits" in it }
                if (!encoder.isPhones && encoder != VideoEncoder.X264) assertTrue("the app's own keep 10 bits", !warned)
                encoded(edit, c) { out, file ->
                    assertEquals("bits", if (warned) 8 else 10, out.info.bitDepth)
                    assertEquals("brightness", source.info.transfer, out.info.transfer)
                    assertEquals("frames", want, out.codes(0..out.index.lastFrame))
                    assertEquals("the phone's decoder", want, phoneCodes(file))
                    "${out.info.bitDepth} bits, ${out.info.transfer}"
                }
            }
        }
        assertEquals(emptyList<String>(), problems)
    }

    /** 12 seconds like those of a camera. The app says it before if an encoder may make more. */
    @Test
    fun theBitrateIsMet() {
        Clips.open("encoders/moving.mp4").use { source ->
            for (encoder in encoders) for (kbps in if (encoder.isPhones) listOf(1000, 4000, 12_000) else listOf(2000)) attempt("$encoder at $kbps kbit/s") {
                // The app's own are slow, so they get smaller pictures.
                val video = VideoSettings(encoder, kbps, effort = Effort.Fast, side = if (encoder.isPhones) 0 else 720)
                val edit = Edit(source, listOf(Segment(source, 0..source.index.lastFrame)), ExportMode.Reencode, video = video)
                val warned = Exporter.reencodeWarnings(edit, Container.Mp4).any { "may not get down to this bitrate" in it }
                assertEquals("warned", encoder == VideoEncoder.PhoneH264 && kbps == 1000, warned)
                encoded(edit, Container.Mp4) { out, _ ->
                    val off = out.info.videoBitrate / (kbps * 1000.0) - 1
                    assertTrue("off by %.1f %%".format(off * 100), warned && off > 0 || abs(off) <= if (encoder.isPhones) 0.15 else 0.10)
                    "off by %.1f %%".format(off * 100) + if (warned) ", as the app says before" else ""
                }
            }
        }
        assertEquals(emptyList<String>(), problems)
    }
}
