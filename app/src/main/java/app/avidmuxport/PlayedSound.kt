// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.wav.WavExtractor
import app.avidmuxport.engine.Edit
import app.avidmuxport.engine.EngineException
import app.avidmuxport.engine.SoundReader
import app.avidmuxport.engine.SoundTrack
import app.avidmuxport.engine.sourceTrack
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The engine could not make the sound. */
class SoundException(message: String, cause: Throwable) : IOException(message, cause)

/** An audio track of an edit for ExoPlayer, which reads the engine's samples as if they were WAV files. */
@OptIn(UnstableApi::class)
class PlayedSound(private val edit: Edit, private val track: SoundTrack) {
    private val format = SoundReader.formatOf(track, track.sourceTrack(edit.main, edit.segments))

    /** The part of the edit from [startUs] on, after [delayUs] of silence. If that is negative, so much is left out. */
    fun part(startUs: Long, durationUs: Long, delayUs: Long): MediaSource {
        fun samples(us: Long) = Math.floorDiv(us * format.rate + 500_000, 1_000_000L)
        val first = samples(startUs)
        val count = samples(startUs + durationUs) - first
        val delay = samples(delayUs)
        val item = MediaItem.fromUri(Uri.parse("sound://edit"))
        return ProgressiveMediaSource.Factory(
            { SoundData({ SoundReader(edit, track) }, format.rate, format.channels, first, count, delay) },
            ExtractorsFactory { arrayOf(WavExtractor()) },
        ).createMediaSource(item)
    }
}

/** A WAV file that does not exist: [delay] silent samples, then [count] samples of the edit from [first] on. */
@OptIn(UnstableApi::class)
class SoundData(
    private val open: () -> SoundReader, private val rate: Int, private val channels: Int,
    private val first: Long, private val count: Long, private val delay: Long,
) : BaseDataSource(/* isNetwork = */ false) {
    private val frameSize = 2 * channels
    private val total = (delay + count).coerceAtLeast(0)
    private val header = wavHeader(rate, channels, total)
    private val size = header.size + total * frameSize

    private var reader: SoundReader? = null
    private var uri: Uri? = null
    private var position = 0L
    private var end = 0L
    private var opened = false

    private val samples = ShortArray(BLOCK * channels)
    private val block = ByteBuffer.allocate(BLOCK * frameSize).order(ByteOrder.LITTLE_ENDIAN)
    /** Which sample [block] starts with, or -1. */
    private var blockAt = -1L

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        uri = dataSpec.uri
        position = dataSpec.position
        end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) size else minOf(size, position + dataSpec.length)
        opened = true
        transferStarted(dataSpec)
        return (end - position).coerceAtLeast(0)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (position >= end) return C.RESULT_END_OF_INPUT
        var n = minOf(length.toLong(), end - position).toInt()
        if (position < header.size) {
            n = minOf(n, header.size - position.toInt())
            header.copyInto(buffer, offset, position.toInt(), position.toInt() + n)
        } else {
            val at = position - header.size
            val sample = at / frameSize
            val start = sample / BLOCK * BLOCK
            if (start != blockAt) fill(start)
            val inBlock = (at - start * frameSize).toInt()
            n = minOf(n, BLOCK * frameSize - inBlock)
            block.array().copyInto(buffer, offset, inBlock, inBlock + n)
        }
        position += n
        bytesTransferred(n)
        return n
    }

    private fun fill(start: Long) = try {
        val silent = (delay - start).coerceIn(0, BLOCK.toLong()).toInt()
        samples.fill(0)
        if (silent < BLOCK) {
            val r = reader ?: open().also { reader = it }
            if (silent == 0) r.read(first + start - delay, samples, BLOCK)
            else {
                val rest = ShortArray((BLOCK - silent) * channels)
                r.read(first, rest, BLOCK - silent)
                rest.copyInto(samples, silent * channels)
            }
        }
        block.asShortBuffer().put(samples)
        blockAt = start
    } catch (e: EngineException) {
        throw SoundException(e.message!!, e)
    } catch (e: IllegalStateException) {
        // The edit has changed and closed the file; the player is about to let go of this too.
        throw SoundException("The sound is closed.", e)
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        reader?.close()
        reader = null
        blockAt = -1
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    companion object {
        /** Samples per channel made at a time. */
        const val BLOCK = 4096

        /** With 64-bit lengths where the usual 32 bits do not suffice (RF64). */
        fun wavHeader(rate: Int, channels: Int, samples: Long): ByteArray {
            val data = samples * channels * 2
            val large = data > 0xFFFFFFFFL - 100
            return ByteBuffer.allocate(if (large) 80 else 44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put((if (large) "RF64" else "RIFF").toByteArray()).putInt(if (large) -1 else (data + 36).toInt()).put("WAVE".toByteArray())
                if (large) put("ds64".toByteArray()).putInt(28).putLong(data + 72).putLong(data).putLong(samples).putInt(0)
                put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(channels.toShort()).putInt(rate).putInt(rate * channels * 2)
                putShort((channels * 2).toShort()).putShort(16)
                put("data".toByteArray()).putInt(if (large) -1 else data.toInt())
            }.array()
        }
    }
}
