// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

data class VideoInfo(
    val container: String,
    val codec: String,
    /** Stored size, before rotation. */
    val width: Int,
    val height: Int,
    /** Clockwise turn that players apply. */
    val rotation: Int,
    val pixelAspect: Double,
    val bitDepth: Int,
    val transfer: String,
    val videoBitrate: Long,
    /** Position of frame 0 on ExoPlayer's clock. */
    val playerOffsetUs: Long,
    val audio: List<AudioTrack>,
    val others: List<OtherTrack> = emptyList(),
    val tags: List<Tag> = emptyList(),
    /** In order. Some have no name. */
    val chapters: List<Chapter> = emptyList(),
    /** FFmpeg's number for the profile, and its name for how the pictures are laid out. */
    val profile: Int = UNKNOWN_PROFILE,
    val pixels: String = "yuv420p",
    /** Whether the file says that its pictures consist of two half ones from two times. */
    val interlaced: Boolean = false,
) {
    val isHdr: Boolean get() = transfer == "smpte2084" || transfer == "arib-std-b67"
    val isMp4Family: Boolean get() = "mp4" in container
    /** Whether these are single pictures from [ImageFiles]. */
    val isImages: Boolean get() = container == "images"
    val displayAspect: Double
        get() = (width * pixelAspect / height).let { if (rotation % 180 == 0) it else 1 / it }
}

/** A video that edits refer to. Edit operations need no more than this, so tests can do without files. */
interface Footage {
    val info: VideoInfo
    val index: FrameIndex
}

/** An opened video with its frame index. Can be used from several threads until closed; what has begun by then goes on. */
class VideoSource private constructor(@Volatile private var pointer: Long) : Footage, AutoCloseable {
    internal val handle: Long
        get() = pointer.also { check(it != 0L) { "The video is closed" } }

    override val info: VideoInfo = JSONObject(Native.describeSource(handle)).run {
        VideoInfo(
            getString("container"), getString("codec"), getInt("width"), getInt("height"),
            getInt("rotation"), getDouble("pixelAspect"), getInt("bitDepth"), getString("transfer"),
            getLong("videoBitrate"), getLong("playerOffsetUs"),
            audioTracks(getJSONArray("audio")), otherTracks(getJSONArray("others")),
            getJSONArray("tags").map { Tag(getString("key"), getString("value"), getInt("track").takeIf { it >= 0 }) },
            getJSONArray("chapters").map { Chapter(getLong("startUs"), getString("name")) }.sortedBy { it.startUs },
            getInt("profile"), getString("pixels"), getBoolean("interlaced"),
        )
    }

    override val index = FrameIndex(
        Native.frameTimes(handle), Native.keyframes(handle),
        Native.copyStarts(handle), Native.copyEnds(handle), Native.joinStarts(handle),
    )

    override fun close() {
        Native.closeFile(pointer)
        pointer = 0
    }

    companion object {
        /** Reads the whole file once to index it. The descriptor may be closed afterwards. */
        fun open(file: ParcelFileDescriptor, progress: Progress? = null): VideoSource =
            made(Native.openSource(file.fd, progress), ::VideoSource)

        /** Reads only the first picture. The others are opened while they are needed, one at a time. */
        fun open(images: ImageFiles): VideoSource =
            made(Native.openImages(images.names.toTypedArray(), images.sizes.toLongArray(), images.rate.pictures, images.rate.seconds, images.opener), ::VideoSource)
    }
}

/** Nobody else could close the file if its description cannot be read. */
private inline fun <T> made(pointer: Long, make: (Long) -> T): T = try {
    make(pointer)
} catch (e: Throwable) {
    Native.closeFile(pointer)
    throw e
}

internal fun <T> JSONArray.map(read: JSONObject.() -> T): List<T> = List(length()) { getJSONObject(it).read() }

private fun audioTracks(json: JSONArray) = json.map {
    AudioTrack(
        getString("codec"), getInt("channels"), getInt("sampleRate"), getString("language"),
        getString("layout"), getLong("bitrate"), getInt("bits"), getBoolean("default"), getString("name"),
    )
}

private fun otherTracks(json: JSONArray) = json.map {
    val kind = when (getString("type")) {
        "subtitle" -> TrackKind.Subtitles
        "picture" -> TrackKind.Picture
        "attachment" -> TrackKind.File
        "video" -> TrackKind.Video
        "audio" -> TrackKind.Sound
        else -> TrackKind.Data
    }
    val text = if (has("cues")) toSubtitleInfo() else null
    OtherTrack(kind, getString("codec"), getString("mark"), text, getString("language"), getString("name").ifEmpty { getString("file") }, getBoolean("default"))
}

/** An opened audio file, or the sound of a video of which nothing else is wanted. Used like [VideoSource]. */
class SoundSource private constructor(@Volatile private var pointer: Long) : AddedSound, AutoCloseable {
    internal val handle: Long
        get() = pointer.also { check(it != 0L) { "The audio file is closed" } }

    override val tracks: List<AudioTrack>
    override val durationUs: Long

    init {
        val json = JSONObject(Native.describeSound(handle))
        tracks = audioTracks(json.getJSONArray("audio"))
        durationUs = json.getLong("durationUs")
    }

    override fun close() {
        Native.closeFile(pointer)
        pointer = 0
    }

    companion object {
        /** Reads the whole file once to note where its sound is. The descriptor may be closed afterwards. */
        fun open(file: ParcelFileDescriptor, progress: Progress? = null): SoundSource =
            made(Native.openSound(file.fd, progress), ::SoundSource)
    }
}

/**
 * Decodes exact single frames in software. Use from one thread at a time. With [rough], it is meant for small pictures
 * of keyframes: it takes one processor core and as little time as possible, and the values are not exact. With [phones], the
 * phone's decoder is used, which can only give finished pictures.
 */
class StillDecoder(private val source: VideoSource, rough: Boolean = false, phones: Boolean = false) : AutoCloseable {
    private var handle = Native.openDecoder(source.handle, rough, phones)
    private var finishing: Finish? = null

    /** Makes [frame]s as this says, or leaves them as they are. */
    private fun use(finish: Finish?) {
        if (finish == finishing) return
        // Should this fail, the next call has to try again.
        finishing = null
        if (finish == null) Native.finishFrames(handle, 0, "", 0, 0, 0)
        else finish.output.run { Native.finishFrames(handle, (main as VideoSource).handle, finish.effects.also(TextFont::giveFor).toNative(), size.width, size.height, conversion.ordinal) }
        finishing = finish
    }

    /** What is seen with a frame: the other picture of a transition, from a [decoder] of its own, and these layers at this time of the edit. */
    internal class Company(val mix: Mix? = null, val decoder: StillDecoder? = null, val layers: Long = 0, val timeUs: Long = 0)

    /** Exactly this frame, upright, at most [maxSide] pixels on its longer side. With a [finish], as an export has it before it is encoded. */
    fun render(frame: Int, maxSide: Int = Int.MAX_VALUE, finish: Finish? = null): Bitmap = render(frame, maxSide, finish, Company())

    internal fun render(frame: Int, maxSide: Int, finish: Finish?, with: Company): Bitmap {
        use(finish)
        val info = source.info
        val stored = if (info.rotation % 180 == 0) info.height else info.width
        var height = finish?.output?.size?.height?.toDouble() ?: stored.toDouble()
        var width = finish?.output?.size?.width?.toDouble() ?: (height * info.displayAspect)
        val scale = minOf(1.0, maxSide / maxOf(width, height))
        width *= scale
        height *= scale
        val bitmap = Bitmap.createBitmap(
            width.roundToInt().coerceAtLeast(1), height.roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888,
        )
        with.run {
            decoder?.use(mix!!.other.finish)
            Native.renderFrame(handle, frame, decoder?.handle ?: 0, mix?.other?.frame ?: 0, mix?.transition?.kind?.ordinal ?: 0, mix?.share ?: 0.0, layers, timeUs, bitmap)
        }
        return bitmap
    }

    /** The same into a picture that exists already. */
    fun renderInto(picture: Bitmap, frame: Int, finish: Finish? = null) {
        use(finish)
        Native.renderFrame(handle, frame, 0, 0, 0, 0.0, 0, 0, picture)
    }

    /**
     * Writes this frame to an empty file as PNG at the video's own size, upright: 8 bits per channel
     * for 8-bit video, 16 for deeper video.
     */
    fun savePng(frame: Int, output: ParcelFileDescriptor, finish: Finish? = null) = savePng(frame, output, finish, Company())

    internal fun savePng(frame: Int, output: ParcelFileDescriptor, finish: Finish?, with: Company) {
        use(finish)
        with.run {
            decoder?.use(mix!!.other.finish)
            Native.grabFrame(handle, frame, decoder?.handle ?: 0, mix?.other?.frame ?: 0, mix?.transition?.kind?.ordinal ?: 0, mix?.share ?: 0.0, layers, timeUs, output.fd)
        }
    }

    /**
     * Writes this frame to an empty file as JPEG, upright and with square pixels. JPEG holds 8 bits per
     * channel and no HDR information; the values of deeper video are rounded. HDR needs a [finish] that converts it, see [withoutHdr].
     */
    fun saveJpeg(frame: Int, output: ParcelFileDescriptor, finish: Finish? = null) = saveJpeg(frame, output, finish, Company())

    internal fun saveJpeg(frame: Int, output: ParcelFileDescriptor, finish: Finish?, with: Company) {
        val picture = render(frame, Int.MAX_VALUE, finish, with)
        val saved = ParcelFileDescriptor.AutoCloseOutputStream(output.dup()).use {
            picture.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it)
        }
        picture.recycle()
        if (!saved) throw EngineException("The picture could not be saved.")
    }

    override fun close() {
        Native.closeDecoder(handle)
        handle = 0
    }

    private companion object {
        const val JPEG_QUALITY = 95
    }
}

/**
 * The pictures of an edit, with both of its frames in a transition and its layers. Each decoder keeps many decoded frames, so only those of the [most] videos
 * used last stay open, or two in a transition. With [phones], the phone's decoders are used, which can only give finished pictures. Use from one thread at a time.
 */
class EditStills(private val most: Int = 1, private val phones: Boolean = false) : AutoCloseable {
    /** The second one of a video is for a transition from one part of it to another. */
    private val decoders = LinkedHashMap<Pair<VideoSource, Boolean>, StillDecoder>(4, 0.75f, true)

    private fun decoder(source: Footage, second: Boolean, most: Int): StillDecoder {
        val key = source as VideoSource to second
        while (decoders.size > most || decoders.size == most && key !in decoders) decoders.remove(decoders.keys.first())!!.close()
        return decoders.getOrPut(key) { StillDecoder(source, phones = phones) }
    }

    /** The layers that were seen last, with what they were made from. Their videos have decoders of their own. */
    private var lastLayers: Pair<List<LayerTrack>, NativeLayers>? = null

    private fun opened(tracks: List<LayerTrack>): Long {
        lastLayers?.takeIf { it.first == tracks }?.let { return it.second.handle }
        closeLayers()
        return NativeLayers(tracks).also { lastLayers = tracks to it }.handle
    }

    private fun closeLayers() {
        lastLayers?.second?.close()
        lastLayers = null
    }

    private fun <T> SourceFrame.with(use: StillDecoder.(StillDecoder.Company) -> T): T {
        // At its start, a transition shows only the first picture.
        val mix = mix?.takeIf { it.share > 0 }
        val most = if (mix == null) most else maxOf(most, 2)
        val first = decoder(source, false, most)
        val second = mix?.run { decoder(other.source, other.source == source, most) }
        return first.use(StillDecoder.Company(mix, second, layers?.let { opened(it.tracks) } ?: 0, layers?.timeUs ?: 0))
    }

    /** At most [maxSide] pixels on its longer side. */
    fun render(frame: SourceFrame, maxSide: Int): Bitmap = frame.with { render(frame.frame, maxSide, frame.finish, it) }
    fun savePng(frame: SourceFrame, output: ParcelFileDescriptor) = frame.with { savePng(frame.frame, output, frame.finish, it) }
    fun saveJpeg(frame: SourceFrame, output: ParcelFileDescriptor) = frame.with { saveJpeg(frame.frame, output, frame.finish, it) }

    /** Lets go of this video. */
    fun release(source: VideoSource) {
        listOf(false, true).forEach { decoders.remove(source to it)?.close() }
        if (lastLayers?.first?.videos?.any { it.source == source } == true) closeLayers()
    }

    /** Lets go of all videos. It can still be used. */
    override fun close() {
        decoders.values.forEach { it.close() }
        decoders.clear()
        closeLayers()
    }
}
