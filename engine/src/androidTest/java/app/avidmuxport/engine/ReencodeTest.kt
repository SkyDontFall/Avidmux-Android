// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.graphics.Bitmap
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.media.MediaFormat
import java.util.concurrent.CancellationException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.math.roundToLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ReencodeTest {
    private val problems = CopyOnWriteArrayList<String>()
    private val notes = CopyOnWriteArrayList<String>()

    /** What Android says of the HEVC encoder it prefers, which is the one the app gets. The app itself tries it out. */
    private val encodesTenBit = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        .firstOrNull { it.isEncoder && MediaFormat.MIMETYPE_VIDEO_HEVC in it.supportedTypes }
        ?.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_HEVC)
        ?.profileLevels.orEmpty().any { it.profile == CodecProfileLevel.HEVCProfileMain10 }

    private fun forEachClip(check: (VideoSource, String) -> Unit) {
        Clips.all().parallelStream().forEach { file ->
            try {
                Clips.open(file).use { check(it, file.name) }
            } catch (e: Throwable) {
                problems += "${file.name}: ${e.message}"
            }
        }
        notes.sorted().forEach(::println)
        assertEquals(emptyList<String>(), problems.toList())
    }

    /** When each beep starts, in seconds from the first frame. */
    private fun VideoSource.beeps(track: Int): List<Double> {
        val rate = 48000
        var lastLoud = -rate
        val starts = mutableListOf<Double>()
        Native.readAudio(handle, track, rate).forEachIndexed { i, v ->
            if (abs(v) > 0.05f) {
                if (i - lastLoud > rate * 3 / 10) starts += i.toDouble() / rate
                lastLoud = i
            }
        }
        return starts
    }

    /** Frame number n of a test clip belongs to n / fps seconds. */
    private fun fps(name: String) = if (name == "insert.mp4") 30.0 else 25.0

    private fun VideoSource.seconds(frame: Int) = (index.startUs(frame) - index.startUs(0)) / 1e6

    /** Largest distance between beeps and the whole seconds of content they belong to. */
    private fun syncError(beeps: List<Double>, contentAtZero: Double): Double = beeps
        .map { it + contentAtZero }
        // A cut inside a beep makes that beep start at the cut.
        .filter { it - contentAtZero > 0.15 || abs(it - it.roundToLong()) < 0.02 }
        .maxOfOrNull { abs(it - it.roundToLong()) } ?: 0.0

    private fun sameTimes(name: String, a: VideoSource, from: Int, b: VideoSource, to: Int, count: Int) {
        for (i in 0 until count) {
            val moved = (a.seconds(from + i) - a.seconds(from)) - (b.seconds(to + i) - b.seconds(to))
            assertTrue("$name: frame $i moved by $moved s", abs(moved) < 0.0011)
        }
    }

    /** Average difference between two frames, 0..255. Catches wrong colors and misplaced planes. */
    private fun pictureError(a: StillDecoder, n: Int, b: StillDecoder, m: Int): Double {
        val x = a.render(n, 320)
        val y = b.render(m, 320)
        assertEquals("picture size", x.width to x.height, y.width to y.height)
        val p = IntArray(x.width * x.height).also { x.getPixels(it, 0, x.width, 0, 0, x.width, x.height) }
        val q = IntArray(p.size).also { y.getPixels(it, 0, x.width, 0, 0, x.width, x.height) }
        return p.indices.sumOf { i ->
            (0..16 step 8).sumOf { abs((p[i] shr it and 255) - (q[i] shr it and 255)) }.toDouble()
        } / (3 * p.size)
    }

    private fun checkPictures(name: String, a: VideoSource, from: Int, b: VideoSource, to: Int, count: Int): Double =
        StillDecoder(a).use { x ->
            StillDecoder(b).use { y ->
                listOf(0, count / 2, count - 1).maxOf { pictureError(x, from + it, y, to + it) }
            }
        }.also { assertTrue("$name: pictures differ by $it", it < 6) }

    private fun checkFormat(name: String, source: VideoSource, out: VideoSource) {
        val a = source.info
        val b = out.info
        val keepsDepth = a.bitDepth > 8 && a.codec != "h264" && encodesTenBit
        assertEquals("$name codec", if (a.codec == "hevc" || keepsDepth) "hevc" else "h264", b.codec)
        assertEquals("$name bit depth", if (keepsDepth) 10 else 8, b.bitDepth)
        assertEquals("$name size", a.width to a.height, b.width to b.height)
        assertEquals("$name rotation", a.rotation, b.rotation)
        assertEquals("$name pixel shape", a.pixelAspect, b.pixelAspect, 0.001)
        assertEquals("$name transfer", a.transfer, b.transfer)
        assertTrue("$name audio is AAC", b.audio.all { it.codec == "aac" })
    }

    @Test
    fun exactTrimKeepsExactlyTheChosenFrames() = forEachClip { source, name ->
        val n = source.index.count
        val range = n / 3 + 1..n * 2 / 3 + 2
        Clips.export(Edit.exactTrim(source, range), Container.defaultFor(source.info)).use { out ->
            assertEquals("$name frame count", range.count(), out.index.count)
            checkFormat(name, source, out)
            assertEquals("$name audio tracks", source.info.audio.size, out.info.audio.size)
            sameTimes(name, source, range.first, out, 0, range.count())
            val length = (source.index.endUs(range.last) - source.index.startUs(range.first)) / 1e6
            assertEquals("$name length", length, (out.index.endUs(out.index.lastFrame) - out.index.startUs(0)) / 1e6, 0.002)
            var sync = 0.0
            if (source.info.rotation == 0) {
                val codes = source.codes(range)
                assertEquals("$name frames", codes, out.codes(0..out.index.lastFrame))
                for (t in out.info.audio.indices) {
                    val beeps = out.beeps(t)
                    assertTrue("$name track $t is silent", beeps.isNotEmpty())
                    sync = maxOf(sync, syncError(beeps, codes[0] / fps(name)))
                }
            }
            assertTrue("$name sound is off by $sync s", sync < 0.05)
            val error = checkPictures(name, source, range.first, out, 0, range.count())
            // These store every picture on its own. Encoders have no use for as many bits.
            val enough = if (source.info.codec in listOf("mjpeg", "prores", "dnxhd")) 4_000_000.0 else source.info.videoBitrate * 0.98
            assertTrue("$name bitrate ${source.info.videoBitrate} -> ${out.info.videoBitrate}", out.info.videoBitrate >= enough)
            notes += "$name: sync ${"%.1f".format(sync * 1000)} ms, picture error ${"%.2f".format(error)}, " +
                "${source.info.videoBitrate / 1000} -> ${out.info.videoBitrate / 1000} kbit/s"
        }
    }

    @Test
    fun trimToOneFrame() {
        Clips.open("h264_bf.mp4").use { source ->
            Clips.export(Edit.exactTrim(source, 37..37), Container.Mp4).use { out ->
                assertEquals(source.codes(37..37), out.codes(0..out.index.lastFrame))
            }
        }
    }

    @Test
    fun lossesAreAnnounced() {
        fun warnings(name: String) = Clips.open(name).use { Exporter.reencodeWarnings(Edit.exactTrim(it, 0..9), Container.Mp4) }
        println("HEVC encoder takes 10 bits: $encodesTenBit")
        val hdr = warnings("hdr10.mp4")
        if (encodesTenBit) assertEquals(emptyList<String>(), hdr)
        else assertTrue("$hdr", hdr.size == 1 && "can only keep 8 bits" in hdr[0])
        assertEquals(emptyList<String>(), warnings("h264_bf.mp4"))
    }

    @Test
    fun cancelStopsTheExport() {
        Clips.open("h264_bf.mp4").use { source ->
            assertThrows(CancellationException::class.java) {
                Clips.export(Edit.exactTrim(source, 0..99), Container.Mp4) { it < 0.3 }
            }
        }
    }

    /** Inserts a square 30 fps clip with 44.1 kHz mono sound into every other clip. */
    @Test
    fun insertStartsOnTheChosenFrame() = forEachClip { source, name ->
        Clips.open("insert.mp4").use { clip ->
            val n = source.index.count
            val k = clip.index.count
            val readable = source.info.rotation == 0
            val all = if (readable) source.codes(0 until n) else emptyList()
            // Half-way between two beeps, so that the clip's own beep can be told apart.
            val at = if (readable) (n / 3 until n).first { all[it] % fps(name).toInt() in 12..20 } else 64
            Clips.export(Edit.insert(source, clip, at), Container.defaultFor(source.info)).use { out ->
                assertEquals("$name frame count", n + k, out.index.count)
                checkFormat(name, source, out)
                assertEquals("$name audio tracks", maxOf(1, source.info.audio.size), out.info.audio.size)
                sameTimes("$name before", source, 0, out, 0, at)
                sameTimes("$name clip", clip, 0, out, at, k)
                sameTimes("$name after", source, at, out, at + k, n - at)
                fun VideoSource.length() = (index.endUs(index.lastFrame) - index.startUs(0)) / 1e6
                assertEquals("$name length", source.length() + clip.length(), out.length(), 0.002)
                if (readable) {
                    assertEquals("$name before", all.take(at), out.codes(0 until at))
                    assertEquals("$name after", all.drop(at), out.codes(at + k until n + k))
                }
                val shown = StillDecoder(out).use { d -> (at until at + k).map { d.render(it, 640).square().barcode() } }
                assertEquals("$name clip", clip.codes(0 until k), shown)
                val error = checkPictures(name, source, 0, out, 0, at)
                checkPictures(name, source, at, out, at + k, n - at)

                val clipStart = out.seconds(at)
                val clipEnd = out.seconds(at + k)
                var sync = 0.0
                for (t in out.info.audio.indices) {
                    val beeps = out.beeps(t)
                    for (second in 0..1) {
                        sync = maxOf(sync, beeps.minOf { abs(it - clipStart - second) })
                    }
                    if (readable && source.info.audio.isNotEmpty()) {
                        val after = beeps.filter { it > clipEnd }.map { it - clipEnd }
                        assertTrue("$name track $t is silent after the clip", after.isNotEmpty())
                        sync = maxOf(sync, syncError(beeps.filter { it < clipStart - 0.02 }, all[0] / fps(name)))
                        sync = maxOf(sync, syncError(after, all[at] / fps(name)))
                    }
                }
                assertTrue("$name sound is off by $sync s", sync < 0.05)
                notes += "$name: insert sync ${"%.1f".format(sync * 1000)} ms, picture error ${"%.2f".format(error)}"
            }
        }
    }

    /** The clip fitted into this frame is square, so it fills the shorter side. */
    private fun Bitmap.square(): Bitmap {
        val side = minOf(width, height)
        return Bitmap.createBitmap(this, (width - side) / 2, (height - side) / 2, side, side)
    }

    @Test
    fun clipWithoutSoundIsSilent() {
        Clips.open("h264_bf.mp4").use { source ->
            Clips.open("noaudio.mp4").use { clip ->
                Clips.export(Edit.insert(source, clip, 65), Container.Mp4).use { out ->
                    val from = out.seconds(65) + 0.05
                    val to = out.seconds(65 + clip.index.count) - 0.05
                    val beeps = out.beeps(0)
                    assertEquals(emptyList<Double>(), beeps.filter { it in from..to })
                    assertTrue(beeps.any { it > to })
                }
            }
        }
    }

    @Test
    fun insertAtBothEnds() {
        Clips.open("h264_bf.mp4").use { source ->
            Clips.open("insert.mp4").use { clip ->
                val n = source.index.count
                for (at in listOf(0, n)) Clips.export(Edit.insert(source, clip, at), Container.Mkv).use { out ->
                    assertEquals(n + clip.index.count, out.index.count)
                    checkFormat("at $at", source, out)
                    val from = if (at == 0) clip.index.count else 0
                    assertEquals(source.codes(0 until n), out.codes(from until from + n))
                }
            }
        }
    }
}
