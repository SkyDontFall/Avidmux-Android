// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.ParcelFileDescriptor
import java.io.File
import org.junit.Assert.assertTrue

/** Plays the video track through MediaCodec as a player would. Returns the times of all pictures. */
fun phoneDecodes(file: File): List<Long> {
    val extractor = MediaExtractor()
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { extractor.setDataSource(it.fileDescriptor) }
    val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
    extractor.selectTrack(track)
    val format = extractor.getTrackFormat(track)
    val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
    val times = mutableListOf<Long>()
    try {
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
            codec.releaseOutputBuffer(output, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return times
        }
    } finally {
        codec.release()
        extractor.release()
    }
}
