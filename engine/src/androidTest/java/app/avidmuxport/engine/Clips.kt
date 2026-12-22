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
        assertTrue("No clips in $dir. Run testclips/make.py and testclips/push.sh", it.size >= 48)
    }

    fun open(name: String): VideoSource = open(File(dir, name))
    fun open(file: File): VideoSource =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { VideoSource.open(it) }
}

/** Reads the frame number drawn along the bottom of an unrotated frame. */
fun Bitmap.barcode(): Int {
    val bar = width / 16
    val y = height - height / 16
    return (0 until 12).sumOf { k -> if (Color.green(getPixel((k + 2) * bar + bar / 2, y)) > 128) 1 shl k else 0 }
}
