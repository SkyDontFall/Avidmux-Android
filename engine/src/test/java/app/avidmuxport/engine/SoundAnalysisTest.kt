// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

private const val RATE = 8000

class SoundAnalysisTest {
    private fun noise(seconds: Double, level: Float, seed: Int) =
        Random(seed).let { r -> FloatArray((seconds * RATE).toInt()) { level * (2 * r.nextFloat() - 1) } }

    /** Bursts of noise of random length, loudness and distance: something that happens only once. */
    private fun event(seconds: Double, seed: Int): FloatArray {
        val random = Random(seed)
        val sound = noise(seconds, 0.001f, seed + 1)
        var at = 0
        while (at < sound.size) {
            val length = random.nextInt(RATE / 20, RATE / 3)
            val level = 0.05f + 0.6f * random.nextFloat()
            for (i in at until minOf(sound.size, at + length)) sound[i] += level * (2 * random.nextFloat() - 1)
            at += length + random.nextInt(RATE / 20, RATE / 2)
        }
        return sound
    }

    /** What a second recorder hears from [offset] on, its clock off by [drift] parts per million, weaker and with noise. */
    private fun recorded(event: FloatArray, offset: Double, seconds: Double, drift: Double = 0.0, hiss: Float = 0f): FloatArray {
        val random = Random(9)
        return FloatArray((seconds * RATE).toInt()) { i ->
            val at = offset * RATE + i * (1 + drift / 1e6)
            val heard = if (at >= 0 && at < event.size - 1) event[at.toInt()] else 0f
            0.4f * heard + hiss * (2 * random.nextFloat() - 1)
        }
    }

    @Test
    fun linesUpTwoRecordings() {
        val event = event(120.0, 1)
        val found = lineUp(event, recorded(event, 12.3456, 80.0), RATE)
        assertNotNull(found)
        assertEquals(12.3456, found!!.offset, 0.005)
        assertEquals(0.0, found.drift, 30.0)
        assertTrue("$found", found.sure > 0.8)
    }

    @Test
    fun linesUpWithNoiseAndAnEarlierStart() {
        val event = event(120.0, 2)
        val found = lineUp(event, recorded(event, -7.5, 90.0, hiss = 0.03f), RATE)
        assertNotNull(found)
        assertEquals(-7.5, found!!.offset, 0.01)
        assertTrue("$found", found.sure > 0.5)
    }

    @Test
    fun findsTheDrift() {
        val event = event(620.0, 3)
        val found = lineUp(event, recorded(event, 4.0, 600.0, drift = 200.0, hiss = 0.01f), RATE)
        assertNotNull(found)
        assertEquals(4.0, found!!.offset, 0.01)
        assertEquals(200.0, found.drift, 20.0)
    }

    @Test
    fun noMatchGivesNothing() {
        assertNull(lineUp(event(90.0, 4), event(60.0, 5), RATE))
        assertNull(lineUp(event(90.0, 4), noise(60.0, 0.3f, 6), RATE))
        assertNull(lineUp(event(90.0, 4), FloatArray(60 * RATE), RATE))
        assertNull(lineUp(event(90.0, 4), FloatArray(100), RATE))
        // Clicks that repeat fit in many places, so none of them is taken.
        val clicks = clicks(120.0, 30.0, 0.0)
        assertNull(lineUp(clicks, clicks.copyOfRange(5 * RATE, 25 * RATE), RATE))
    }

    private fun clicks(bpm: Double, seconds: Double, first: Double): FloatArray {
        val sound = noise(seconds, 0.002f, 7)
        val random = Random(8)
        var at = first
        while (at < seconds - 0.05) {
            val from = (at * RATE).toInt()
            for (i in 0 until RATE / 50) sound[from + i] += 0.7f * (2 * random.nextFloat() - 1)
            at += 60 / bpm
        }
        return sound
    }

    @Test
    fun findsTempoAndBeats() {
        for (bpm in listOf(75.0, 120.0, 128.0, 172.0)) {
            val found = findBeats(clicks(bpm, 40.0, 0.31), RATE)
            assertNotNull("$bpm", found)
            assertEquals(bpm, found!!.bpm, bpm * 0.005)
            val beat = 60 / bpm
            for (time in found.times) {
                val off = abs((time - 0.31) / beat - Math.round((time - 0.31) / beat)) * beat
                assertTrue("$bpm: beat at $time", off < 0.03)
            }
            assertTrue(abs(found.times.size - 40 / beat) <= 1.5)
        }
    }

    @Test
    fun noBeatInNoiseOrSilence() {
        assertNull(findBeats(noise(30.0, 0.3f, 10), RATE))
        assertNull(findBeats(FloatArray(30 * RATE), RATE))
        assertNull(findBeats(FloatArray(100), RATE))
    }

    /** A buzz at 140 Hz with overtones, loud and soft four times a second, like syllables. */
    private fun voice(sound: FloatArray, from: Double, to: Double, rate: Int = RATE) {
        for (i in (from * rate).toInt() until (to * rate).toInt()) {
            val time = i.toDouble() / rate
            val syllable = 0.55 + 0.45 * sin(2 * PI * 4 * time)
            sound[i] += (0.2 * syllable * (1..6).sumOf { sin(2 * PI * 140 * it * time) / it }).toFloat()
        }
    }

    @Test
    fun findsWhereSomeoneSpeaks() {
        for (rate in listOf(RATE, 48000)) {
            val random = Random(11)
            val sound = FloatArray(12 * rate) { 0.01f * (2 * random.nextFloat() - 1) }
            voice(sound, 2.0, 4.0, rate)
            voice(sound, 7.0, 9.0, rate)
            // A loud rustle is not speech.
            for (i in 10 * rate until 11 * rate) sound[i] += 0.3f * (2 * random.nextFloat() - 1)
            val found = findSpeech(sound, rate)
            assertEquals("$found", 2, found.size)
            for ((span, from) in found.zip(listOf(2.0, 7.0))) {
                assertEquals(from, span.from, 0.2)
                assertEquals(from + 2, span.to, 0.2)
            }
        }
    }

    @Test
    fun noSpeechInNoiseHumOrSilence() {
        assertEquals(emptyList<Speech>(), findSpeech(noise(10.0, 0.3f, 12), RATE))
        assertEquals(emptyList<Speech>(), findSpeech(FloatArray(10 * RATE) { (0.2 * sin(2 * PI * 100 * it / RATE)).toFloat() }, RATE))
        assertEquals(emptyList<Speech>(), findSpeech(FloatArray(10 * RATE), RATE))
        assertEquals(emptyList<Speech>(), findSpeech(FloatArray(10), RATE))
    }
}
