// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.media.AudioFormat
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertTrue

/** The kinds of tracks that Android's own reader finds in a file, such as video/avc. */
fun phoneTracks(file: File): List<String> {
    val extractor = MediaExtractor()
    return try {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { extractor.setDataSource(it.fileDescriptor) }
        List(extractor.trackCount) { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!! }
    } catch (_: IOException) {
        emptyList()  // it does not know this kind of file
    } finally {
        extractor.release()
    }
}

/** The number that is drawn on a decoded picture, see [barcode], after the pixels were turned clockwise by [turned] degrees. */
private fun Image.barcode(turned: Int = 0): Int {
    val plane = planes[0]
    val wide = plane.pixelStride - 1  // of two bytes, the upper one comes second
    val width = if (turned % 180 == 0) cropRect.width() else cropRect.height()
    val height = if (turned % 180 == 0) cropRect.height() else cropRect.width()
    val v = height - height / 16
    return (0 until 12).sumOf { k ->
        val u = (k + 2) * (width / 16) + width / 32
        val (left, top) = when (turned) {
            0 -> u to v
            90 -> height - 1 - v to u
            180 -> width - 1 - u to height - 1 - v
            else -> v to width - 1 - u
        }
        val x = cropRect.left + left
        val y = cropRect.top + top
        if (plane.buffer.get(y * plane.rowStride + x * plane.pixelStride + wide).toInt() and 0xFF > 128) 1 shl k else 0
    }
}

/**
 * Plays the video track through MediaCodec as a player would. Returns the times of all pictures, and puts the numbers
 * drawn on them into [codes] if given. [onFormat] hears what the decoder says about them at the end.
 */
fun phoneDecodes(file: File, codes: MutableList<Int>? = null, onFormat: (MediaFormat) -> Unit = {}): List<Long> {
    val extractor = MediaExtractor()
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { extractor.setDataSource(it.fileDescriptor) }
    val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
    extractor.selectTrack(track)
    val format = extractor.getTrackFormat(track)
    val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
    val times = mutableListOf<Long>()
    try {
        // So that each picture can be read as an Image.
        if (codes != null) format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        codec.configure(format, null, null, 0)
        codec.start()
        val info = MediaCodec.BufferInfo()
        var sent = false
        val end = System.currentTimeMillis() + 30_000
        while (true) {
            assertTrue("The decoder stopped after ${times.size} frames", System.currentTimeMillis() < end)
            val input = if (sent) -1 else codec.dequeueInputBuffer(5_000)
            if (input >= 0) {
                val size = extractor.readSampleData(codec.getInputBuffer(input)!!, 0)
                sent = size < 0
                codec.queueInputBuffer(
                    input, 0, size.coerceAtLeast(0), extractor.sampleTime.coerceAtLeast(0),
                    if (sent) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0,
                )
                extractor.advance()
            }
            val output = codec.dequeueOutputBuffer(info, 5_000)
            if (output < 0) continue
            if (info.size > 0) times += info.presentationTimeUs
            if (info.size > 0 && codes != null) codes += codec.getOutputImage(output)!!.use { it.barcode() }
            codec.releaseOutputBuffer(output, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return times.also { onFormat(codec.outputFormat) }
        }
    } finally {
        codec.release()
        extractor.release()
    }
}

/** When the picture of a file starts for Android. Some file types start their clock later than at 0. */
fun phonePictureStart(file: File): Double {
    val extractor = MediaExtractor()
    try {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { extractor.setDataSource(it.fileDescriptor) }
        extractor.selectTrack((0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") })
        return extractor.sampleTime / 1e6
    } finally {
        extractor.release()
    }
}

/** The numbers drawn on the pictures of a raw stream, whose pixels were turned by [turned] degrees. Android cannot read such files itself. */
fun phoneDecodesRaw(file: File, name: String, turned: Int): List<Int> {
    val data = file.readBytes()
    val starts = (0..data.size - 4).filter { data[it] == 0.toByte() && data[it + 1] == 0.toByte() && data[it + 2] == 1.toByte() }
    // A picture begins with what is stored before its first part.
    val pictures = mutableListOf(0)
    var next = 0
    for (at in starts) {
        val head = data[at + 3].toInt()
        val isPart = if (name == "h264") head and 31 in 1..5 else head shr 1 and 63 < 32
        if (!isPart) continue
        val end = starts.firstOrNull { it > at } ?: data.size
        if (data[at + if (name == "h264") 4 else 5] < 0) pictures += next.also { next = end } else next = end
    }
    val from = pictures.drop(1)
    val codec = MediaCodec.createDecoderByType(if (name == "h264") "video/avc" else "video/hevc")
    val codes = mutableListOf<Int>()
    try {
        val format = MediaFormat.createVideoFormat(if (name == "h264") "video/avc" else "video/hevc", 1920, 1920)
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        codec.configure(format, null, null, 0)
        codec.start()
        val info = MediaCodec.BufferInfo()
        var sent = 0
        val end = System.currentTimeMillis() + 30_000
        while (true) {
            assertTrue("The decoder stopped after ${codes.size} frames", System.currentTimeMillis() < end)
            val input = if (sent > from.size) -1 else codec.dequeueInputBuffer(5_000)
            if (input >= 0) {
                val last = sent == from.size
                val size = if (last) 0 else (from.getOrNull(sent + 1) ?: data.size) - from[sent]
                if (!last) codec.getInputBuffer(input)!!.put(data, from[sent], size)
                codec.queueInputBuffer(input, 0, size, sent * 40_000L, if (last) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                sent++
            }
            val output = codec.dequeueOutputBuffer(info, 5_000)
            if (output < 0) continue
            if (info.size > 0) codes += codec.getOutputImage(output)!!.use { it.barcode(turned) }
            codec.releaseOutputBuffer(output, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return codes
        }
    } finally {
        codec.release()
    }
}

/** What Android makes of an audio track. [samples] are those of the first channel; null without a decoder for it. */
class PhoneSound(val mime: String, val rate: Int, val channels: Int, val durationUs: Long, val samples: FloatArray?) {
    val beeps: List<Double> get() = beepsIn(samples!!, rate)

    /** When the picture starts at [start], see [phonePictureStart]. */
    fun beepsAfter(start: Double) = beeps.map { it - start }
}

/** Reads audio track [number] with Android's own reader and decoder, and puts the samples where their times say. */
fun phoneSound(file: File, number: Int = 0): PhoneSound {
    val extractor = MediaExtractor()
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { extractor.setDataSource(it.fileDescriptor) }
    val tracks = (0 until extractor.trackCount).filter { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
    assertTrue("Android sees ${tracks.size} audio tracks in ${file.name}", number < tracks.size)
    extractor.selectTrack(tracks[number])
    val format = extractor.getTrackFormat(tracks[number])
    val mime = format.getString(MediaFormat.KEY_MIME)!!
    val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
    val duration = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0
    fun result(samples: FloatArray?) = PhoneSound(mime, rate, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT), duration, samples)
    val decoder = MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(format)
    if (decoder == null) {
        extractor.release()
        return result(null)
    }
    val codec = MediaCodec.createByCodecName(decoder)
    var samples = FloatArray(rate * 10)
    var size = 0
    try {
        codec.configure(format, null, null, 0)
        codec.start()
        val info = MediaCodec.BufferInfo()
        var sent = false
        val end = System.currentTimeMillis() + 30_000
        while (true) {
            assertTrue("The decoder for $mime stopped after $size samples", System.currentTimeMillis() < end)
            val input = if (sent) -1 else codec.dequeueInputBuffer(5_000)
            if (input >= 0) {
                val read = extractor.readSampleData(codec.getInputBuffer(input)!!, 0)
                sent = read < 0
                codec.queueInputBuffer(input, 0, read.coerceAtLeast(0), extractor.sampleTime.coerceAtLeast(0), if (sent) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                extractor.advance()
            }
            val output = codec.dequeueOutputBuffer(info, 5_000)
            if (output < 0) continue
            if (info.size > 0) {
                val out = codec.getOutputFormat(output)
                assertTrue("$mime decodes at another rate", out.getInteger(MediaFormat.KEY_SAMPLE_RATE) == rate)
                val data = codec.getOutputBuffer(output)!!.order(ByteOrder.LITTLE_ENDIAN)
                val encoding = if (out.containsKey(MediaFormat.KEY_PCM_ENCODING)) out.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                val step = bytesPer(encoding) * out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                val at = (info.presentationTimeUs * rate / 1_000_000).toInt()
                size = at + info.size / step
                if (size > samples.size) samples = samples.copyOf(size * 2)
                for (i in 0 until info.size / step) samples[at + i] = data.sample(info.offset + i * step, encoding)
            }
            codec.releaseOutputBuffer(output, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return result(samples.copyOf(size))
        }
    } finally {
        codec.release()
        extractor.release()
    }
}

// These two have names in AudioFormat only since Android 12.
private const val PCM_24 = 21
private const val PCM_32 = 22

private fun bytesPer(encoding: Int) = when (encoding) {
    AudioFormat.ENCODING_PCM_16BIT -> 2
    PCM_24 -> 3
    PCM_32, AudioFormat.ENCODING_PCM_FLOAT -> 4
    else -> error("unexpected samples: $encoding")
}

private fun ByteBuffer.sample(at: Int, encoding: Int): Float = when (encoding) {
    AudioFormat.ENCODING_PCM_16BIT -> getShort(at) / 32768f
    PCM_24 -> ((get(at + 2).toInt() shl 16) or (getShort(at).toInt() and 0xFFFF)) / 8388608f
    PCM_32 -> getInt(at) / 2147483648f
    else -> getFloat(at)
}
