// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertTrue

/** Test clips made by testclips/make.py and pushed by testclips/push.sh. */
object Clips {
    private val dir: File = InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir("clips")!!

    fun all(): List<File> = dir.listFiles()!!.filter { it.isFile }.sortedBy { it.name }.also {
        assertTrue("No clips in $dir. Run testclips/make.py and testclips/push.sh", it.size >= 55)
    }

    /** Those without a barcode, from FFmpeg's public test files. */
    fun samples(): List<File> = File(dir, "samples").listFiles()!!.sortedBy { it.name }

    /** The image sequences by name. */
    fun images(): Map<String, List<File>> = File(dir, "images").listFiles()!!.sorted().associate { it.name to it.listFiles()!!.sorted() }

    fun file(name: String) = File(dir, name)
    fun open(name: String): VideoSource = open(file(name))
    fun openSound(name: String): SoundSource = openSound(file(name))
    fun openSound(file: File): SoundSource =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { SoundSource.open(it) }
    fun open(file: File): VideoSource =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { VideoSource.open(it) }

    /** Exports to a temporary file and opens the result. */
    fun export(edit: Edit, container: Container, progress: Progress? = null): VideoSource {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file = File.createTempFile("out", "." + container.extension, cache)
        try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE)
                .use { Exporter.export(edit, container, it, progress) }
            return open(file)
        } finally {
            file.delete() // an opened source keeps its own descriptor
        }
    }
}

/** The numbers drawn on these frames, decoded in order. */
fun VideoSource.codes(frames: IntRange): List<Int> =
    StillDecoder(this).use { d -> frames.map { d.render(it, 640).barcode() } }

/** Reads the frame number drawn along the bottom of an unrotated frame. */
fun Bitmap.barcode(): Int {
    val bar = width / 16
    val y = height - height / 16
    return (0 until 12).sumOf { k -> if (Color.green(getPixel((k + 2) * bar + bar / 2, y)) > 128) 1 shl k else 0 }
}
