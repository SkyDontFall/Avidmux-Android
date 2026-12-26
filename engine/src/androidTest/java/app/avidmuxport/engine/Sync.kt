// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import java.io.DataInputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/** The file types that every test goes through. [OutputsTest] and the desktop's output_test, join_test and pair_test have the others. */
val USUAL = listOf(Container.Mp4, Container.Mkv)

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

const val RATE = 48000

/** A track mixed to mono, from the first frame to the end of the last one. */
fun VideoSource.sound(track: Int, rate: Int = RATE): FloatArray = Native.readAudio(handle, track, rate)

/** When beeps start, in seconds. */
fun beepsIn(samples: FloatArray, rate: Int): List<Double> {
    val beeps = mutableListOf<Double>()
    var lastLoud = -rate
    samples.forEachIndexed { i, v ->
        if (abs(v) > 0.1f) {
            if (i - lastLoud > rate * 6 / 100) beeps += i.toDouble() / rate
            lastLoud = i
        }
    }
    return beeps
}

/**
 * Every second of a video's content beeps. Compares the beeps [found] with where the edit puts them, moved by [shift]
 * seconds, and returns the largest error in seconds. Fails if one is missing, or is there that should not be. Near cuts,
 * where a beep may be cut, nothing is compared.
 */
fun checkBeeps(
    name: String, segments: List<Segment>, found: List<Double>, limit: Double, shift: Double = 0.0, heard: (Segment) -> Boolean = { true },
): Double {
    val expected = mutableListOf<Double>()
    val cuts = mutableListOf(0.0)
    for (s in segments) {
        val index = s.source.index
        fun seconds(us: Long) = (us - index.startUs(0)) / 1e6
        val from = seconds(index.startUs(s.frames.first)) - shift
        val length = s.durationUs / 1e6
        var beep = ceil(from - 1e-6)
        while (beep < from + length - 1e-6) {
            // Before and after the video there is no sound.
            if (heard(s) && beep > -0.01 && beep < seconds(index.endUs(index.lastFrame)) - 0.01) expected += cuts.last() + beep - from
            beep++
        }
        cuts += cuts.last() + length
    }
    fun nearCut(t: Double, before: Double) = cuts.any { t > it - before && t < it + 0.15 }
    var worst = 0.0
    var checked = 0
    for (want in expected) {
        if (nearCut(want, 0.15)) continue
        val error = found.minOfOrNull { abs(it - want) } ?: 9.0
        assertTrue("$name: the beep due at $want s is off by ${error * 1000} ms", error < limit)
        worst = maxOf(worst, error)
        checked++
    }
    for (f in found) assertTrue("$name: there is a beep at $f s", nearCut(f, 0.06) || expected.any { abs(it - f) < limit })
    assertTrue("$name: no beep was checked", checked > 0)
    return worst
}

/**
 * How far sound and picture are apart at worst, in seconds. A beep belongs to a whole second of content,
 * and the number on the frame on screen says which content is being shown. [starts] are the first frames
 * of segments: a cut inside a beep makes the rest of it look like a beep of its own.
 */
fun VideoSource.syncError(track: Int, codes: List<Int>, starts: List<Int>, fps: Double = 25.0): Double {
    val beeps = beepsIn(sound(track), RATE)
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
