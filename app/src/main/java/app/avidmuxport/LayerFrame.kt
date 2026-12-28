// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.avidmuxport.engine.Layer
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Where a layer snaps to: the middle and the thirds. */
private val SNAPS = listOf(1.0 / 3, 0.5, 2.0 / 3)
private const val NEAR = 0.02

private fun snapped(at: Double) = SNAPS.firstOrNull { abs(it - at) < NEAR } ?: at

/** How far fingers went since they came down. */
private data class Move(val pan: Offset = Offset.Zero, val zoom: Float = 1f)

/**
 * The guides, and the frame of the chosen layer on the picture, which one finger moves and two fingers resize. While the
 * screen is split, one finger moves a border. Each gesture becomes one change when the fingers lift.
 */
@Composable
fun BoxScope.LayerFrame(state: EditorState, onLayer: (Layer, Layer) -> Unit, onSplit: (Split) -> Unit, snap: () -> Boolean) {
    val draft = state.draft ?: return
    val main = state.main ?: return
    val output = state.output?.size ?: draft.canvas ?: draft.usualSize(main.source)
    val layer = state.layer?.takeIf { draft.placeOf(it) != null && draft.positionUs >= it.startUs && draft.positionUs < it.endUs }
    val locked = layer?.let { draft.layers[draft.placeOf(it)!!.first].locked } == true
    val measured by produceState<Pair<Layer, Pair<Double, Double>>?>(null, layer, output) {
        value = layer?.let { it to withContext(Dispatchers.IO) { it.content.sizeIn(output) } }
    }
    val box = measured?.takeIf { it.first == layer }?.second
    val split = state.split
    var move by remember(layer, split) { mutableStateOf(Move()) }
    var border by remember(split) { mutableStateOf<Pair<Int, Double>?>(null) }
    val time = if (layer == null) 0L else draft.positionUs - layer.startUs
    val shown = split?.let { s -> border?.let { s.moved(it.first, it.second) } ?: s }

    /** The layer as the fingers have it now. */
    fun moved(of: Layer): Layer {
        val placing = of.style.placing
        var x = placing.x.at(time) + move.pan.x
        var y = placing.y.at(time) + move.pan.y
        if (move.pan != Offset.Zero && snap()) {
            x = snapped(x)
            y = snapped(y)
        }
        val there = of.moved(x, y, time)
        return if (move.zoom == 1f) there else there.scaled(placing.scale.at(time) * move.zoom, time)
    }
    val drawn = layer?.let(::moved)
    // The newest ones, as a gesture goes on over several drawings of the screen.
    val now by rememberUpdatedState({
        if (split != null) border?.let { onSplit(split.moved(it.first, it.second)) }
        else if (layer != null && move != Move()) onLayer(layer, moved(layer))
        border = null
        move = Move()
    })

    Canvas(
        Modifier.matchParentSize().semantics { contentDescription = if (split != null) "Borders of the split screen" else "Layer on the picture" }
            .pointerInput(split, layer, locked) {
                if (split == null && (layer == null || locked)) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    var pan = Offset.Zero
                    var zoom = 1f
                    // The border next to the finger.
                    val grabbed = split?.run {
                        borders.indices.minByOrNull { i ->
                            val across = kind == SplitKind.Columns || kind == SplitKind.Grid && i == 0
                            abs(borders[i] - if (across) down.position.x / this@awaitEachGesture.size.width else down.position.y / this@awaitEachGesture.size.height)
                        }
                    }
                    do {
                        val event = awaitPointerEvent()
                        pan += event.calculatePan()
                        zoom *= event.calculateZoom()
                        event.changes.forEach { it.consume() }
                        // A finger that only taps changes nothing.
                        if (pan.getDistance() > viewConfiguration.touchSlop || zoom != 1f) {
                            if (split != null && grabbed != null) {
                                val across = split.kind == SplitKind.Columns || split.kind == SplitKind.Grid && grabbed == 0
                                val share = if (across) pan.x / this.size.width else pan.y / this.size.height
                                border = grabbed to split.borders[grabbed] + share
                            } else move = Move(Offset(pan.x / this.size.width, pan.y / this.size.height), zoom)
                        }
                    } while (event.changes.any { it.pressed })
                    now()
                }
            },
    ) {
        val thin = 1.dp.toPx()
        val faint = Color.White.copy(alpha = 0.4f)
        for (at in SNAPS) {
            drawLine(faint, Offset((size.width * at).toFloat(), 0f), Offset((size.width * at).toFloat(), size.height), thin)
            drawLine(faint, Offset(0f, (size.height * at).toFloat()), Offset(size.width, (size.height * at).toFloat()), thin)
        }
        // Safe for action, and inside of it safe for text.
        for (margin in listOf(0.05f, 0.1f)) drawRect(
            Color.Yellow.copy(alpha = 0.5f), Offset(size.width * margin, size.height * margin), Size(size.width * (1 - 2 * margin), size.height * (1 - 2 * margin)), style = Stroke(thin),
        )
        if (shown != null) shown.cells().forEach {
            drawRect(Color.White, Offset((it.left * size.width).toFloat(), (it.top * size.height).toFloat()), Size((it.width * size.width).toFloat(), (it.height * size.height).toFloat()), style = Stroke(3 * thin))
        }
        else if (drawn != null && box != null) {
            val placing = drawn.style.placing
            val scale = placing.scale.at(time)
            val wide = (box.first * scale * drawn.style.crop.width * size.width).toFloat()
            val high = (box.second * scale * drawn.style.crop.height * size.height).toFloat()
            val middle = Offset((placing.x.at(time) * size.width).toFloat(), (placing.y.at(time) * size.height).toFloat())
            rotate(placing.turn.at(time).toFloat(), middle) {
                drawRect(if (locked) Color.Gray else Color.Cyan, middle - Offset(wide / 2, high / 2), Size(wide, high), style = Stroke(2 * thin))
            }
        }
    }
}
