// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import android.graphics.Bitmap
import kotlin.math.roundToInt

/** The layers of these [tracks], the lowest first, at this time of the edit. */
data class LayersAt(val tracks: List<LayerTrack>, val timeUs: Long)

/**
 * The [tracks] over these [frames] of a [timeline], as an export has them. Its frames have the times of that timeline, not times counted again from the
 * segments of the export: those can be a microsecond off, and then a layer would come a frame late.
 */
data class LayersOver(val tracks: List<LayerTrack>, val timeline: Timeline, val frames: IntRange) {
    /** What is seen over frame number [n] of the export. */
    fun at(n: Int): LayersAt? = tracks.at(timeline.startUs(frames.first + n))

    internal val times: LongArray get() = LongArray(frames.count()) { timeline.startUs(frames.first + it) }
}

/** Those that are seen, the lowest first. */
val List<LayerTrack>.seen: List<Layer> get() = filter { !it.hidden }.flatMap { it.layers }

/** What is seen at this time, or null if that is nothing. */
internal fun List<LayerTrack>.at(timeUs: Long): LayersAt? = LayersAt(this, timeUs).takeIf { seen.any { timeUs >= it.startUs && timeUs < it.endUs } }

/** Layers as the native side has them, opened. The videos stay open there only until this is closed. The handle is 0 if nothing is seen. */
internal class NativeLayers(tracks: List<LayerTrack>?) : AutoCloseable {
    var handle: Long
        private set

    init {
        val seen = tracks?.seen.orEmpty()
        val videos = seen.mapNotNull { (it.content as? LayerContent.Video)?.segment }
        handle = if (seen.isEmpty()) 0 else Native.openLayers(
            LongArray(videos.size) { (videos[it].source as VideoSource).handle }, videos.flatMap { listOf(it).nativeRanges().asList() }.toLongArray(), videos.nativeEffects(), seen.toNative(),
        )
    }

    override fun close() {
        if (handle != 0L) Native.closeLayers(handle)
        handle = 0
    }
}

/** For the native side, which counts the times of exports only if there is something to see. */
internal inline fun <T> LayersOver?.opened(use: (handle: Long, times: LongArray) -> T): T =
    NativeLayers(this?.tracks).use { use(it.handle, if (it.handle == 0L) LongArray(0) else this!!.times) }

/** One property in each line, for LayerPlans::parse() in C++, which counts the videos in this order. */
private fun List<Layer>.toNative(): String = buildList {
    var videos = 0
    for (l in this@toNative) {
        val style = l.style
        fun begin(kind: Int) = add("layer $kind ${l.startUs} ${l.content.lengthUs} ${style.blend.ordinal}")
        when (val c = l.content) {
            is LayerContent.Video -> { begin(0); add("video ${videos++}") }
            is LayerContent.Image -> { begin(1); add("file ${c.file.file.path}") }
            is LayerContent.Animation -> { begin(2); add("file ${c.file.file.path}"); if (c.repeats) add("repeats") }
            is LayerContent.Text -> { begin(3); add(Effects(titles = listOf(c.title)).also(TextFont::giveFor).toNative()) }
        }
        if (style.crop != Box.ALL) add("crop ${style.crop.toNative()}")
        style.key?.run { add("key $color $strength $softness" + matrix?.run { " $red $blue" }.orEmpty()) }
        style.mask?.run { add("mask ${shape.ordinal} $softness ${box.toNative()}") }
        val usual = Placing()
        style.placing.run {
            for ((name, now, before) in listOf(Triple("x", x, usual.x), Triple("y", y, usual.y), Triple("scale", scale, usual.scale), Triple("turn", turn, usual.turn), Triple("opacity", opacity, usual.opacity)))
                if (now != before) add("$name " + now.points.joinToString(" ") { "${it.atUs} ${it.value} ${it.easing.ordinal}" })
        }
    }
}.joinToString("\n")

private fun Box.toNative() = "$left $top $width $height"

/**
 * What a layer without a video shows, as pictures for playing and for screens. Text is made [scale] times as large as in an [output] of this size.
 * Use from one thread at a time.
 */
class LayerPicture(content: LayerContent, output: PictureSize, private val scale: Double = 1.0) : AutoCloseable {
    private var handle = Native.openLayerPicture(listOf(Layer(content)).toNative(), output.width, output.height, scale)
    private val facts = Native.layerPictureFacts(handle)

    /** In pixels of the pictures that this makes: those of the file, or of the text at its scale. */
    val width = facts[0].toInt()
    val height = facts[1].toInt()
    /** Once through all pictures of an animation, in microseconds. 0 for anything else. */
    val lengthUs: Long get() = facts[2]

    /** Which picture is seen at this time after the start of the layer. */
    fun numberAt(timeUs: Long): Int = Native.layerPictureAt(handle, timeUs)

    /** With transparency, [zoom] times as large. */
    fun render(number: Int, zoom: Double = 1.0): Bitmap =
        Bitmap.createBitmap((width * zoom).roundToInt().coerceAtLeast(1), (height * zoom).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            .also { Native.drawLayerPicture(handle, number, it) }

    override fun close() {
        if (handle != 0L) Native.closeLayerPicture(handle)
        handle = 0
    }
}

// Sound

/**
 * These tracks of an export that begins at [startUs] of the edit and takes [lengthUs], with the sound of the layers in their mix. If nothing was mixed so far, the
 * first track is now. The layers come last, so the numbers of the others stay. Hidden layers are heard, those of muted tracks are not.
 */
internal fun List<SoundTrack>.withLayers(layers: List<LayerTrack>, startUs: Long, lengthUs: Long): List<SoundTrack> {
    val sounds = layers.filter { !it.muted }.flatMap { it.layers }.mapNotNull { l ->
        val segment = (l.content as? LayerContent.Video)?.segment ?: return@mapNotNull null
        val audio = segment.source.info.audio
        if (audio.isEmpty() || segment.motion.silent || segment.motion.holdUs > 0 || l.endUs <= startUs || l.startUs >= startUs + lengthUs) null
        else SoundTrack(SoundFrom.Layer(segment, l.startUs, audio.indexOfFirst { it.isDefault }.coerceAtLeast(0)), level = Level.Gain(l.style.volumeDb), mixed = true)
    }
    return if (sounds.isEmpty()) this else (if (any { it.mixed }) this else mapIndexed { i, t -> if (i == 0) t.copy(mixed = true) else t }) + sounds
}
