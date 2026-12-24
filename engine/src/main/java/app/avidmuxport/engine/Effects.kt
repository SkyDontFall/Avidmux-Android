// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import kotlin.math.roundToInt
import org.json.JSONException
import org.json.JSONObject

/** Width and height of a picture. */
data class PictureSize(val width: Int, val height: Int) {
    val aspect: Double get() = width.toDouble() / height
    fun turned(by: Int) = if (by % 180 == 0) this else PictureSize(height, width)
    override fun toString() = "$width×$height"

    companion object {
        /** H.264 allows no longer sides, and no phone needs them. */
        const val MOST = 8192
        fun isPossible(width: Int, height: Int) = width in 16..MOST && height in 16..MOST && width % 2 == 0 && height % 2 == 0
    }
}

/**
 * The size of this video as players show it, with square pixels: they get more of the longer pixels rather than fewer of the
 * others. In even numbers, as the last row or column of an odd size is left out. The same as seenSize() in C++.
 */
val VideoInfo.seenSize: PictureSize
    get() {
        fun even(length: Double) = maxOf(2, 2 * (length / 2).roundToInt())
        val wide = maxOf(2, width / 2 * 2)
        val high = maxOf(2, height / 2 * 2)
        return PictureSize(if (pixelAspect > 1) even(wide * pixelAspect) else wide, if (pixelAspect < 1) even(high / pixelAspect) else high).turned(rotation)
    }

/** The part of a picture that stays, in pixels of the upright and turned one. Colors belong to pairs of pixels, so all numbers are even. */
data class Crop(val left: Int, val top: Int, val width: Int, val height: Int) {
    init {
        require(left >= 0 && top >= 0 && width >= SMALLEST && height >= SMALLEST && (left or top or width or height) % 2 == 0) { "bad crop $this" }
    }

    val size get() = PictureSize(width, height)

    companion object {
        const val SMALLEST = 16
    }
}

/** What happens where a picture has another shape than the output. The order matches the native enum. */
enum class Fill(val label: String) { Borders("Borders"), Cut("Cut off the edges"), Stretch("Stretch") }

/** The picture comes out of a [color], or goes into it, between two times of its video. */
data class Fade(val startUs: Long, val endUs: Long, val color: Int = BLACK) {
    init {
        require(startUs < endUs && color in 0..WHITE) { "bad fade $this" }
    }

    companion object {
        const val BLACK = 0
        const val WHITE = 0xFFFFFF
    }
}

/**
 * What is done to the picture of a segment. All times are those of its video, so a cut never changes how a frame looks. The
 * order is always the same, whatever the user sets first: turn, change of sides, crop, fit into the output, fades.
 */
data class Effects(
    /** Clockwise, in addition to what players do: 0, 90, 180 or 270. After that, left and right or top and bottom change places. */
    val turn: Int = 0, val mirrored: Boolean = false, val flipped: Boolean = false,
    val crop: Crop? = null, val fill: Fill = Fill.Borders,
    val fadeIn: Fade? = null, val fadeOut: Fade? = null,
) {
    init {
        require(turn in 0..270 && turn % 90 == 0) { "bad turn $turn" }
    }

    /** Whether the picture stays as it is. How it is fitted counts only in an output of another shape. */
    val isNone: Boolean get() = this == NONE

    /** The size that a picture of this video has after them, before it is fitted into the output. */
    fun sizeOf(info: VideoInfo): PictureSize = crop?.size ?: info.seenSize.turned(turn)

    /** What the user calls those in use. */
    val names: List<String>
        get() = buildList {
            if (turn != 0) add("turn")
            if (mirrored || flipped) add("mirror")
            if (crop != null) add("crop")
            if (fill != Fill.Borders) add("fit")
            if (fadeIn != null || fadeOut != null) add("fade")
        }

    /**
     * Turned by 90 degrees more, clockwise if [right]. The picture as it is seen turns, with its crop, so what stays of it stays.
     */
    fun turnedBy(right: Boolean, info: VideoInfo): Effects {
        // Seen in a mirror, a turn goes the other way.
        val clockwise = right != (mirrored != flipped)
        val before = info.seenSize.turned(turn)
        val next = copy(turn = (turn + if (clockwise) 90 else 270) % 360)
        // The crop counts in the picture after the change of sides, where it turns as the user sees it.
        return if (crop == null) next else next.copy(crop = crop.run {
            if (right) Crop(before.height - top - height, left, height, width) else Crop(top, before.width - left - width, height, width)
        })
    }

    /** With left and right, or top and bottom, in each other's place, and the same part of the picture as before. */
    fun swapped(sideways: Boolean, info: VideoInfo): Effects {
        val all = info.seenSize.turned(turn)
        return if (sideways) copy(mirrored = !mirrored, crop = crop?.run { copy(left = all.width - left - width) })
        else copy(flipped = !flipped, crop = crop?.run { copy(top = all.height - top - height) })
    }

    /** One effect in each line, for Effects::parse() in C++. */
    internal fun toNative(): String = buildList {
        if (turn != 0) add("turn $turn")
        if (mirrored) add("mirror")
        if (flipped) add("flip")
        crop?.run { add("crop $left $top $width $height") }
        if (fill != Fill.Borders) add("fill ${fill.ordinal}")
        fadeIn?.run { add("fadein $startUs $endUs $color") }
        fadeOut?.run { add("fadeout $startUs $endUs $color") }
    }.joinToString("\n")

    /** Only what is not as usual. */
    internal fun toJson(): JSONObject = JSONObject().apply {
        if (turn != 0) put("turn", turn)
        if (mirrored) put("mirrored", true)
        if (flipped) put("flipped", true)
        crop?.let { put("crop", JSONObject().put("left", it.left).put("top", it.top).put("width", it.width).put("height", it.height)) }
        if (fill != Fill.Borders) put("fill", fill.id)
        fadeIn?.let { put("fadeIn", it.toJson()) }
        fadeOut?.let { put("fadeOut", it.toJson()) }
    }

    companion object {
        val NONE = Effects()

        private val Fill.id get() = name.lowercase()
        private fun Fade.toJson() = JSONObject().put("startUs", startUs).put("endUs", endUs).put("color", color)

        internal fun fromJson(json: JSONObject): Effects = json.run {
            fun fade(name: String) = optJSONObject(name)?.run { Fade(getLong("startUs"), getLong("endUs"), getInt("color")) }
            Effects(
                optInt("turn"), optBoolean("mirrored"), optBoolean("flipped"),
                optJSONObject("crop")?.run { Crop(getInt("left"), getInt("top"), getInt("width"), getInt("height")) },
                if (has("fill")) Fill.entries.find { it.id == getString("fill") } ?: throw JSONException("unknown fill") else Fill.Borders,
                fade("fadeIn"), fade("fadeOut"),
            )
        }
    }
}

/** The finished pictures of an edit with effects: the video that decides about their colors, and their size. */
data class OutputPicture(val main: Footage, val size: PictureSize)

/** How a frame gets its finished picture. */
data class Finish(val effects: Effects, val output: OutputPicture)
