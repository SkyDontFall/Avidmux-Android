// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** How a value goes from one point to the next: evenly, slowly at first, slowly at last, or both. The order matches the native enum. */
enum class Easing(val label: String) {
    Even("Even"), Start("Slow start"), End("Slow end"), Both("Slow start and end");

    /** How much of the way is done after this share of the time. */
    fun at(share: Double): Double = when (this) {
        Even -> share
        Start -> share * share
        End -> share * (2 - share)
        Both -> share * share * (3 - 2 * share)
    }
}

/** A value at a time after the start of its layer, in microseconds of the edit. The [easing] is that of the way to the next point. */
data class MovePoint(val atUs: Long, val value: Double, val easing: Easing = Easing.Even) {
    init {
        require(atUs in 0..Layer.LONGEST_US && value.isFinite()) { "bad point $this" }
    }
}

/** A value that can change over time. In order of time, each time once. Before the first point and after the last one, their value goes on. */
data class Moving(val points: List<MovePoint>) {
    /** One that stays. */
    constructor(value: Double) : this(listOf(MovePoint(0, value)))

    init {
        require(points.size in 1..MOST_POINTS && points.zipWithNext().all { (a, b) -> a.atUs < b.atUs }) { "bad movement" }
    }

    /** The value at this time after the start of the layer. Still pictures, playing and exports all get it from here. */
    fun at(timeUs: Long): Double {
        val next = points.indexOfFirst { it.atUs > timeUs }
        if (next < 0) return points.last().value
        if (next == 0) return points.first().value
        val (from, to) = points[next - 1] to points[next]
        return from.value + (to.value - from.value) * from.easing.at((timeUs - from.atUs).toDouble() / (to.atUs - from.atUs))
    }

    internal fun isIn(range: ClosedFloatingPointRange<Double>) = points.all { it.value in range }

    companion object {
        const val MOST_POINTS = 500
    }
}

/**
 * Where a layer is. [x] and [y] are its middle in shares of the output, and they have their points at the same times. At a [scale] of 1, it is
 * as large as fits into the output; text then has the size that it says. [turn] is clockwise around the middle, in degrees, and [opacity] in percent.
 */
data class Placing(
    val x: Moving = Moving(0.5), val y: Moving = Moving(0.5), val scale: Moving = Moving(1.0), val turn: Moving = Moving(0.0), val opacity: Moving = Moving(100.0),
) {
    init {
        require(x.isIn(PLACES) && y.isIn(PLACES) && scale.isIn(SCALES) && turn.isIn(TURNS) && opacity.isIn(0.0..100.0)) { "bad place of a layer" }
        require(x.points.map { it.atUs to it.easing } == y.points.map { it.atUs to it.easing }) { "x and y do not go together" }
    }

    companion object {
        val PLACES = -4.0..5.0
        val SCALES = 0.01..20.0
        val TURNS = -3600.0..3600.0
    }
}

/** A part of a picture, in shares of its width and height. */
data class Box(val left: Double, val top: Double, val width: Double, val height: Double) {
    init {
        require(width >= Area.SMALLEST && height >= Area.SMALLEST && left >= 0 && top >= 0 && left + width <= 1.00001 && top + height <= 1.00001) { "bad part $this" }
    }

    companion object {
        val ALL = Box(0.0, 0.0, 1.0, 1.0)
    }
}

/** What a mask leaves. A vignette gets weaker from the middle to its edge. The order matches the native enum. */
enum class MaskShape(val label: String) { Rectangle("Rectangle"), Circle("Circle"), Vignette("Vignette") }

/** Only what is in this [box] of the layer, after its crop, is seen. A circle fills its box, so it can be an oval. [softness] of the edge is in percent. */
data class Mask(val shape: MaskShape, val box: Box = Box.ALL, val softness: Int = 0) {
    init {
        require(softness in 0..100) { "bad mask $this" }
    }
}

/** How much red and blue count in the brightness, as a standard for video says. */
enum class KeyMatrix(val label: String, val red: Double, val blue: Double) {
    Bt709("BT.709", 0.2126, 0.0722), Bt601("BT.601", 0.299, 0.114), Bt2020("BT.2020", 0.2627, 0.0593)
}

/**
 * Everything in about this [color] is transparent. [strength] says how far from it a color may be, [softness] how gently that ends, both in percent.
 * Distances are measured in the colors of [matrix], or without one, in those of the result.
 */
data class KeyColor(val color: Int = 0x00FF00, val strength: Int = 40, val softness: Int = 10, val matrix: KeyMatrix? = null) {
    init {
        require(color in 0..Fade.WHITE && strength in 0..100 && softness in 0..100) { "bad key color $this" }
    }
}

/** How the colors of a layer and of what is below it make new ones. The order matches the native enum. */
enum class Blend(val label: String) { Normal("Normal"), Multiply("Multiply"), Screen("Screen"), Overlay("Overlay") }

/** What a layer shows. */
sealed interface LayerContent {
    /** How long, in microseconds of the edit. */
    val lengthUs: Long

    /** A part of a video, with its sound unless its motion is silent. */
    data class Video(val segment: Segment) : LayerContent {
        init {
            require(segment.transition == null) { "a layer follows nothing" }
        }

        override val lengthUs get() = segment.durationUs
    }

    data class Image(val file: EffectFile, override val lengthUs: Long) : LayerContent

    /** A GIF or APNG. If it does not repeat, its last picture stays. */
    data class Animation(val file: EffectFile, val repeats: Boolean, override val lengthUs: Long) : LayerContent

    /** Text around the middle of the layer. What each part means is as in [Title]. */
    data class Text(val text: String, override val lengthUs: Long, val size: Int = 60, val color: Int = Fade.WHITE, val edge: TitleEdge = TitleEdge.Outline) : LayerContent {
        val title = Title(text, 0.5, 0.5, 5, size, color, edge)
    }
}

/** What is done to a layer, in this order: key color, crop, mask, place with scale and turn, opacity, blend. [volumeDb] is that of its sound. */
data class LayerStyle(
    val placing: Placing = Placing(), val crop: Box = Box.ALL, val key: KeyColor? = null, val mask: Mask? = null, val blend: Blend = Blend.Normal, val volumeDb: Double = 0.0,
) {
    init {
        require(volumeDb in CurvePoint.LOWEST_DB..CurvePoint.HIGHEST_DB) { "bad volume $volumeDb" }
    }
}

/** Something over the main video from a time of the edit on. What is after the end of the edit is not seen. */
data class Layer(val content: LayerContent, val startUs: Long = 0, val style: LayerStyle = LayerStyle()) {
    init {
        require(startUs in 0..LONGEST_US && content.lengthUs in 1..LONGEST_US) { "bad times of a layer" }
    }

    val endUs: Long get() = startUs + content.lengthUs

    companion object {
        const val LONGEST_US = 24 * 3_600_000_000L
    }
}

/** Layers of the same height, one after the other. Without its sound if [muted], and without its picture if [hidden]. A [locked] one keeps its layers as they are. */
data class LayerTrack(val layers: List<Layer> = emptyList(), val muted: Boolean = false, val hidden: Boolean = false, val locked: Boolean = false) {
    init {
        require(layers.size <= MOST_LAYERS && layers.follow()) { "bad layers" }
    }

    companion object {
        const val MOST = 20
        const val MOST_LAYERS = 500
    }
}

/** Whether these are in order of time and never two at once. */
internal fun List<Layer>.follow(): Boolean = zipWithNext().all { (a, b) -> a.endUs <= b.startUs }

/** The parts of videos that these show. */
val List<LayerTrack>.videos: List<Segment> get() = flatMap { t -> t.layers.mapNotNull { (it.content as? LayerContent.Video)?.segment } }

/**
 * The beats of the music, at times of the edit in microseconds. [found] are those that the analysis found. With a tempo by hand, [perMinute], they come
 * evenly instead. Both are moved by [shiftUs].
 */
data class Beats(val found: List<Long> = emptyList(), val perMinute: Double? = null, val shiftUs: Long = 0) {
    init {
        require(found.size <= MOST && found.all { it in 0..Layer.LONGEST_US } && found.zipWithNext().all { (a, b) -> a < b }) { "bad beats" }
        require((perMinute == null || perMinute in TEMPO) && shiftUs in -MOST_SHIFT_US..MOST_SHIFT_US) { "bad tempo $perMinute or shift $shiftUs" }
    }

    /** Those in an edit of this length. */
    fun within(lengthUs: Long): List<Long> {
        if (perMinute == null) return found.map { it + shiftUs }.filter { it in 0..<lengthUs }
        val step = 60e6 / perMinute
        // From the first one that is not before the start.
        val first = Math.ceil(-shiftUs / step).toLong()
        return generateSequence(first) { it + 1 }.map { Math.round(it * step) + shiftUs }.takeWhile { it < lengthUs }.filter { it >= 0 }.toList()
    }

    companion object {
        val TEMPO = 20.0..400.0
        const val MOST = 50_000
        const val MOST_SHIFT_US = 60_000_000L
    }
}

// In projects

private inline fun <reified E : Enum<E>> JSONObject.enumOf(key: String): E = enumValues<E>().find { it.name.lowercase() == getString(key) } ?: throw JSONException("unknown $key")
private fun <T> JSONArray.objects(read: JSONObject.() -> T): List<T> = List(length()) { getJSONObject(it).read() }

internal fun Transition.toJson() = JSONObject().put("kind", kind.name.lowercase()).put("lengthUs", lengthUs)
internal fun JSONObject.toTransition() = Transition(enumOf("kind"), getLong("lengthUs"))

private fun Moving.toJson() = JSONArray(points.map { p -> JSONObject().put("atUs", p.atUs).put("value", p.value).apply { if (p.easing != Easing.Even) put("easing", p.easing.name.lowercase()) } })
private fun JSONObject.moving(key: String, usual: Moving) =
    optJSONArray(key)?.objects { MovePoint(getLong("atUs"), getDouble("value"), if (has("easing")) enumOf("easing") else Easing.Even) }?.let(::Moving) ?: usual

private fun Box.toJson() = JSONObject().put("left", left).put("top", top).put("width", width).put("height", height)
private fun JSONObject.toBox() = Box(getDouble("left"), getDouble("top"), getDouble("width"), getDouble("height"))

/** Only what is not as usual. */
internal fun LayerStyle.toJson() = JSONObject().apply {
    val usual = Placing()
    placing.run {
        for ((key, now, before) in listOf(Triple("x", x, usual.x), Triple("y", y, usual.y), Triple("scale", scale, usual.scale), Triple("turn", turn, usual.turn), Triple("opacity", opacity, usual.opacity)))
            if (now != before) put(key, now.toJson())
    }
    if (crop != Box.ALL) put("crop", crop.toJson())
    key?.let { put("key", JSONObject().put("color", it.color).put("strength", it.strength).put("softness", it.softness).put("matrix", it.matrix?.name?.lowercase())) }
    mask?.let { put("mask", it.box.toJson().put("shape", it.shape.name.lowercase()).put("softness", it.softness)) }
    if (blend != Blend.Normal) put("blend", blend.name.lowercase())
    if (volumeDb != 0.0) put("volumeDb", volumeDb)
}

internal fun JSONObject.toLayerStyle(): LayerStyle {
    val usual = Placing()
    return LayerStyle(
        Placing(moving("x", usual.x), moving("y", usual.y), moving("scale", usual.scale), moving("turn", usual.turn), moving("opacity", usual.opacity)),
        optJSONObject("crop")?.toBox() ?: Box.ALL,
        optJSONObject("key")?.run { KeyColor(getInt("color"), getInt("strength"), getInt("softness"), if (has("matrix")) enumOf<KeyMatrix>("matrix") else null) },
        optJSONObject("mask")?.run { Mask(enumOf("shape"), toBox(), getInt("softness")) },
        if (has("blend")) enumOf("blend") else Blend.Normal,
        if (has("volumeDb")) getDouble("volumeDb") else 0.0,
    )
}

/** Everything but a video, which the project writes as it does its segments. */
internal fun LayerContent.toJson(): JSONObject = JSONObject().put("lengthUs", lengthUs).apply {
    when (val c = this@toJson) {
        is LayerContent.Video -> error("not here")
        is LayerContent.Image -> put("image", c.file.toJson())
        is LayerContent.Animation -> put("animation", c.file.toJson()).put("repeats", c.repeats)
        is LayerContent.Text -> put("text", c.text).put("size", c.size).put("color", c.color).put("edge", c.edge.name.lowercase())
    }
}

internal fun JSONObject.toLayerContent(): LayerContent {
    val length = getLong("lengthUs")
    return when {
        has("image") -> LayerContent.Image(getJSONObject("image").toFile(), length)
        has("animation") -> LayerContent.Animation(getJSONObject("animation").toFile(), getBoolean("repeats"), length)
        else -> LayerContent.Text(getString("text"), length, getInt("size"), getInt("color"), enumOf("edge"))
    }
}

internal fun Beats.toJson() = JSONObject().put("found", JSONArray(found)).put("perMinute", perMinute).put("shiftUs", shiftUs)
internal fun JSONObject.toBeats() = Beats(getJSONArray("found").let { a -> List(a.length()) { a.getLong(it) } }, if (has("perMinute")) getDouble("perMinute") else null, getLong("shiftUs"))
