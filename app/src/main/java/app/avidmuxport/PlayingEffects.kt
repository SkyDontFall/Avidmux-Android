// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.graphics.Matrix
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbMatrix
import app.avidmuxport.engine.Crop
import app.avidmuxport.engine.Effects
import app.avidmuxport.engine.Fade
import app.avidmuxport.engine.Fill
import app.avidmuxport.engine.OutputPicture
import app.avidmuxport.engine.PictureSize
import app.avidmuxport.engine.Segment
import app.avidmuxport.engine.Timeline
import app.avidmuxport.engine.Zoom
import app.avidmuxport.engine.ZoomPart
import app.avidmuxport.engine.seenSize
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * ExoPlayer's own effects for playing an edit with effects, as the engine makes them (A3 in BUILD_PROMPT.md): turn, change of sides,
 * straightening, crop, zoom, fit into the output and fades, for each frame those of its segment. The player gives each frame the time
 * of the edit since the place where playing started, which [startUs] holds. Borders of another color than black, blurred borders,
 * deinterlacing, denoising, the stabilizer, hidden areas, LUTs, sharpening, pictures on top, drawings and the conversion of HDR are not shown;
 * [notShown] names them. The other changes of the colors are shown.
 */
@OptIn(UnstableApi::class)
class PlayingEffects(private val timeline: Timeline, private val output: OutputPicture) {
    /** The time of the edit where playing started. */
    @Volatile var startUs = 0L

    /** The part of the picture that is seen fills the frame, then the frame gets the size of the output, then the part goes to its place there. */
    val list: List<Effect> = listOf(
        MatrixTransformation { us -> placeAt(startUs + us).visible },
        Presentation.createForWidthAndHeight(output.size.width, output.size.height, Presentation.LAYOUT_STRETCH_TO_FIT),
        MatrixTransformation { us -> placeAt(startUs + us).placed },
        RgbMatrix { us, _ -> placeAt(startUs + us).colors },
    )

    /** Each frame asks three times; the effects run one after the other on one thread. */
    @Volatile private var last: Pair<Long, PlayedPlace>? = null

    private fun placeAt(editUs: Long): PlayedPlace {
        last?.let { (at, place) -> if (at == editUs) return place }
        val frame = timeline.frameAt(editUs)
        val segment = timeline.segments[timeline.segmentAt(frame)]
        val source = timeline.sourceFrame(frame).frame
        return placeOf(segment, segment.source.index.startUs(source), output.size).also { last = editUs to it }
    }

    companion object {
        /** What playing these segments does not show, as the user calls it. */
        fun notShown(segments: List<Segment>, output: OutputPicture): List<String> = buildList {
            val effects = segments.map { it.effects }
            if (effects.any { it.border != Fade.BLACK || it.blurred }) add("the color of the borders")
            if (effects.any { it.deinterlaced }) add("deinterlacing")
            if (effects.any { it.denoise > 0 }) add("denoising")
            if (effects.any { it.steady != null }) add("the stabilizer")
            if (effects.any { it.hidden.isNotEmpty() }) add("hidden areas")
            if (effects.any { it.grade.lut != null }) add("the LUT")
            if (effects.any { it.sharpen > 0 }) add("sharpening")
            if (effects.any { it.pictures.isNotEmpty() }) add("pictures on top")
            if (effects.any { it.drawings.isNotEmpty() }) add("drawings")
            if (effects.any { it.titles.isNotEmpty() }) add("text")
            if (effects.any { it.subtitles != null }) add("subtitles in the picture")
            if (segments.any { it.source.info.isHdr } && !output.isHdr) add("normal colors of HDR video")
        }
    }
}

/** For one frame: the matrices of the two steps of [PlayingEffects], and the colors, as 4 by 4 by columns. */
class PlayedPlace(val visible: Matrix, val placed: Matrix, val colors: FloatArray)

/** The same as Stage::placeOf() and Stage::faded() in C++, for a frame of [segment] at [timeUs] of its video, in an output of [size]. */
internal fun placeOf(segment: Segment, timeUs: Long, size: PictureSize): PlayedPlace {
    val effects = segment.effects
    val seen = segment.source.info.seenSize
    val whole = seen.turned(effects.turn)
    val crop = effects.crop ?: Crop.of(whole)
    var left = crop.left.toDouble()
    var top = crop.top.toDouble()
    var w = crop.width.toDouble()
    var h = crop.height.toDouble()
    var toW = size.width
    var toH = size.height
    val zoomW = toW / w
    val zoomH = toH / h
    when (effects.fill) {
        Fill.Borders -> min(zoomW, zoomH).let { zoom ->
            toW = (2 * (w * zoom / 2).roundToInt()).coerceIn(2, size.width)
            toH = (2 * (h * zoom / 2).roundToInt()).coerceIn(2, size.height)
        }
        Fill.Cut -> max(zoomW, zoomH).let { zoom ->
            val goneW = w - toW / zoom
            val goneH = h - toH / zoom
            left += goneW / 2
            top += goneH / 2
            w -= goneW
            h -= goneH
        }
        Fill.Stretch -> Unit
    }
    val part = effects.zoom?.partAt(timeUs) ?: ZoomPart.ALL
    left += part.left * w
    top += part.top * h
    w *= part.size
    h *= part.size

    val visible = Matrix().apply {
        // From the picture as the player gives it, -1 to 1 with y up, to its pixels with y down.
        setScale(seen.width / 2f, -seen.height / 2f)
        postTranslate(seen.width / 2f, seen.height / 2f)
        // Turned clockwise around its middle; then left and right or top and bottom change places.
        postRotate(effects.turn.toFloat(), seen.width / 2f, seen.height / 2f)
        postTranslate((whole.width - seen.width) / 2f, (whole.height - seen.height) / 2f)
        if (effects.mirrored) postScale(-1f, 1f, whole.width / 2f, 0f)
        if (effects.flipped) postScale(1f, -1f, 0f, whole.height / 2f)
        // Straightened: turned by the angle around the middle.
        if (effects.tilt != 0) postRotate(effects.tilt / 10f, whole.width / 2f, whole.height / 2f)
        // The part that is seen fills -1 to 1, and the rest is cut off.
        postTranslate(-left.toFloat(), -top.toFloat())
        postScale((2 / w).toFloat(), (-2 / h).toFloat())
        postTranslate(-1f, 1f)
    }
    val placeLeft = (size.width - toW) / 4 * 2
    val placeTop = (size.height - toH) / 4 * 2
    val placed = Matrix().apply {
        setScale(toW.toFloat() / size.width, toH.toFloat() / size.height)
        postTranslate((placeLeft + toW / 2f) / size.width * 2 - 1, 1 - (placeTop + toH / 2f) / size.height * 2)
    }
    return PlayedPlace(visible, placed, times(fadedAt(effects, timeUs), effects.grade.matrix()))
}

/** As Effects::Zoom::at() in C++. */
private fun Zoom.partAt(timeUs: Long): ZoomPart {
    val share = if (endUs > startUs) ((timeUs - startUs).toDouble() / (endUs - startUs)).coerceIn(0.0, 1.0) else 1.0
    fun between(a: Double, b: Double) = a + (b - a) * share
    return ZoomPart(between(start.left, end.left), between(start.top, end.top), between(start.size, end.size).coerceAtLeast(ZoomPart.SMALLEST))
}

/** Each color becomes its share of the picture and the rest of the color of the fade: first the fade in, then the fade out. */
private fun fadedAt(effects: Effects, timeUs: Long): FloatArray {
    var keep = 1.0
    val add = DoubleArray(3)
    fun apply(fade: Fade?, isIn: Boolean) {
        fade ?: return
        val done = ((timeUs - fade.startUs).toDouble() / (fade.endUs - fade.startUs)).coerceIn(0.0, 1.0)
        val share = if (isIn) done else 1 - done
        keep *= share
        for (c in 0..2) add[c] = add[c] * share + (1 - share) * (fade.color shr (16 - 8 * c) and 0xFF) / 255.0
    }
    apply(effects.fadeIn, true)
    apply(effects.fadeOut, false)
    return FloatArray(16).also {
        for (c in 0..2) {
            it[c * 5] = keep.toFloat()
            it[12 + c] = add[c].toFloat()
        }
        it[15] = 1f
    }
}

/** First [b], then [a]: both 4 × 4 by columns. */
private fun times(a: FloatArray, b: FloatArray) = FloatArray(16) { i ->
    val column = i / 4
    val row = i % 4
    (0..3).sumOf { k -> (a[k * 4 + row] * b[column * 4 + k]).toDouble() }.toFloat()
}
