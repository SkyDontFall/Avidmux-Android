// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.captions

import app.reelseam.addon.AddOn
import app.reelseam.addon.AddOnException
import app.reelseam.addon.AddOnJob
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import kotlin.math.abs
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** The real engine with its real model, on the desktop, in a recording whose words and times are known. */
class SpeechTest {
    private val models = File(System.getProperty("models")!!)
    private val recording = File(models, "../whisper.cpp-1.9.6/samples/jfk.wav")

    private class Said(val from: Int, val to: Int, val text: String)

    private class Job(private val cancelAt: Float = 2f) : AddOnJob {
        override var isCancelled = false
        private var action = {}
        val steps = mutableListOf<Float>()
        override fun onCancel(action: () -> Unit) { this.action = action }
        override fun progress(done: Float) {
            steps += done
            if (done >= cancelAt) cancel()
        }
        fun cancel() { isCancelled = true; action() }
    }

    @Before
    fun hasEngine() {
        val there = File(System.getProperty("host")!!).listFiles().orEmpty().any { "reelseam_captions" in it.name } && recording.exists()
        if (System.getProperty("requireHostTests").toBoolean()) assertTrue("Run captions/get.py and captions/src/hostTest/run.sh first", there)
        assumeTrue(there)
    }

    /** 16-bit samples, one channel, 16 kHz, after a header of 44 bytes or more. */
    private val speech by lazy {
        val all = recording.readBytes()
        val data = (12..<200).first { String(all, it, 4, Charsets.US_ASCII) == "data" }
        all.copyOfRange(data + 8, all.size - all.size % 2)
    }

    private fun silence(seconds: Double) = ByteArray(2 * (seconds * AddOn.CAPTIONS_RATE).toInt())

    private fun <T> speech(use: (Speech) -> T): T {
        fun <T> with(name: String, use: (ModelPlace) -> T): T = HostFile(File(models, name)).use { use(ModelPlace(it.fd, 0, it.length)) }
        return with("speech.bin") { s -> with("voice.bin") { v -> Speech(s, v, 4).use(use) } }
    }

    private fun write(sound: ByteArray, language: String? = null, job: Job = Job(), input: InputStream = ByteArrayInputStream(sound)): Pair<List<List<Said>>, JSONObject> = speech {
        val out = ByteArrayOutputStream()
        val request = JSONObject().put(AddOn.SAMPLES, sound.size / 2).put(AddOn.LANGUAGE, language)
        val result = it.run(request, input, out, job)
        out.toString(Charsets.UTF_8.name()).lines().filter(String::isNotEmpty).map { line ->
            val words = JSONObject(line).getJSONArray("words")
            List(words.length()) { n -> words.getJSONArray(n).run { Said(getInt(0), getInt(1), getString(2)) } }
        } to result
    }

    private fun List<List<Said>>.words() = flatten().map { it.text.lowercase().filter { c -> c.isLetter() } }

    private val kennedy = "and so my fellow americans ask not what your country can do for you ask what you can do for your country".split(" ")

    @Test
    fun wordsAndTimesAreRight() {
        val job = Job()
        // Far enough apart for two windows, and the second one after a long silence.
        val (phrases, result) = write(silence(5.0) + speech + silence(40.0) + speech + silence(3.0), job = job)
        assertEquals(kennedy + kennedy, phrases.words())
        assertEquals("en", result.getString(AddOn.LANGUAGE))
        val all = phrases.flatten()
        assertTrue(all.all { it.from <= it.to } && all.zipWithNext().all { (a, b) -> a.from <= b.from })
        // Heard and seen in the recording: these words begin after a pause.
        val length = speech.size / 2 * 1000 / AddOn.CAPTIONS_RATE
        for ((word, at) in listOf(0 to 300, 5 to 3250, 14 to 8150)) for ((first, begin) in listOf(0 to 5000, kennedy.size to 5000 + length + 40_000)) {
            val off = all[first + word].from - begin - at
            assertTrue("${all[first + word].text}: $off ms off", abs(off) <= 200)
        }
        assertEquals(1f, job.steps.last(), 0.001f)
        assertEquals(job.steps.sorted(), job.steps)
    }

    @Test
    fun silenceHasNoWords() {
        val (phrases, result) = write(silence(70.0))
        assertEquals(emptyList<String>(), phrases.words())
        assertFalse(result.has(AddOn.LANGUAGE))
        assertEquals(emptyList<String>(), write(ByteArray(0)).first.words())
    }

    @Test
    fun theLanguageCanBeGiven() = assertEquals(kennedy, write(speech, "en").first.words())

    @Test
    fun cancelling() {
        val job = Job(cancelAt = 0.1f)
        assertTrue(write(speech + silence(30.0) + speech, job = job).first.words().size < 2 * kennedy.size)
        assertTrue(job.steps.last() < 1)
    }

    @Test
    fun soundThatEndsTooEarlyIsNoResult() {
        try {
            write(speech, input = ByteArrayInputStream(speech, 0, speech.size / 2))
            fail("no problem")
        } catch (e: AddOnException) {
            assertEquals(AddOn.Problem.Request, e.problem)
        }
    }

    @Test
    fun anUnknownLanguage() {
        try {
            write(speech, "xx")
            fail("no problem")
        } catch (e: EngineException) {
            assertEquals("This language is not supported.", e.message)
        }
    }
}
