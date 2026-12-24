// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.avidmuxport.engine.Crop
import app.avidmuxport.engine.Effects
import app.avidmuxport.engine.Fill
import app.avidmuxport.engine.Finish
import app.avidmuxport.engine.OutputPicture
import app.avidmuxport.engine.PictureSize
import app.avidmuxport.engine.Segment
import app.avidmuxport.engine.SourceFrame
import app.avidmuxport.engine.Zoom
import app.avidmuxport.engine.ZoomPart
import kotlin.math.abs

/** What the user sets with a finger on the picture. */
enum class Adjust(val label: String) { Crop("Crop"), ZoomStart("At the start"), ZoomEnd("At the end") }

/** What is being adjusted, for which frames, and whether the frame keeps its shape then. */
data class Adjusting(val what: Adjust, val reach: Reach, val keepsShape: Boolean = false)

private val EditorState.segment: Segment get() = draft!!.timeline.run { segments[segmentAt(draft!!.frame)] }

/** The size of the picture that the user chooses a part of. */
private fun EditorState.wholeOf(what: Adjust): PictureSize = segment.run {
    when {
        what == Adjust.Crop -> effects.wholeSize(source.info)
        effects.fill == Fill.Cut -> draft!!.run { canvas ?: usualSize(main!!.source) }
        else -> effects.sizeOf(source.info)
    }
}

/** The part that is chosen now. */
private fun EditorState.partOf(what: Adjust): Crop {
    val whole = wholeOf(what)
    val effects = segment.effects
    return when (what) {
        Adjust.Crop -> effects.crop ?: Crop.of(whole)
        Adjust.ZoomStart -> effects.zoom?.start.toCrop(whole)
        Adjust.ZoomEnd -> effects.zoom?.end.toCrop(whole)
    }
}

private fun ZoomPart?.toCrop(whole: PictureSize): Crop = if (this == null) Crop.of(whole) else {
    fun even(share: Double, all: Int) = (share * all / 2 + 0.5).toInt() * 2
    val width = even(size, whole.width).coerceIn(Crop.SMALLEST, whole.width)
    val height = even(size, whole.height).coerceIn(Crop.SMALLEST, whole.height)
    Crop(even(left, whole.width).coerceIn(0, whole.width - width), even(top, whole.height).coerceIn(0, whole.height - height), width, height)
}

/** The same part of a picture with another size. */
fun Crop.of(from: PictureSize, to: PictureSize): Crop = if (from == to) this else {
    fun even(length: Int, before: Int, now: Int) = (length.toDouble() * now / before / 2 + 0.5).toInt() * 2
    val w = even(width, from.width, to.width).coerceIn(Crop.SMALLEST, to.width)
    val h = even(height, from.height, to.height).coerceIn(Crop.SMALLEST, to.height)
    Crop(even(left, from.width, to.width).coerceIn(0, to.width - w), even(top, from.height, to.height).coerceIn(0, to.height - h), w, h)
}

fun Crop.toZoomPart(whole: PictureSize): ZoomPart {
    val size = maxOf(width.toDouble() / whole.width, height.toDouble() / whole.height).coerceIn(ZoomPart.SMALLEST, 1.0)
    return ZoomPart((left.toDouble() / whole.width).coerceIn(0.0, 1 - size), (top.toDouble() / whole.height).coerceIn(0.0, 1 - size), size)
}

/** The current frame, or while the user adjusts something on the picture, all of what can be chosen from. */
val EditorState.wantedPicture: SourceFrame?
    get() {
        val how = adjusting ?: return currentFrame
        val draft = draft ?: return null
        val now = segment.effects
        val shown = if (how.what == Adjust.Crop) Effects(now.turn, now.mirrored, now.flipped, tilt = now.tilt, deinterlaced = now.deinterlaced)
            else now.copy(zoom = null, fadeIn = null, fadeOut = null)
        return draft.timeline.sourceFrame(draft.frame).copy(finish = Finish(shown, OutputPicture(main!!.source, wholeOf(how.what))))
    }

/** With the part that the user has set on the picture. */
fun EditorViewModel.setPart(part: Crop) {
    val s = state.value
    val how = s.adjusting ?: return
    val draft = s.draft ?: return
    val whole = s.wholeOf(how.what)
    val (frames, only) = draft.framesIn(how.reach)
    if (how.what == Adjust.Crop) changeEffects(frames, only) {
        // Another video of the marked part can have another size.
        val own = it.effects.wholeSize(it.source.info)
        it.effects.copy(crop = part.of(whole, own).takeUnless { c -> c == Crop.of(own) })
    } else {
        val zoom: Zoom? = s.segment.effects.zoom
        val new = part.toZoomPart(whole)
        changeZoom(
            frames, only, if (how.what == Adjust.ZoomStart) new else zoom?.start ?: ZoomPart.ALL,
            if (how.what == Adjust.ZoomEnd) new else zoom?.end ?: ZoomPart.ALL,
        )
    }
}

/** A frame over the picture whose corners, sides and middle can be dragged. What it leaves out is dark. */
@Composable
fun BoxScope.AdjustFrame(state: EditorState, onSet: (Crop) -> Unit) {
    val how = state.adjusting ?: return
    // The picture may still be on its way.
    if (state.pictureFrame != state.wantedPicture) return
    val whole = state.wholeOf(how.what)
    val now = state.partOf(how.what)
    var part by remember(now, whole) { mutableStateOf(now) }
    val set by rememberUpdatedState(onSet)
    // The visible part of a zoom has the shape of the picture.
    val aspect = if (how.what != Adjust.Crop) whole.aspect else if (how.keepsShape) now.size.aspect else null
    Canvas(
        Modifier.matchParentSize().semantics {
            contentDescription = "The part that stays. Drag its corners, sides or middle"
            stateDescription = "${part.size}, ${part.left} from the left, ${part.top} from the top"
        }.pointerInput(now, whole, aspect) {
            var side = 0
            var edge = 0
            var start = now
            var moved = Offset.Zero
            detectDragGestures(
                onDragStart = { at ->
                    start = part
                    moved = Offset.Zero
                    val box = part.on(size.width.toFloat(), size.height.toFloat(), whole)
                    // A side can be taken from inside and outside, but the middle of a small frame has to stay free.
                    fun grip(x: Float, low: Float, high: Float): Int {
                        val reach = minOf(36.dp.toPx(), (high - low) / 3)
                        return if (abs(x - low) < reach || x < low) -1 else if (abs(x - high) < reach || x > high) 1 else 0
                    }
                    side = grip(at.x, box.left, box.right)
                    edge = grip(at.y, box.top, box.bottom)
                },
                onDragEnd = { set(part) },
                onDragCancel = { part = now },
            ) { change, by ->
                change.consume()
                moved += by
                part = start.dragged(side, edge, moved.x.toDouble() / size.width * whole.width, moved.y.toDouble() / size.height * whole.height, whole, aspect)
            }
        },
    ) {
        val box = part.on(size.width, size.height, whole)
        val dark = Color.Black.copy(alpha = 0.6f)
        drawRect(dark, Offset.Zero, Size(size.width, box.top))
        drawRect(dark, Offset(0f, box.bottom), Size(size.width, size.height - box.bottom))
        drawRect(dark, Offset(0f, box.top), Size(box.left, box.height))
        drawRect(dark, Offset(box.right, box.top), Size(size.width - box.right, box.height))
        val thin = 1.dp.toPx()
        for (i in 1..2) {
            val x = box.left + box.width * i / 3
            val y = box.top + box.height * i / 3
            drawLine(Color.White.copy(alpha = 0.5f), Offset(x, box.top), Offset(x, box.bottom), thin)
            drawLine(Color.White.copy(alpha = 0.5f), Offset(box.left, y), Offset(box.right, y), thin)
        }
        drawRect(Color.White, box.topLeft, box.size, style = Stroke(2 * thin))
        val long = minOf(20.dp.toPx(), box.width / 3, box.height / 3)
        for (x in listOf(box.left, box.right)) for (y in listOf(box.top, box.bottom)) {
            drawLine(Color.White, Offset(x, y), Offset(if (x == box.left) x + long else x - long, y), 5 * thin)
            drawLine(Color.White, Offset(x, y), Offset(x, if (y == box.top) y + long else y - long), 5 * thin)
        }
    }
}

private fun Crop.on(width: Float, height: Float, whole: PictureSize): Rect {
    val x = width / whole.width
    val y = height / whole.height
    return Rect(left * x, top * y, (left + this.width) * x, (top + this.height) * y)
}
