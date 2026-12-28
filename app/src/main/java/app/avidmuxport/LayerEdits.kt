// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import app.avidmuxport.engine.Box
import app.avidmuxport.engine.Draft
import app.avidmuxport.engine.Layer
import app.avidmuxport.engine.LayerContent
import app.avidmuxport.engine.LayerPicture
import app.avidmuxport.engine.LayerTrack
import app.avidmuxport.engine.Moving
import app.avidmuxport.engine.Placing
import app.avidmuxport.engine.PictureSize

/** The track and the place on it of this layer, or null if it is gone. */
fun Draft.placeOf(layer: Layer): Pair<Int, Int>? {
    layers.forEachIndexed { t, track -> track.layers.indexOf(layer).let { if (it >= 0) return t to it } }
    return null
}

private fun LayerTrack.isFree(layer: Layer) = !locked && layers.none { it.startUs < layer.endUs && layer.startUs < it.endUs }

/** Without tracks that hold nothing and have nothing switched on. */
private fun List<LayerTrack>.tidy() = filter { it != LayerTrack() }

/** With this layer on top of all others, or below all of them. Null if there is no room for another track. */
fun Draft.withAdded(layer: Layer, below: Boolean = false): Draft? {
    val at = if (below) 0 else layers.lastIndex
    val track = layers.getOrNull(at)
    if (track != null && track.isFree(layer)) return withLayers(at) { it + layer }
    if (layers.size >= LayerTrack.MOST) return null
    val new = LayerTrack(listOf(layer))
    return copy(layers = if (below) listOf(new) + layers else layers + new)
}

/** With [new] in place of [old], or without [old]. Null if the track is locked, or another layer there would be seen at once with [new]. */
fun Draft.replaced(old: Layer, new: Layer?): Draft? {
    val (t, _) = placeOf(old) ?: return null
    val changed = withLayers(t) { all -> all - old + listOfNotNull(new) } ?: return null
    return changed.copy(layers = changed.layers.tidy())
}

/** With this layer one step further up, or down. Null if it cannot go there. */
fun Draft.raised(layer: Layer, up: Boolean): Draft? {
    val (t, _) = placeOf(layer) ?: return null
    val source = layers[t]
    val next = t + if (up) 1 else -1
    if (source.locked || source.layers.size == 1 && next !in layers.indices) return null
    val tracks = layers.toMutableList()
    tracks[t] = source.copy(layers = source.layers - layer)
    val target = tracks.getOrNull(next)
    if (target != null && target.isFree(layer)) tracks[next] = target.copy(layers = (target.layers + layer).sortedBy { it.startUs })
    else {
        // A track of its own, beyond the one that is in the way.
        tracks.add(if (up) minOf(t + 2, tracks.size) else maxOf(t - 1, 0), LayerTrack(listOf(layer)))
    }
    return tracks.tidy().takeIf { it.size <= LayerTrack.MOST }?.let { copy(layers = it) }
}

/** With one track switched on or off. This is allowed for a locked one, as that is how it is unlocked. */
fun Draft.withTrack(track: Int, change: (LayerTrack) -> LayerTrack): Draft = copy(layers = layers.mapIndexed { i, t -> if (i == track) change(t) else t }.tidy())

/** The same movement with the value at [timeUs] changed to [value]. */
fun Moving.with(value: Double, timeUs: Long, range: ClosedFloatingPointRange<Double>): Moving {
    val by = value - at(timeUs)
    return Moving(points.map { it.copy(value = (it.value + by).coerceIn(range)) })
}

fun Layer.moved(x: Double, y: Double, timeUs: Long): Layer = copy(
    style = style.copy(placing = style.placing.run { copy(x = this.x.with(x, timeUs, Placing.PLACES), y = this.y.with(y, timeUs, Placing.PLACES)) }),
)

fun Layer.scaled(scale: Double, timeUs: Long): Layer = copy(style = style.copy(placing = style.placing.run { copy(scale = this.scale.with(scale.coerceIn(Placing.SCALES), timeUs, Placing.SCALES)) }))

/** With another length. A video ends with a frame, and not after its source does. */
fun Layer.withLength(lengthUs: Long): Layer {
    val length = lengthUs.coerceIn(1, Layer.LONGEST_US)
    return copy(
        content = when (val c = content) {
            is LayerContent.Video -> {
                val s = c.segment
                if (s.motion.holdUs > 0) c.copy(segment = s.copy(motion = s.motion.copy(holdUs = length)))
                else {
                    val whole = if (s.motion.reversed) 0..s.frames.last else s.frames.first..<s.source.index.count
                    val k = s.copy(frames = whole).indexAt(length - 1)
                    c.copy(segment = s.copy(frames = if (s.motion.reversed) whole.last - k..whole.last else whole.first..whole.first + k, dropUs = 0))
                }
            }
            is LayerContent.Image -> c.copy(lengthUs = length)
            is LayerContent.Animation -> c.copy(lengthUs = length)
            is LayerContent.Text -> c.copy(lengthUs = length)
        },
    )
}

/** Width and height at a scale of 1, in shares of the [output]. Not on the main thread. */
fun LayerContent.sizeIn(output: PictureSize): Pair<Double, Double> {
    val size = if (this is LayerContent.Video) segment.effects.sizeOf(segment.source.info) else LayerPicture(this, output).use { PictureSize(it.width, it.height) }
    // Text has the size that it says, everything else is fitted into the output.
    if (this is LayerContent.Text) return size.width.toDouble() / output.width to size.height.toDouble() / output.height
    val fit = minOf(output.width.toDouble() / size.width, output.height.toDouble() / size.height)
    return size.width * fit / output.width to size.height * fit / output.height
}

enum class SplitKind(val label: String) { Columns("Side by side"), Rows("Top and bottom"), Grid("Grid of four") }

/** How the output is shared: [borders] are those between the parts, in shares of the width or height. A grid has one of each. */
data class Split(val kind: SplitKind, val borders: List<Double>) {
    fun cells(): List<Box> = when (kind) {
        SplitKind.Grid -> {
            val (x, y) = borders
            listOf(Box(0.0, 0.0, x, y), Box(x, 0.0, 1 - x, y), Box(0.0, y, x, 1 - y), Box(x, y, 1 - x, 1 - y))
        }
        else -> (listOf(0.0) + borders + 1.0).zipWithNext { a, b -> if (kind == SplitKind.Columns) Box(a, 0.0, b - a, 1.0) else Box(0.0, a, 1.0, b - a) }
    }

    /** With one border moved, between its neighbors. */
    fun moved(border: Int, to: Double): Split {
        val low = if (kind == SplitKind.Grid) 0.0 else borders.getOrElse(border - 1) { 0.0 }
        val high = if (kind == SplitKind.Grid) 1.0 else borders.getOrElse(border + 1) { 1.0 }
        return copy(borders = borders.mapIndexed { i, b -> if (i == border) to.coerceIn(low + NARROWEST, high - NARROWEST) else b })
    }

    companion object {
        private const val NARROWEST = 0.1

        fun even(kind: SplitKind, parts: Int) = Split(kind, if (kind == SplitKind.Grid) listOf(0.5, 0.5) else List(parts - 1) { (it + 1.0) / parts })
    }
}

/** The layers of pictures that are there at [timeUs] and can be changed, the lowest first, at most four. */
fun Draft.splittable(timeUs: Long): List<Layer> = layers.filter { !it.locked && !it.hidden }.flatMap { it.layers }
    .filter { it.content !is LayerContent.Text && timeUs >= it.startUs && timeUs < it.endUs }.takeLast(4)

/** With this layer filling [cell], cut off at its sides or top and bottom as far as needed. [size] is that of [sizeIn]. */
fun Layer.filling(cell: Box, size: Pair<Double, Double>): Layer {
    val (width, height) = size
    // How large it must be to cover the cell both ways.
    val scale = maxOf(cell.width / width, cell.height / height)
    val across = (cell.width / (width * scale)).coerceIn(0.01, 1.0)
    val down = (cell.height / (height * scale)).coerceIn(0.01, 1.0)
    return copy(
        style = style.copy(
            placing = style.placing.copy(Moving(cell.left + cell.width / 2), Moving(cell.top + cell.height / 2), Moving(scale.coerceIn(Placing.SCALES)), Moving(0.0)),
            crop = Box((1 - across) / 2, (1 - down) / 2, across, down), mask = null,
        ),
    )
}
