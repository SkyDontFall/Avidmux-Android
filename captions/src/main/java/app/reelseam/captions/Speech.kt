// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.captions

import app.reelseam.addon.AddOn
import app.reelseam.addon.AddOnException
import app.reelseam.addon.AddOnJob
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.json.JSONObject

/** Where a model is: [length] bytes from [from] on in the file with the descriptor [fd]. */
class ModelPlace(val fd: Int, val from: Long, val length: Long)

/** Writes down what is said, as [AddOn.CAPTIONS] describes it. */
class Speech(speech: ModelPlace, voice: ModelPlace, threads: Int) : Closeable {
    private var handle = Native.open(speech.fd, speech.from, speech.length, voice.fd, voice.from, voice.length, threads)

    fun run(request: JSONObject, input: InputStream, output: OutputStream, job: AddOnJob): JSONObject {
        val total = request.getLong(AddOn.SAMPLES)
        val result = JSONObject()
        var had = 0L
        val bytes = ByteArray(2 * AddOn.CAPTIONS_RATE)
        job.onCancel(::cancel)
        Native.run(handle, request.optString(AddOn.LANGUAGE), object : Native.Job {
            override fun read(to: ShortArray, most: Int): Int {
                val got = input.readNBytesUpTo(bytes, 2 * minOf(most, AddOn.CAPTIONS_RATE)) / 2
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(to, 0, got)
                had += got
                // ReelSeam ended, or could not read its files.
                if (got == 0 && had != total) throw AddOnException(AddOn.Problem.Request, "The sound ended too early.")
                return got
            }

            override fun phrase(line: ByteArray) = output.write(line)
            override fun language(name: String) { result.put(AddOn.LANGUAGE, name) }
            override fun done(samples: Long) = job.progress(samples.toFloat() / total.coerceAtLeast(1))
        })
        return result
    }

    /** Fills it as far as the stream goes. */
    private fun InputStream.readNBytesUpTo(to: ByteArray, most: Int): Int {
        var at = 0
        while (at < most) {
            val got = read(to, at, most - at)
            if (got < 0) break
            at += got
        }
        return at
    }

    /** Ends [run] soon, from any thread. */
    @Synchronized
    private fun cancel() {
        if (handle != 0L) Native.cancel(handle)
    }

    @Synchronized
    override fun close() {
        Native.close(handle)
        handle = 0
    }
}
