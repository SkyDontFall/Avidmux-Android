// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.graphics.Color
import android.os.ParcelFileDescriptor
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Image sequences on the phone, with its own encoders. images_test looks at more details on the desktop. */
class ImagesTest {
    private fun files(series: String) = Clips.images().getValue(series)

    private fun open(files: List<File>, rate: FrameRate = FrameRate(25, 1), sizeOf: (File) -> Long = { it.length() }) =
        VideoSource.open(ImageFiles(files.map { it.name }, files.map(sizeOf), rate) { ParcelFileDescriptor.open(files[it], ParcelFileDescriptor.MODE_READ_ONLY) })

    @Test
    fun everyKindIsReadAndExported() {
        for ((name, files) in Clips.images()) if (!name.startsWith("mixed")) open(files).use { source ->
            assertEquals(name, 30, source.index.count)
            val all = source.index.run { 0..lastFrame }
            assertEquals(name, all.toList(), source.codes(all))
            assertEquals("$name: a jump", listOf(17, 3, 29, 28, 0), StillDecoder(source).use { d -> listOf(17, 3, 29, 28, 0).map { d.render(it).barcode() } })
            for (container in USUAL) Clips.export(Edit.exactTrim(source, 5..24), container).use { out ->
                assertEquals(name, (5..24).toList(), out.codes(0..19))
                assertEquals(name, 760_000L, out.index.startUs(19) - out.index.startUs(0))
                // Not every phone's encoder takes 10 bits: then the user was told before, and 8 bits are kept.
                val only8 = Exporter.reencodeWarnings(Edit.exactTrim(source, 5..24), container).any { "can only keep 8 bits" in it }
                assertEquals(name, if (name == "png16" && !only8) 10 else 8, out.info.bitDepth)
                // Colors that look the same: green, yellow, blue, magenta, cyan and red, each away from its edges.
                StillDecoder(source).use { a ->
                    StillDecoder(out).use { b ->
                        val before = a.render(5)
                        val after = b.render(0)
                        for ((x, y) in listOf(160 to 36, 268 to 36, 371 to 36, 480 to 36, 588 to 36, 64 to 216)) {
                            val one = before.getPixel(x, y)
                            val two = after.getPixel(x, y)
                            val apart = maxOf(abs(Color.red(one) - Color.red(two)), abs(Color.green(one) - Color.green(two)), abs(Color.blue(one) - Color.blue(two)))
                            assertTrue("$name in ${container.label}: at $x is #%08x, not #%08x".format(two, one), apart <= 16)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun directionsAndSizes() {
        for (name in listOf("mixed_png", "mixed_jpg")) open(files(name)).use { source ->
            StillDecoder(source).use { d ->
                for (i in source.index.run { 0..lastFrame }) d.render(i).let { assertEquals("$name $i", 160 to 120, it.width to it.height) }
                // The last 8 are the first one, stored in each direction that Exif knows.
                for (i in 4..11) assertEquals("$name $i", listOf(Color.RED, Color.GREEN, Color.BLUE, Color.WHITE), d.render(i).let { p ->
                    listOf(40 to 30, 120 to 30, 40 to 90, 120 to 90).map { (x, y) -> nearest(p.getPixel(x, y)) }
                })
            }
        }
    }

    private fun nearest(color: Int): Int {
        fun full(part: Int) = if (part > 127) 255 else 0
        return Color.rgb(full(Color.red(color)), full(Color.green(color)), full(Color.blue(color)))
    }

    @Test
    fun missingAndChangedPicturesAreNamed() {
        val files = files("jpeg").toMutableList()
        files[7] = File(files[7].parentFile, "gone.jpg")
        open(files, FrameRate(30000, 1001)) { if (it.name == "gone.jpg") 1000 else it.length() + if (it == files[9]) 1 else 0 }.use { source ->
            StillDecoder(source).use { d ->
                for ((frame, name) in mapOf(7 to "gone.jpg", 9 to files[9].name)) {
                    val problem = assertThrows(EngineException::class.java) { d.render(frame) }.message!!
                    assertTrue(problem, "Frame $frame " in problem && name in problem)
                    assertEquals(frame + 1, d.render(frame + 1).barcode())
                }
            }
            val problem = assertThrows(EngineException::class.java) { Clips.export(Edit.exactTrim(source, 0..29), Container.Mp4) }.message!!
            assertTrue(problem, "gone.jpg" in problem)
            assertEquals("29.97 a second are exact", 1_001_000L, source.index.endUs(29))
        }
    }

    @Test
    fun picturesJoinAVideo() {
        Clips.open("h264_bf.mp4").use { video ->
            open(files("webp")).use { images ->
                val segments = listOf(Segment(video, 10..19), Segment(images, 0..29), Segment(video, 20..29))
                Clips.export(Edit(video, segments, ExportMode.Reencode), Container.Mp4).use { out ->
                    assertEquals((10..19) + (0..29) + (20..29), out.codes(out.index.run { 0..lastFrame }))
                    assertEquals(1, out.info.audio.size)
                }
                assertTrue(Exporter.joinProblem(segments, Container.Mp4) { "x" }!!.contains("has to be encoded"))
            }
        }
    }
}
