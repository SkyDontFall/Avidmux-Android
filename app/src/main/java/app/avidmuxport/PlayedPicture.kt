// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.content.Context
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.MediaFormatUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.inspector.MediaExtractorCompat
import app.avidmuxport.engine.Footage
import app.avidmuxport.engine.StillDecoder
import app.avidmuxport.engine.VideoSource
import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * The frames of one video as a texture, each one exactly when it is asked for. They are made on a thread of its own, so [ask] early and [take] late.
 * Everything here is for the thread that draws; [signals] has to be another one.
 */
@OptIn(UnstableApi::class)
abstract class PlayedPicture(protected val source: Footage, signals: Handler) {
    val texture = GlUtil.createExternalTexture()
    private val frames = SurfaceTexture(texture)
    protected val surface = Surface(frames)
    /** What turns places of the picture, 0 to 1 with y up, into those of the texture. */
    val transform = FloatArray(16)

    private val worker = Executors.newSingleThreadExecutor()
    private val arrived = Semaphore(0)
    private var asked = -1
    private var waiting: Future<Int>? = null

    init { frames.setOnFrameAvailableListener({ arrived.release() }, signals) }

    /** On the worker: puts this frame on the [surface]. Returns how many pictures it put there. */
    protected abstract fun make(frame: Int): Int
    /** On the worker, when all is over. */
    protected abstract fun end()
    protected fun setSize(width: Int, height: Int) = frames.setDefaultBufferSize(width, height)

    fun ask(frame: Int) {
        if (frame == asked) return
        // One after the other: a picture that nobody took would stay in the way of the next one.
        if (waiting != null) take(asked)
        asked = frame
        waiting = worker.submit<Int> { make(frame) }
    }

    /** Waits until the texture shows this frame. Throws an [IOException] if that is not possible. */
    fun take(frame: Int) {
        ask(frame)
        val made = waiting ?: return
        waiting = null
        val count = try { made.get() } catch (e: ExecutionException) { throw IOException("No picture ${source.info.codec}", e.cause) }
        repeat(count) {
            if (!arrived.tryAcquire(2, TimeUnit.SECONDS)) throw IOException("A picture did not arrive.")
            frames.updateTexImage()
        }
        frames.getTransformMatrix(transform)
    }

    /** Does not wait for the decoder. [post] runs something later on the thread that draws. */
    fun close(post: (() -> Unit) -> Unit) {
        worker.execute {
            try { end() } finally {
                surface.release()
                post { frames.release(); GlUtil.deleteTexture(texture) }
            }
        }
        worker.shutdown()
    }
}

/** Frames of a file, from a decoder of the phone. It can go forward fast; going back begins again at a keyframe. */
@OptIn(UnstableApi::class)
class PlayedVideo(private val context: Context, source: Footage, private val uri: Uri, private val decoders: MediaCodecSelector, signals: Handler) : PlayedPicture(source, signals) {
    private var file: MediaExtractorCompat? = null
    private var decoder: MediaCodec? = null
    private val info = MediaCodec.BufferInfo()
    private var atUs = Long.MIN_VALUE
    private var fedAll = false

    private fun open(): MediaCodec {
        val file = MediaExtractorCompat(DefaultExtractorsFactory(), DefaultDataSource.Factory(context)).also { file = it }
        file.setDataSource(uri, 0)
        val track = (0..<file.trackCount).firstOrNull { MimeTypes.isVideo(file.getTrackFormat(it).getString(MediaFormat.KEY_MIME)) } ?: throw IOException("no picture")
        file.selectTrack(track)
        val format = file.getTrackFormat(track)
        // The colors of HDR are made normal by the decoder, if it can: what is drawn here has 8 bits.
        if (source.info.isHdr && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) format.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        val able = MediaCodecUtil.getDecoderInfosSortedByFormatSupport(
            context, decoders.getDecoderInfos(format.getString(MediaFormat.KEY_MIME)!!, false, false), MediaFormatUtil.createFormatFromMediaFormat(format),
        )
        var problem: Exception? = null
        for (one in able) {
            var made: MediaCodec? = null
            try {
                made = MediaCodec.createByCodecName(one.name)
                made.configure(format, surface, null, 0)
                made.start()
                return made.also { decoder = it }
            } catch (e: Exception) {
                made?.release()
                problem = e
            }
        }
        throw IOException("no decoder", problem)
    }

    override fun make(frame: Int): Int {
        val decoder = decoder ?: open()
        val file = file!!
        val start = source.info.playerOffsetUs + source.index.startUs(frame)
        val length = source.index.endUs(frame) - source.index.startUs(frame)
        // The times of files are rounded in different ways.
        val from = start - length / 2
        if (atUs == Long.MIN_VALUE || start < atUs - length / 2 || start > atUs + FAR_US) {
            file.seekTo(start.coerceAtLeast(0), MediaExtractorCompat.SEEK_TO_PREVIOUS_SYNC)
            if (atUs != Long.MIN_VALUE) decoder.flush()
            fedAll = false
        }
        val end = System.nanoTime() + LONGEST_NS
        while (true) {
            feed(decoder, file)
            val out = decoder.dequeueOutputBuffer(info, 5_000)
            if (out >= 0) {
                val isLast = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                val shows = info.size > 0 && info.presentationTimeUs >= from
                decoder.releaseOutputBuffer(out, shows)
                if (info.size > 0) atUs = info.presentationTimeUs
                if (shows) return 1
                // The file has fewer frames than its index. The last one stays.
                if (isLast) return 0
            }
            if (System.nanoTime() > end) throw IOException("the decoder does not answer")
        }
    }

    private fun feed(decoder: MediaCodec, file: MediaExtractorCompat) {
        while (!fedAll) {
            val at = decoder.dequeueInputBuffer(0)
            if (at < 0) return
            val size = file.readSampleData(decoder.getInputBuffer(at)!!, 0)
            if (size >= 0) {
                decoder.queueInputBuffer(at, 0, size, file.sampleTime, 0)
                file.advance()
            } else {
                decoder.queueInputBuffer(at, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                fedAll = true
            }
        }
    }

    override fun end() {
        decoder?.release()
        file?.release()
    }

    private companion object {
        /** From here on, looking for a keyframe is worth it. */
        const val FAR_US = 2 * C.MICROS_PER_SECOND
        const val LONGEST_NS = 5_000_000_000
    }
}

/** Single pictures, from the engine. */
class PlayedImage(source: Footage, signals: Handler) : PlayedPicture(source, signals) {
    private var decoder: StillDecoder? = null

    override fun make(frame: Int): Int {
        val picture = (decoder ?: StillDecoder(source as VideoSource).also { decoder = it }).render(frame, MOST)
        setSize(picture.width, picture.height)
        val canvas = surface.lockCanvas(null)
        try { canvas.drawBitmap(picture, null, Rect(0, 0, picture.width, picture.height), null) } finally { surface.unlockCanvasAndPost(canvas) }
        picture.recycle()
        return 1
    }

    override fun end() { decoder?.close() }

    private companion object {
        /** Pixels on the longer side: enough for a screen, also with some zoom, and a texture of this size works on each phone. */
        const val MOST = 2560
    }
}
