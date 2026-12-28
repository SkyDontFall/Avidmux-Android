// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Paint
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
import app.avidmuxport.engine.Layer
import app.avidmuxport.engine.LayerContent
import app.avidmuxport.engine.LayerPicture
import app.avidmuxport.engine.PictureSize
import app.avidmuxport.engine.StillDecoder
import app.avidmuxport.engine.VideoInfo
import app.avidmuxport.engine.VideoSource
import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

/**
 * The frames of one video as a texture, each one exactly when it is asked for. They are made on a thread of its own, so [ask] early and [take] late.
 * Everything here is for the thread that draws; [signals] has to be another one.
 */
@OptIn(UnstableApi::class)
abstract class PlayedPicture(private val name: String, signals: Handler) {
    val texture = GlUtil.createExternalTexture()
    private val frames = SurfaceTexture(texture)
    protected val surface = Surface(frames)
    /** What turns places of the picture, 0 to 1 with y up, into those of the texture. */
    val transform = FloatArray(16)

    private val worker = Executors.newSingleThreadExecutor()
    private val arrived = Semaphore(0)
    private var asked = -1L
    private var waiting: Future<Int>? = null

    init { frames.setOnFrameAvailableListener({ arrived.release() }, signals) }

    /** On the worker: puts this frame on the [surface]. Returns how many pictures it put there: none if the last one stays. */
    protected abstract fun make(frame: Long): Int
    /** On the worker, when all is over. */
    protected abstract fun end()
    protected fun setSize(width: Int, height: Int) = frames.setDefaultBufferSize(width, height)

    fun ask(frame: Long) {
        if (frame == asked) return
        // One after the other: a picture that nobody took would stay in the way of the next one.
        if (waiting != null) take(asked)
        asked = frame
        waiting = worker.submit<Int> { make(frame) }
    }

    /** As [take], but if the frame is not ready, the texture keeps an older one instead. Only the first one is waited for. */
    fun follow(frame: Long) = when {
        asked < 0 || frame == asked && waiting?.isDone == true -> take(frame)
        waiting?.isDone != false -> ask(frame)
        else -> Unit
    }

    /** Waits until the texture shows this frame. Throws an [IOException] if that is not possible. */
    fun take(frame: Long) {
        ask(frame)
        val made = waiting ?: return
        waiting = null
        val count = try { made.get() } catch (e: ExecutionException) { throw IOException("No picture: $name", e.cause) }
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
class PlayedVideo(private val context: Context, private val source: Footage, private val uri: Uri, private val decoders: MediaCodecSelector, signals: Handler) : PlayedPicture(source.info.codec, signals) {
    /** How many pixels its decoder has to make for each picture. */
    val pixels: Long get() = source.info.area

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

    override fun make(frame: Long): Int {
        val decoder = decoder ?: open()
        val file = file!!
        val start = source.info.playerOffsetUs + source.index.startUs(frame.toInt())
        val length = source.index.endUs(frame.toInt()) - source.index.startUs(frame.toInt())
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

internal val VideoInfo.area: Long get() = width.toLong() * height

/** One that the app draws itself. */
abstract class DrawnPicture(name: String, signals: Handler) : PlayedPicture(name, signals) {
    protected fun put(picture: Bitmap) {
        setSize(picture.width, picture.height)
        val canvas = surface.lockCanvas(null)
        // What was there before must not be seen through the new one.
        try { canvas.drawBitmap(picture, null, Rect(0, 0, picture.width, picture.height), REPLACE) } finally { surface.unlockCanvasAndPost(canvas) }
        picture.recycle()
    }

    protected companion object {
        /** Pixels on the longer side: enough for a screen, also with some zoom, and a texture of this size works on each phone. */
        const val MOST = 2560
        private val REPLACE = Paint().apply { blendMode = BlendMode.SRC }
    }
}

/** Single pictures of a video or a photo, from the engine. */
class PlayedImage(private val source: Footage, signals: Handler) : DrawnPicture(source.info.codec, signals) {
    private var decoder: StillDecoder? = null

    override fun make(frame: Long): Int {
        put((decoder ?: StillDecoder(source as VideoSource).also { decoder = it }).render(frame.toInt(), MOST))
        return 1
    }

    override fun end() { decoder?.close() }
}

/** An image, an animation or a text of a layer, from the engine. Its frames are times in microseconds after the start of the layer. */
class PlayedLayer(private val layer: Layer, private val output: PictureSize, signals: Handler) : DrawnPicture("layer", signals) {
    private var pictures: LayerPicture? = null
    private var number = -1
    private var zoom = 1.0
    /** How large it is in the output at a scale of 1, all of it, in pixels. Known as soon as a picture was taken. */
    var width = 0.0
        private set
    var height = 0.0
        private set

    private fun open(): LayerPicture {
        val largest = layer.style.placing.scale.points.maxOf { it.value }
        // As in compose.cpp: larger letters are drawn smaller and made larger.
        val scale = if (layer.content is LayerContent.Text) min(largest, max(1.0, 4096.0 / max(output.width, output.height))) else 1.0
        val made = LayerPicture(layer.content, output, scale).also { pictures = it }
        val fit = if (layer.content is LayerContent.Text) 1 / scale else layer.style.crop.run { min(output.width / (made.width * width), output.height / (made.height * height)) }
        width = made.width * fit
        height = made.height * fit
        zoom = minOf(1.0, fit * largest, MOST.toDouble() / max(made.width, made.height))
        return made
    }

    override fun make(frame: Long): Int {
        val all = pictures ?: open()
        val n = all.numberAt(frame)
        if (n == number) return 0
        put(all.render(n, zoom))
        number = n
        return 1
    }

    override fun end() { pictures?.close() }
}
