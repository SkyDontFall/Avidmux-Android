// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import org.json.JSONArray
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

/**
 * The part of a picture that stays, in pixels of the upright and turned one. Colors belong to pairs of pixels, so all numbers are even.
 * [bare] is the part without black borders, if they were cut off, so that straightening does not bring them back.
 */
data class Crop(val left: Int, val top: Int, val width: Int, val height: Int, val bare: Crop? = null) {
    init {
        require(left >= 0 && top >= 0 && width >= SMALLEST && height >= SMALLEST && (left or top or width or height) % 2 == 0) { "bad crop $this" }
    }

    val size get() = PictureSize(width, height)

    /**
     * With its left or right side moved by [dx] ([sideways] is -1 or 1), and its upper or lower one by [dy] ([upright] is -1 or
     * 1). If both are 0, all of it moves. It stays in the [whole] picture, and keeps the shape [aspect] if there is one.
     */
    fun dragged(sideways: Int, upright: Int, dx: Double, dy: Double, whole: PictureSize, aspect: Double? = null): Crop {
        if (sideways == 0 && upright == 0) return copy(left = even(left + dx).coerceIn(0, whole.width - width), top = even(top + dy).coerceIn(0, whole.height - height))
        fun room(side: Int, start: Int, length: Int, all: Int): Double = when {
            side > 0 -> all - start
            side < 0 -> start + length
            else -> minOf(2 * start + length, 2 * all - 2 * start - length)
        }.toDouble()
        val mostWide = room(sideways, left, width, whole.width)
        val mostHigh = room(upright, top, height, whole.height)
        var wide = width + sideways * dx
        var high = height + upright * dy
        if (aspect == null) {
            wide = if (sideways == 0) width.toDouble() else wide.coerceIn(SMALLEST.toDouble(), mostWide)
            high = if (upright == 0) height.toDouble() else high.coerceIn(SMALLEST.toDouble(), mostHigh)
        } else {
            wide = when {
                sideways == 0 -> high * aspect
                upright == 0 -> wide
                else -> maxOf(wide, high * aspect)
            }
            wide = wide.coerceAtLeast(SMALLEST * maxOf(1.0, aspect)).coerceAtMost(minOf(mostWide, mostHigh * aspect))
            high = wide / aspect
        }
        fun start(side: Int, start: Int, length: Int, new: Int, all: Int) = when {
            side > 0 -> start
            side < 0 -> start + length - new
            else -> even(start + (length - new) / 2.0).coerceIn(0, all - new)
        }
        val w = even(wide).coerceIn(SMALLEST, even(mostWide))
        val h = even(high).coerceIn(SMALLEST, even(mostHigh))
        return Crop(start(sideways, left, width, w, whole.width), start(upright, top, height, h, whole.height), w, h)
    }

    companion object {
        const val SMALLEST = 16

        private fun even(length: Double) = 2 * (length / 2).roundToInt()

        fun of(whole: PictureSize) = Crop(0, 0, whole.width, whole.height)

        /**
         * The largest part with the shape of [like] in a picture that is turned by [tilt] tenths of a degree, without its empty corners. It is
         * around the middle of [area], the part of the picture before it was turned that may be seen.
         */
        fun within(whole: PictureSize, tilt: Int, like: PictureSize = whole, area: Crop = of(whole)): Crop {
            val angle = abs(tilt) * PI / 1800
            val wide = like.width / 2.0
            val high = like.height / 2.0
            // The picture turns around its own middle, and the middle of the area with it.
            val turned = tilt * PI / 1800
            val dx = area.left + area.width / 2.0 - whole.width / 2.0
            val dy = area.top + area.height / 2.0 - whole.height / 2.0
            val x = whole.width / 2.0 + dx * cos(turned) - dy * sin(turned)
            val y = whole.height / 2.0 + dx * sin(turned) + dy * cos(turned)
            // One pixel less, as the edge of a turned picture is not sharp. Nor can it reach out of the picture.
            val scale = minOf(
                minOf((area.width / 2.0 - 1) / (wide * cos(angle) + high * sin(angle)), (area.height / 2.0 - 1) / (wide * sin(angle) + high * cos(angle))),
                minOf(x, whole.width - x) / wide, minOf(y, whole.height - y) / high,
            )
            val width = (2 * (wide * scale).toInt()).coerceIn(SMALLEST, whole.width)
            val height = (2 * (high * scale).toInt()).coerceIn(SMALLEST, whole.height)
            fun start(all: Int, length: Int, moved: Double) = ((all - length) / 4 * 2 + 2 * (moved / 2).roundToInt()).coerceIn(0, (all - length) / 2 * 2)
            return Crop(start(whole.width, width, x - whole.width / 2.0), start(whole.height, height, y - whole.height / 2.0), width, height)
        }
    }
}

/** Part of what would be visible, in shares of its width and height, so that it has the same shape. */
data class ZoomPart(val left: Double = 0.0, val top: Double = 0.0, val size: Double = 1.0) {
    init {
        require(size in SMALLEST..1.0 && left >= 0 && top >= 0 && left + size <= 1.00001 && top + size <= 1.00001) { "bad zoom $this" }
    }

    companion object {
        const val SMALLEST = 0.05
        val ALL = ZoomPart()

        /** The middle of the picture, this many times larger. */
        fun middle(times: Double) = (1 / times).let { ZoomPart((1 - it) / 2, (1 - it) / 2, it) }
    }
}

/** The visible part moves evenly from [start] to [end] between two times of the video. */
data class Zoom(val start: ZoomPart, val end: ZoomPart, val startUs: Long, val endUs: Long) {
    init {
        require(startUs <= endUs && (start != ZoomPart.ALL || end != ZoomPart.ALL)) { "bad zoom $this" }
    }
}

/** What happens where a picture has another shape than the output. The order matches the native enum. */
enum class Fill(val label: String) { Borders("Borders"), Cut("Cut off the edges"), Stretch("Stretch") }

/** The picture comes out of a [color], or goes into it, between two times of its video. With [sound], its own sound fades with it. */
data class Fade(val startUs: Long, val endUs: Long, val color: Int = BLACK, val sound: Boolean = true) {
    init {
        require(startUs < endUs && color in 0..WHITE) { "bad fade $this" }
    }

    companion object {
        const val BLACK = 0
        const val WHITE = 0xFFFFFF
    }
}

/**
 * A file that an effect uses, such as a LUT or a picture: a copy in the app's own folder, named by its contents, so that it stays
 * as it was when the user chose it. [label] is the name that the user knows.
 */
data class EffectFile(val name: String, val label: String) {
    init {
        require(isName(name)) { "bad file name $name" }
    }

    val file: File get() = File(folder, name)

    /** Why it cannot be used as a LUT, or null. */
    fun lutProblem(): String? = Native.lutProblem(file.path).ifEmpty { null }

    /** The size of the picture in it, upright. Throws an [EngineException] that says why it cannot be used. */
    fun pictureSize(): PictureSize = Native.pictureSize(file.path).let { PictureSize(it[0], it[1]) }

    companion object {
        /** Where the copies are. The app sets it when it starts. */
        @Volatile var folder: File = File(System.getProperty("java.io.tmpdir") ?: ".")

        private val names = Regex("[0-9a-f]{16,64}\\.[a-z0-9]{1,5}")
        fun isName(text: String): Boolean = text.matches(names)

        /** Keeps what [input] holds, a file that the user calls [label], unless the same is kept already. */
        fun store(input: InputStream, label: String): EffectFile {
            val extension = label.substringAfterLast('.', "").lowercase().takeIf { it.matches(Regex("[a-z0-9]{1,5}")) } ?: "bin"
            folder.mkdirs()
            val temporary = File.createTempFile("new", ".part", folder)
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                temporary.outputStream().use { out ->
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        digest.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                    }
                }
                val name = digest.digest().take(16).joinToString("") { "%02x".format(it) } + ".$extension"
                val kept = File(folder, name)
                if (!kept.exists() && !temporary.renameTo(kept)) throw IOException("cannot keep $label")
                return EffectFile(name, label)
            } finally {
                temporary.delete()
            }
        }
    }
}

internal fun EffectFile.toJson() = JSONObject().put("name", name).put("label", label)
internal fun JSONObject.toFile() = EffectFile(getString("name"), getString("label"))

/** The app's own files that [saved] names, wherever in it they are: a project, a preset or a part of one, as JSON. */
fun effectFilesIn(saved: Any?): Set<EffectFile> {
    val files = mutableSetOf<EffectFile>()
    fun look(value: Any?) {
        when (value) {
            is JSONObject -> {
                if (value.has("label") && EffectFile.isName(value.optString("name"))) files += value.toFile()
                value.keys().forEach { look(value.opt(it)) }
            }
            is JSONArray -> for (i in 0..<value.length()) look(value.opt(i))
        }
    }
    look(saved)
    return files
}

/** The app's own files that these segments show. */
fun List<Segment>.effectFiles(): Set<EffectFile> = distinctBy { it.effects }.flatMapTo(mutableSetOf()) { effectFilesIn(it.effects.toJson()) }

/** The app's own files that this edit shows. */
fun Draft.effectFiles(): Set<EffectFile> = timeline.segments.effectFiles() +
    layers.flatMap { it.layers }.flatMap { layer ->
        when (val content = layer.content) {
            is LayerContent.Video -> listOf(content.segment).effectFiles()
            else -> effectFilesIn(content.toJson())
        }
    }

/** Changes of the colors, each from -100 to 100, and a 3D LUT (a .cube file), which comes first. The same as Effects::Look in C++. */
data class Grade(val brightness: Int = 0, val contrast: Int = 0, val saturation: Int = 0, val warmth: Int = 0, val lut: EffectFile? = null) {
    init {
        require(listOf(brightness, contrast, saturation, warmth).all { it in -100..100 }) { "bad look $this" }
    }

    val isNone: Boolean get() = this == NONE

    /**
     * Warmth, brightness, contrast and saturation as one change of RGB (from 0 to 1): rgb · m + add, by columns as a 4 × 4
     * matrix. The same as adjust() in C++; Rec. 709 decides the weights of the colors in the brightness.
     */
    fun matrix(): FloatArray {
        fun adjust(c: DoubleArray) {
            val warm = warmth / 100.0 * 0.1
            val bright = brightness / 200.0
            val k = Math.pow(4.0, contrast / 100.0)
            val s = 1 + saturation / 100.0
            c[0] += warm
            c[2] -= warm
            for (i in 0..2) c[i] = (c[i] + bright - 0.5) * k + 0.5
            val y = 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]
            for (i in 0..2) c[i] = y + (c[i] - y) * s
        }
        val zero = DoubleArray(3).also(::adjust)
        return FloatArray(16).also { m ->
            for (i in 0..2) {
                val one = DoubleArray(3).also { it[i] = 1.0 }.also(::adjust)
                for (j in 0..2) m[i * 4 + j] = (one[j] - zero[j]).toFloat()
                m[12 + i] = zero[i].toFloat()
            }
            m[15] = 1f
        }
    }

    companion object {
        val NONE = Grade()
    }
}

/** How an area is hidden. The order matches the native enum. */
enum class Hiding(val label: String) { Blur("Blur"), Pixelate("Squares"), Fill("Fill from the edges") }

/** Where the middle of an area that follows something is at the time [us] of its video, in shares of the picture. */
data class PathStep(val us: Long, val x: Double, val y: Double)

/**
 * A part of the picture that nobody shall see, in shares of the picture as players show it, before the user turns it. With a
 * [path], it follows something that moves: at each time it stands where the last step before says, and before the first step
 * at the first one.
 */
data class Area(
    val left: Double, val top: Double, val width: Double, val height: Double, val how: Hiding = Hiding.Blur, val path: List<PathStep> = emptyList(),
    /** When it is hidden (G1). */
    val span: Span = Span.ALWAYS,
) {
    init {
        require(width >= SMALLEST && height >= SMALLEST && left >= -0.00001 && top >= -0.00001 && left + width <= 1.00001 && top + height <= 1.00001) { "bad area $this" }
        require(path.zipWithNext().all { (a, b) -> a.us < b.us } && path.all { it.x in -1.0..2.0 && it.y in -1.0..2.0 }) { "bad path" }
    }

    /** Where it is at the time [us] of its video, without its path. The same as Area::at() in C++. */
    fun at(us: Long): Area {
        if (path.isEmpty()) return this
        val step = path.lastOrNull { it.us <= us } ?: path.first()
        return copy(left = (step.x - width / 2).coerceIn(0.0, 1 - width), top = (step.y - height / 2).coerceIn(0.0, 1 - height), path = emptyList())
    }

    /** The area after the user put it at [box] at the time [us]: its path moves with it. */
    fun placed(us: Long, box: Area): Area {
        if (path.isEmpty()) return box.copy(how = how, span = span)
        val now = at(us)
        val dx = box.left + box.width / 2 - (now.left + now.width / 2)
        val dy = box.top + box.height / 2 - (now.top + now.height / 2)
        return box.copy(how = how, span = span, path = path.map { it.copy(x = (it.x + dx).coerceIn(-1.0, 2.0), y = (it.y + dy).coerceIn(-1.0, 2.0)) })
    }

    /** Where it lies in the picture after the effects' turn and change of sides, as [Effects.wholeSize]. The same as turnedArea() in C++. */
    fun turned(effects: Effects): Area = rotated(effects.turn).let { if (effects.mirrored) it.mirrored() else it }.let { if (effects.flipped) it.flipped() else it }

    /** The area that [turned] makes this one. */
    fun unturned(effects: Effects): Area = (if (effects.flipped) flipped() else this).let { if (effects.mirrored) it.mirrored() else it }.rotated((360 - effects.turn) % 360)

    private fun rotated(turn: Int) = when (turn) {
        90 -> copy(left = (1 - top - height).coerceAtLeast(0.0), top = left, width = height, height = width)
        180 -> copy(left = (1 - left - width).coerceAtLeast(0.0), top = (1 - top - height).coerceAtLeast(0.0))
        270 -> copy(left = top, top = (1 - left - width).coerceAtLeast(0.0), width = height, height = width)
        else -> this
    }
    private fun mirrored() = copy(left = (1 - left - width).coerceAtLeast(0.0))
    private fun flipped() = copy(top = (1 - top - height).coerceAtLeast(0.0))

    companion object {
        const val SMALLEST = 0.01
    }
}

/** The times of the video in which something is seen: from the frame that starts at [startUs] to the one at [endUs]. Null is the start or the end of the segment. */
data class Span(val startUs: Long? = null, val endUs: Long? = null) {
    init {
        require((startUs ?: 0) >= 0 && (endUs ?: Long.MAX_VALUE) >= (startUs ?: 0)) { "bad span $this" }
    }

    fun has(timeUs: Long) = timeUs >= (startUs ?: Long.MIN_VALUE) && timeUs <= (endUs ?: Long.MAX_VALUE)

    companion object {
        val ALWAYS = Span()
    }
}

/** A picture on top, such as a logo, with its place and width in shares of the output. It keeps the shape [aspect] (width / height) of the picture. */
data class Overlay(val file: EffectFile, val aspect: Double, val left: Double, val top: Double, val width: Double, val opacity: Int = 100, val span: Span = Span.ALWAYS) {
    init {
        require(aspect > 0 && width in 0.01..4.0 && left in -4.0..4.0 && top in -4.0..4.0 && opacity in 0..100) { "bad picture $this" }
    }

    /** Its height in shares of an output of this shape. */
    fun heightIn(size: PictureSize) = width * size.width / size.height / aspect
}

/** What is drawn. The order matches the native enum. */
enum class Figure(val label: String) { Line("Line"), Arrow("Arrow"), Box("Box"), Oval("Oval"), Free("By hand") }

/** A point on the output, in shares of its width and height. */
data class Point(val x: Double, val y: Double)

/** A line, an arrow, a box, an oval or a line by hand on the output, which stays editable. [thickness] is in thousandths of its shorter side. */
data class Drawing(val figure: Figure, val points: List<Point>, val color: Int = Fade.WHITE, val thickness: Int = 8, val span: Span = Span.ALWAYS) {
    init {
        require(points.size in 2..MOST_POINTS && points.all { it.x in -1.0..2.0 && it.y in -1.0..2.0 } && color in 0..Fade.WHITE && thickness in 1..100) { "bad drawing" }
        require(figure == Figure.Free || points.size == 2) { "bad drawing" }
    }

    companion object {
        const val MOST_POINTS = 500
    }
}

/** What is around text so that it can be read on any picture. The order matches the native enum. */
enum class TitleEdge(val label: String) { None("Nothing"), Outline("Outline"), Box("Box") }

/**
 * Text in the picture, such as a title, drawn by libass with the app's font. [x] and [y] are the point that [align] names, in shares
 * of the output; [align] counts as on a phone's keys: 1 is the lower left corner, 5 the middle, 9 the upper right corner. [size] is
 * the height of a line in thousandths of the output's height.
 */
data class Title(
    val text: String, val x: Double = 0.5, val y: Double = 0.9, val align: Int = 2, val size: Int = 60, val color: Int = Fade.WHITE,
    val edge: TitleEdge = TitleEdge.Outline, val span: Span = Span.ALWAYS,
) {
    init {
        require(text.isNotBlank() && text.length <= MOST_CHARACTERS && align in 1..9 && size in 10..500 && color in 0..Fade.WHITE) { "bad text" }
        require(x in -1.0..2.0 && y in -1.0..2.0) { "bad place of text" }
    }

    companion object {
        const val MOST_CHARACTERS = 2000
    }
}

/**
 * Subtitles drawn into the picture: the text track [track] of the segment's video, or a file of its own, as UTF-8. [size] is in percent
 * of what they say. Times of a file count as for one that is added to the export.
 */
data class Burn(val track: Int = -1, val file: EffectFile? = null, val size: Int = 100) {
    init {
        require((track >= 0) != (file != null) && size in 25..400) { "bad subtitles $this" }
    }
}

/**
 * What is done to the picture of a segment. All times are those of its video, so a cut never changes how a frame looks. The
 * order is always the same, whatever the user sets first: deinterlace, denoise, hidden areas, colors, turn, change of sides,
 * straighten, crop, zoom, fit into the output, sharpen, pictures and drawings, text and subtitles, fades.
 */
data class Effects(
    /** Clockwise, in addition to what players do: 0, 90, 180 or 270. After that, left and right or top and bottom change places. */
    val turn: Int = 0, val mirrored: Boolean = false, val flipped: Boolean = false,
    val crop: Crop? = null, val fill: Fill = Fill.Borders,
    val fadeIn: Fade? = null, val fadeOut: Fade? = null,
    /** Clockwise around the middle, in tenths of a degree, to straighten the picture. The crop counts in the picture after that. */
    val tilt: Int = 0,
    /** What borders show: a color, or the picture itself, large and blurred. */
    val border: Int = Fade.BLACK, val blurred: Boolean = false,
    val zoom: Zoom? = null,
    /** Makes whole pictures of interlaced ones. */
    val deinterlaced: Boolean = false,
    val grade: Grade = Grade.NONE,
    /** How strong, from 0 for none to 100. */
    val denoise: Int = 0, val sharpen: Int = 0,
    val hidden: List<Area> = emptyList(),
    val pictures: List<Overlay> = emptyList(),
    val drawings: List<Drawing> = emptyList(),
    val titles: List<Title> = emptyList(),
    val subtitles: Burn? = null,
    /** How each frame of the video moves so that the picture stays steady, as the stabilizer found it (G2). */
    val steady: EffectFile? = null,
) {
    init {
        require(turn in 0..270 && turn % 90 == 0) { "bad turn $turn" }
        require(tilt in -MOST_TILT..MOST_TILT && border in 0..Fade.WHITE) { "bad tilt $tilt or border $border" }
        require(denoise in 0..100 && sharpen in 0..100 && hidden.size <= MOST_ITEMS && pictures.size <= MOST_ITEMS && drawings.size <= MOST_ITEMS && titles.size <= MOST_ITEMS) { "bad effects" }
    }

    /** The picture before the crop. */
    fun wholeSize(info: VideoInfo): PictureSize = info.seenSize.turned(turn)

    /** Whether empty corners may be seen. */
    fun showsCorners(info: VideoInfo): Boolean = showsMoreThan(Crop.of(wholeSize(info)), info)

    /** Whether the angle brings something into view that is not in this [area] of the picture. */
    private fun showsMoreThan(area: Crop, info: VideoInfo): Boolean {
        if (tilt == 0) return false
        val whole = wholeSize(info)
        val c = crop ?: Crop.of(whole)
        val angle = tilt * PI / 1800
        return listOf(c.left, c.left + c.width).any { x -> listOf(c.top, c.top + c.height).any { y ->
            val dx = x - whole.width / 2.0
            val dy = y - whole.height / 2.0
            val x1 = dx * cos(angle) + dy * sin(angle) + whole.width / 2.0
            val y1 = dy * cos(angle) - dx * sin(angle) + whole.height / 2.0
            x1 < area.left || x1 > area.left + area.width || y1 < area.top || y1 > area.top + area.height
        } }
    }

    /** Turned by this many tenths of a degree in all. If empty corners would be seen, it is cropped to a part without them, unless they may stay. */
    fun straightened(tilt: Int, info: VideoInfo, keepsCorners: Boolean = false): Effects {
        val whole = wholeSize(info)
        val bare = crop?.bare
        val area = bare ?: Crop.of(whole)
        // What was cut off only because of the angle comes back with another one.
        val own = crop.takeUnless { this.tilt != 0 && it == Crop.within(whole, this.tilt, area.size, area).copy(bare = bare) } ?: bare?.copy(bare = bare)
        val next = copy(tilt = tilt, crop = own)
        return if (keepsCorners || !next.showsMoreThan(area, info)) next else next.copy(crop = Crop.within(whole, tilt, own?.size ?: whole, area).copy(bare = bare))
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
            if (tilt != 0) add("straighten")
            if (crop != null) add("crop")
            if (zoom != null) add("zoom")
            if (deinterlaced) add("deinterlace")
            if (fill != Fill.Borders) add("fit")
            if (fadeIn != null || fadeOut != null) add("fade")
            if (denoise > 0) add("denoise")
            if (steady != null) add("stabilize")
            if (hidden.isNotEmpty()) add("hidden areas")
            if (grade.copy(lut = null) != Grade.NONE) add("colors")
            if (grade.lut != null) add("LUT")
            if (sharpen > 0) add("sharpen")
            if (pictures.isNotEmpty()) add("pictures on top")
            if (drawings.isNotEmpty()) add("drawings")
            if (titles.isNotEmpty()) add("text")
            if (subtitles != null) add("subtitles in the picture")
        }

    /**
     * Turned by 90 degrees more, clockwise if [right]. The picture as it is seen turns, with its crop, so what stays of it stays.
     */
    fun turnedBy(right: Boolean, info: VideoInfo): Effects {
        // Seen in a mirror, a turn goes the other way.
        val clockwise = right != (mirrored != flipped)
        val before = info.seenSize.turned(turn)
        fun ZoomPart.turned() = if (right) ZoomPart((1 - top - size).coerceAtLeast(0.0), left, size) else ZoomPart(top, (1 - left - size).coerceAtLeast(0.0), size)
        val next = copy(turn = (turn + if (clockwise) 90 else 270) % 360, zoom = zoom?.run { copy(start = start.turned(), end = end.turned()) })
        // The crop counts in the picture after the change of sides, where it turns as the user sees it.
        fun Crop.turned(): Crop =
            if (right) Crop(before.height - top - height, left, height, width, bare?.turned()) else Crop(top, before.width - left - width, height, width, bare?.turned())
        return next.copy(crop = crop?.turned())
    }

    /** With left and right, or top and bottom, in each other's place, and the same part of the picture as before. */
    fun swapped(sideways: Boolean, info: VideoInfo): Effects {
        val all = info.seenSize.turned(turn)
        fun ZoomPart.swapped() = if (sideways) copy(left = (1 - left - size).coerceAtLeast(0.0)) else copy(top = (1 - top - size).coerceAtLeast(0.0))
        // In a mirror, it leans the other way.
        val next = copy(tilt = -tilt, zoom = zoom?.run { copy(start = start.swapped(), end = end.swapped()) })
        fun Crop.swapped(): Crop =
            if (sideways) copy(left = all.width - left - width, bare = bare?.swapped()) else copy(top = all.height - top - height, bare = bare?.swapped())
        return if (sideways) next.copy(mirrored = !mirrored, crop = crop?.swapped()) else next.copy(flipped = !flipped, crop = crop?.swapped())
    }

    /** One effect in each line, for Effects::parse() in C++. */
    internal fun toNative(): String = buildList {
        if (turn != 0) add("turn $turn")
        if (mirrored) add("mirror")
        if (flipped) add("flip")
        if (deinterlaced) add("deinterlace")
        if (tilt != 0) add("tilt $tilt")
        crop?.run { add("crop $left $top $width $height") }
        zoom?.run { add("zoom $startUs $endUs " + listOf(start, end).joinToString(" ") { "${it.left} ${it.top} ${it.size}" }) }
        if (border != Fade.BLACK) add("border $border")
        if (blurred) add("blur")
        if (fill != Fill.Borders) add("fill ${fill.ordinal}")
        fadeIn?.run { add("fadein $startUs $endUs $color") }
        fadeOut?.run { add("fadeout $startUs $endUs $color") }
        if (denoise > 0) add("denoise $denoise")
        if (sharpen > 0) add("sharpen $sharpen")
        grade.run { if (copy(lut = null) != Grade.NONE) add("look $brightness $contrast $saturation $warmth") }
        grade.lut?.let { add("lut ${it.file.path}") }
        fun Span.native() = "${startUs ?: -1} ${endUs ?: -1}"
        for (a in hidden) add("hide ${a.how.ordinal} ${a.span.native()} ${a.left} ${a.top} ${a.width} ${a.height}")
        hidden.forEachIndexed { i, a -> if (a.path.isNotEmpty()) add("path $i " + a.path.joinToString(" ") { "${it.us} ${it.x} ${it.y}" }) }
        for (p in pictures) add("picture ${p.opacity} ${p.span.native()} ${p.left} ${p.top} ${p.width} ${p.file.file.path}")
        for (d in drawings) add("draw ${d.figure.ordinal} ${d.color} ${d.thickness} ${d.span.native()} " + d.points.joinToString(" ") { "${it.x} ${it.y}" })
        // The text in one line: backslashes and line breaks as \\ and \n.
        for (t in titles) add("text ${t.align} ${t.x} ${t.y} ${t.size} ${t.color} ${t.edge.ordinal} ${t.span.native()} " +
            t.text.replace("\\", "\\\\").replace("\r\n", "\n").replace('\r', '\n').replace("\n", "\\n"))
        subtitles?.run { add(if (file != null) "subtitlefile $size ${file.file.path}" else "subtitles $size $track") }
        steady?.let { add("steady ${it.file.path}") }
    }.joinToString("\n")

    /** Only what is not as usual. */
    internal fun toJson(): JSONObject = JSONObject().apply {
        if (turn != 0) put("turn", turn)
        if (mirrored) put("mirrored", true)
        if (flipped) put("flipped", true)
        crop?.let { put("crop", it.toJson().put("bare", it.bare?.toJson())) }
        if (fill != Fill.Borders) put("fill", fill.id)
        if (deinterlaced) put("deinterlaced", true)
        if (tilt != 0) put("tilt", tilt)
        if (border != Fade.BLACK) put("border", border)
        if (blurred) put("blurred", true)
        zoom?.let { put("zoom", JSONObject().put("start", it.start.toJson()).put("end", it.end.toJson()).put("startUs", it.startUs).put("endUs", it.endUs)) }
        fadeIn?.let { put("fadeIn", it.toJson()) }
        fadeOut?.let { put("fadeOut", it.toJson()) }
        if (!grade.isNone) put("grade", JSONObject().apply {
            grade.run {
                if (brightness != 0) put("brightness", brightness)
                if (contrast != 0) put("contrast", contrast)
                if (saturation != 0) put("saturation", saturation)
                if (warmth != 0) put("warmth", warmth)
                lut?.let { put("lut", it.toJson()) }
            }
        })
        if (denoise != 0) put("denoise", denoise)
        if (sharpen != 0) put("sharpen", sharpen)
        if (hidden.isNotEmpty()) put("hidden", JSONArray(hidden.map {
            JSONObject().put("left", it.left).put("top", it.top).put("width", it.width).put("height", it.height).put("how", it.how.name.lowercase())
                .putSpan(it.span).apply { if (it.path.isNotEmpty()) put("path", JSONArray(it.path.flatMap { s -> listOf(s.us, s.x, s.y) })) }
        }))
        if (pictures.isNotEmpty()) put("pictures", JSONArray(pictures.map {
            JSONObject().put("file", it.file.toJson()).put("aspect", it.aspect).put("left", it.left).put("top", it.top).put("width", it.width).put("opacity", it.opacity).putSpan(it.span)
        }))
        if (drawings.isNotEmpty()) put("drawings", JSONArray(drawings.map { d ->
            JSONObject().put("figure", d.figure.name.lowercase()).put("color", d.color).put("thickness", d.thickness).putSpan(d.span)
                .put("points", JSONArray(d.points.flatMap { listOf(it.x, it.y) }))
        }))
        if (titles.isNotEmpty()) put("titles", JSONArray(titles.map { t ->
            JSONObject().put("text", t.text).put("x", t.x).put("y", t.y).put("align", t.align).put("size", t.size).put("color", t.color)
                .put("edge", t.edge.name.lowercase()).putSpan(t.span)
        }))
        steady?.let { put("steady", it.toJson()) }
        subtitles?.let { b -> put("subtitles", JSONObject().put("size", b.size).apply { if (b.file != null) put("file", b.file.toJson()) else put("track", b.track) }) }
    }

    companion object {
        val NONE = Effects()
        const val MOST_TILT = 450
        /** Of hidden areas, pictures, drawings and texts each. */
        const val MOST_ITEMS = 50

        private fun JSONObject.putSpan(span: Span) = apply {
            span.startUs?.let { put("startUs", it) }
            span.endUs?.let { put("endUs", it) }
        }
        private fun JSONObject.span() = Span(if (has("startUs")) getLong("startUs") else null, if (has("endUs")) getLong("endUs") else null)
        private inline fun <reified E : Enum<E>> JSONObject.enumOf(key: String): E =
            enumValues<E>().find { it.name.lowercase() == getString(key) } ?: throw JSONException("unknown $key")
        private fun <T> JSONObject.list(key: String, item: JSONObject.() -> T): List<T> =
            optJSONArray(key)?.let { a -> List(a.length()) { a.getJSONObject(it).item() } } ?: emptyList()

        private val Fill.id get() = name.lowercase()
        private fun Crop.toJson() = JSONObject().put("left", left).put("top", top).put("width", width).put("height", height)
        private fun JSONObject.toCrop() = Crop(getInt("left"), getInt("top"), getInt("width"), getInt("height"))
        private fun ZoomPart.toJson() = JSONObject().put("left", left).put("top", top).put("size", size)
        private fun Fade.toJson() = JSONObject().put("startUs", startUs).put("endUs", endUs).put("color", color).apply { if (!sound) put("sound", false) }

        internal fun fromJson(json: JSONObject): Effects = json.run {
            fun fade(name: String) = optJSONObject(name)?.run { Fade(getLong("startUs"), getLong("endUs"), getInt("color"), optBoolean("sound", true)) }
            Effects(
                optInt("turn"), optBoolean("mirrored"), optBoolean("flipped"),
                optJSONObject("crop")?.run { toCrop().copy(bare = optJSONObject("bare")?.toCrop()) },
                if (has("fill")) Fill.entries.find { it.id == getString("fill") } ?: throw JSONException("unknown fill") else Fill.Borders,
                fade("fadeIn"), fade("fadeOut"), optInt("tilt"), optInt("border"), optBoolean("blurred"),
                optJSONObject("zoom")?.run {
                    fun part(name: String) = getJSONObject(name).run { ZoomPart(getDouble("left"), getDouble("top"), getDouble("size")) }
                    Zoom(part("start"), part("end"), getLong("startUs"), getLong("endUs"))
                },
                optBoolean("deinterlaced"),
                optJSONObject("grade")?.run { Grade(optInt("brightness"), optInt("contrast"), optInt("saturation"), optInt("warmth"), optJSONObject("lut")?.toFile()) } ?: Grade.NONE,
                optInt("denoise"), optInt("sharpen"),
                list("hidden") {
                    val steps = optJSONArray("path") ?: JSONArray()
                    if (steps.length() % 3 != 0) throw JSONException("bad path")
                    Area(getDouble("left"), getDouble("top"), getDouble("width"), getDouble("height"), enumOf("how"),
                        List(steps.length() / 3) { PathStep(steps.getLong(3 * it), steps.getDouble(3 * it + 1), steps.getDouble(3 * it + 2)) }, span())
                },
                list("pictures") { Overlay(getJSONObject("file").toFile(), getDouble("aspect"), getDouble("left"), getDouble("top"), getDouble("width"), getInt("opacity"), span()) },
                list("drawings") {
                    val numbers = getJSONArray("points")
                    if (numbers.length() % 2 != 0) throw JSONException("odd points")
                    Drawing(enumOf("figure"), List(numbers.length() / 2) { Point(numbers.getDouble(2 * it), numbers.getDouble(2 * it + 1)) }, getInt("color"), getInt("thickness"), span())
                },
                list("titles") { Title(getString("text"), getDouble("x"), getDouble("y"), getInt("align"), getInt("size"), getInt("color"), enumOf("edge"), span()) },
                optJSONObject("subtitles")?.run { Burn(if (has("file")) -1 else getInt("track"), optJSONObject("file")?.toFile(), getInt("size")) },
                optJSONObject("steady")?.toFile(),
            )
        }
    }
}

/** What becomes of the colors of an HDR main video. The engine knows these by their place. */
enum class Conversion {
    None,
    /** Normal colors (SDR), as videos have them. */
    Video,
    /** The same for a picture, such as a JPEG. */
    Picture,
}

/**
 * The finished pictures of an edit with effects: the video that decides about their colors, and their size. HDR parts of
 * a main video without HDR always get normal colors, and [conversion] is for a main video with HDR.
 */
data class OutputPicture(val main: Footage, val size: PictureSize, val conversion: Conversion = Conversion.None) {
    val isHdr: Boolean get() = main.info.isHdr && conversion == Conversion.None
}

/** The finished pictures for a file that cannot hold HDR, such as a JPEG. Null, for frames as they are, stays null for a [main] video without HDR. */
fun OutputPicture?.withoutHdr(main: Footage): OutputPicture? =
    if (main.info.isHdr) (this ?: OutputPicture(main, Effects.NONE.sizeOf(main.info))).copy(conversion = Conversion.Picture) else this

/** How a frame gets its finished picture. */
data class Finish(val effects: Effects, val output: OutputPicture)
