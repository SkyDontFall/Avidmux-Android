// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaRecorder
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

private const val RATE = 48000
private const val HEADER = 44

/** The phone gives no more sound from the microphone. */
class MicrophoneException : IOException()

/** Records the microphone into a WAV file, on a thread of its own, from [start] to [stop]. */
class VoiceRecorder private constructor(private val record: AudioRecord, val file: File) {
    @Volatile private var running = true

    /** When the first sample was taken, on the clock of [System.nanoTime], or null as long as that is not known. */
    @Volatile var firstSampleNanos: Long? = null
        private set

    /** What ended the recording early: a full storage, for example, or [MicrophoneException]. Set at once. */
    @Volatile var problem: IOException? = null
        private set

    private val started = System.nanoTime()

    private val writer = thread(name = "voice") {
        try {
            RandomAccessFile(file, "rw").use(::write)
        } catch (e: IOException) {
            problem = e
        }
    }

    private fun write(out: RandomAccessFile) {
        out.setLength(0)
        out.seek(HEADER.toLong())
        val block = ByteArray(RATE / 10 * 2)
        val time = AudioTimestamp()
        var data = 0
        try {
            while (running) {
                val count = record.read(block, 0, block.size)
                if (count < 0) {
                    // Stopping can end a read as well.
                    if (running) problem = MicrophoneException()
                    break
                }
                out.write(block, 0, count)
                data += count
                // The phone says when a sample entered the microphone, so that its delay does not count.
                if (firstSampleNanos == null && record.getTimestamp(time, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS)
                    firstSampleNanos = time.nanoTime - time.framePosition * 1_000_000_000 / RATE
            }
        } catch (e: IOException) {
            problem = e
            // Without what was written of the last block, there is room for the header again.
            out.setLength((HEADER + data).toLong())
        }
        out.seek(0)
        out.write(header(data))
    }

    /** Ends the file. False if nothing was recorded, and then there is no file. */
    fun stop(): Boolean {
        running = false
        writer.join()
        record.release()
        if (firstSampleNanos == null) firstSampleNanos = started
        return (file.length() > HEADER).also { if (!it) file.delete() }
    }

    private fun header(data: Int): ByteArray = ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()).putInt(HEADER - 8 + data).put("WAVEfmt ".toByteArray())
        // PCM, one channel, two bytes a sample.
        putInt(16).putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
        put("data".toByteArray()).putInt(data)
    }.array()

    companion object {
        /** Null if the microphone cannot be opened. The caller has the permission. */
        @SuppressLint("MissingPermission")
        fun start(file: File): VoiceRecorder? {
            val size = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(RATE)
            val record = try {
                AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size * 2)
            } catch (_: IllegalArgumentException) {
                return null
            } catch (_: SecurityException) {
                return null
            }
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                return null
            }
            record.startRecording()
            file.parentFile?.mkdirs()
            return VoiceRecorder(record, file)
        }
    }
}
