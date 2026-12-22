// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import java.io.DataInputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.math.roundToLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/** Exports to a temporary file, gives the opened result and the file to [check], and deletes it. */
fun exported(edit: Edit, container: Container, check: (VideoSource, File) -> Unit) {
    val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
    val file = File.createTempFile("out", "." + container.extension, cache)
    try {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE).use { Exporter.export(edit, container, it) }
        Clips.open(file).use { check(it, file) }
    } finally {
        file.delete()
    }
}

/** The order of the top-level boxes in an MP4 file. */
fun boxes(file: File): List<String> = DataInputStream(file.inputStream()).use { input ->
    var at = 0L
    buildList {
        while (at + 8 <= file.length()) {
            var size = input.readInt().toLong() and 0xFFFFFFFFL
            add(String(ByteArray(4).also(input::readFully), Charsets.US_ASCII))
            var read = 8L
            if (size == 1L) size = input.readLong().also { read += 8 }
            if (size < read) break
            var left = size - read
            while (left > 0) left -= input.skip(left).also { check(it > 0) }
            at += size
        }
    }
}

/**
 * How far sound and picture are apart at worst, in seconds. A beep belongs to a whole second of content,
 * and the number on the frame on screen says which content is being shown. [starts] are the first frames
 * of segments: a cut inside a beep makes the rest of it look like a beep of its own.
 */
fun VideoSource.syncError(track: Int, codes: List<Int>, starts: List<Int>, fps: Double = 25.0): Double {
    val rate = 48000
    val beeps = mutableListOf<Double>()
    var lastLoud = -rate
    Native.readAudio(handle, track, rate).forEachIndexed { i, v ->
        if (abs(v) > 0.1f) {
            if (i - lastLoud > rate * 6 / 100) beeps += i.toDouble() / rate
            lastLoud = i
        }
    }
    val errors = beeps.filter { b -> starts.none { abs(index.startUs(it) / 1e6 - b) < 0.06 } }.map { b ->
        val frame = index.frameAt((b * 1e6).toLong() + 500)
        val content = codes[frame] / fps + b - index.startUs(frame) / 1e6
        abs(content - content.roundToLong())
    }
    assertTrue("only ${errors.size} beeps", errors.size >= 8)
    return errors.max()
}

/** Runs [check] on these clips at once and reports every problem, not only the first. */
fun checkClips(names: List<String>, check: (VideoSource, String) -> Unit) {
    val problems = CopyOnWriteArrayList<String>()
    names.parallelStream().forEach { name ->
        try {
            Clips.open(name).use { check(it, name) }
        } catch (e: Throwable) {
            problems += "$name: ${e.message}"
        }
    }
    assertEquals(emptyList<String>(), problems.toList())
}
