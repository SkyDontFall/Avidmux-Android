// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.graphics.BitmapFactory
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GrabTest {
    private class Png(val bytes: ByteArray) {
        private val header = ByteBuffer.wrap(bytes)
        val width = header.getInt(16)
        val height = header.getInt(20)
        val bitDepth = bytes[24].toInt()

        fun chunk(type: String): ByteArray? {
            var at = 8
            while (at + 12 <= bytes.size) {
                val size = header.getInt(at)
                if (String(bytes, at + 4, 4, Charsets.US_ASCII) == type) return bytes.copyOfRange(at + 8, at + 8 + size)
                at += 12 + size
            }
            return null
        }
    }

    private fun StillDecoder.grab(frame: Int): Png {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file = File.createTempFile("grab", ".png", cache)
        try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE).use { savePng(frame, it) }
            return Png(file.readBytes())
        } finally {
            file.delete()
        }
    }

    /** The saved picture is the asked-for frame, at the video's size and bit depth. */
    @Test
    fun savesTheRequestedFrame() {
        val problems = CopyOnWriteArrayList<String>()
        Clips.all().filter { it.name != "rot90.mp4" }.parallelStream().forEach { file ->
            Clips.open(file).use { source ->
                val last = source.index.lastFrame
                StillDecoder(source).use { decoder ->
                    for (n in listOf(last / 2 + 1, last, 0)) {
                        val png = decoder.grab(n)
                        val picture = BitmapFactory.decodeByteArray(png.bytes, 0, png.bytes.size)
                        val shown = picture.barcode()
                        val wanted = source.codes(n..n).single()
                        val depth = if (source.info.bitDepth > 8) 16 else 8
                        if (shown != wanted) problems += "${file.name} frame $n: shows $shown, not $wanted"
                        if (png.width != source.info.width || png.height != source.info.height) problems += "${file.name}: size"
                        if (png.bitDepth != depth) problems += "${file.name}: ${png.bitDepth} bits, not $depth"
                    }
                }
            }
        }
        assertEquals(emptyList<String>(), problems.toList())
    }

    @Test
    fun jpegShowsTheRequestedFrame() = checkClips(listOf("h264_bf.mp4", "hdr10.mkv", "xvid.avi", "fullrange709.mp4")) { source, name ->
        val file = File.createTempFile("grab", ".jpg", InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
        try {
            StillDecoder(source).use { decoder ->
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE).use { decoder.saveJpeg(77, it) }
            }
            val bytes = file.readBytes()
            assertEquals("$name is a JPEG", listOf(0xFF, 0xD8), bytes.take(2).map { it.toInt() and 0xFF })
            val picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            assertEquals("$name size", source.info.width to source.info.height, picture.width to picture.height)
            assertEquals("$name frame", source.codes(77..77).single(), picture.barcode())
        } finally {
            file.delete()
        }
    }

    @Test
    fun rotationIsApplied() {
        Clips.open("rot90.mp4").use { source ->
            val png = StillDecoder(source).use { it.grab(10) }
            assertEquals(360 to 640, png.width to png.height)
        }
    }

    @Test
    fun hdrPicturesCarryTheirColorInformation() {
        Clips.open("hdr10.mkv").use { source ->
            val png = StillDecoder(source).use { it.grab(10) }
            // BT.2020 primaries, PQ transfer, RGB, full range
            assertEquals(listOf<Byte>(9, 16, 0, 1), png.chunk("cICP")?.toList())
            assertTrue("cLLI", png.chunk("cLLI") != null)
        }
    }
}
