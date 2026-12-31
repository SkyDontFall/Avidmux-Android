// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import app.reelseam.engine.KeyColor
import app.reelseam.engine.KeyMatrix
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.reelseam.engine.Area
import app.reelseam.engine.Blend
import app.reelseam.engine.Box
import app.reelseam.engine.CurvePoint
import app.reelseam.engine.Draft
import app.reelseam.engine.Fade
import app.reelseam.engine.Layer
import app.reelseam.engine.LayerContent
import app.reelseam.engine.LayerStyle
import app.reelseam.engine.Mask
import app.reelseam.engine.MaskShape
import app.reelseam.engine.Moving
import app.reelseam.engine.Placing
import app.reelseam.engine.Title
import app.reelseam.engine.TitleEdge
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val TEXT_COLORS = linkedMapOf(Fade.WHITE to "White", Fade.BLACK to "Black", 0xFDD835 to "Yellow", 0xE53935 to "Red", 0x43A047 to "Green", 0x1E88E5 to "Blue")
private val MASKS = listOf(null) + MaskShape.entries

private fun Layer.label() = when (val c = content) {
    is LayerContent.Video -> "Video"
    is LayerContent.Image -> "Picture ${c.file.label}"
    is LayerContent.Animation -> "Animation ${c.file.label}"
    is LayerContent.Text -> "Text “${c.text.lineSequence().first()}”"
}

/** Null if a layer cannot have this text. */
private fun layerText(typed: String) = typed.trim().takeIf { it.isNotEmpty() && it.length <= Title.MOST_CHARACTERS }

private fun percent(share: Double) = "${(share * 100).roundToInt()}"

private fun seconds(us: Long) = plain(us / 1e6)

/** Videos, pictures and text over the main video: their tracks, and everything about the chosen one. */
@Composable
fun LayersPanel(state: EditorState, draft: Draft, model: EditorViewModel, onClose: () -> Unit) {
    DisposableEffect(model) {
        model.arrange(true)
        onDispose { model.arrange(false) }
    }
    val chosen = state.layer?.takeIf { draft.placeOf(it) != null }
    var typing by rememberSaveable { mutableStateOf(false) }
    val video = rememberLauncherForActivityResult(OpenDocument()) { it?.let(model::addVideoLayer) }
    val image = rememberLauncherForActivityResult(OpenDocument()) { it?.let(model::addImageLayer) }
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp), Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Layers", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            IconAction(R.drawable.ic_undo, "Undo", state.history!!.canUndo) { model.undo() }
            IconAction(R.drawable.ic_redo, "Redo", state.history.canRedo) { model.redo() }
            IconAction(R.drawable.ic_close, "Close") { onClose() }
        }
        FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            RayTertiaryButton({ video.launch(arrayOf("video/*", "application/octet-stream")) }) { Text("Add video") }
            RayTertiaryButton({ image.launch(arrayOf("image/*")) }) { Text("Add picture") }
            RayTertiaryButton({ typing = true }) { Text("Add text") }
            RayTertiaryButton(model::addMainLayer) { Text("Main video as layer") }
        }
        if (draft.layers.isEmpty()) Small("A layer lies over the main video from the current frame on. The last one in the list is on top.")

        // The top one first.
        for (t in draft.layers.indices.reversed()) {
            val track = draft.layers[t]
            Setting("Track ${t + 1}") {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    RayChip(track.muted, { model.changeTrack(t) { it.copy(muted = !it.muted) } }, { Text("Mute") })
                    RayChip(track.hidden, { model.changeTrack(t) { it.copy(hidden = !it.hidden) } }, { Text("Hide") })
                    RayChip(track.locked, { model.changeTrack(t) { it.copy(locked = !it.locked) } }, { Text("Lock") })
                }
            }
            for (layer in track.layers) RayChip(
                layer == chosen, { model.selectLayer(layer.takeIf { it != chosen }) },
                { Text("${layer.label()}, ${formatTime(layer.startUs)}–${formatTime(layer.endUs)}", maxLines = 1, overflow = TextOverflow.MiddleEllipsis) },
            )
        }

        SplitSettings(state, draft, model)
        if (chosen != null) LayerSettings(draft, chosen, model, onClose)
    }
    if (typing) TypingDialog({ typing = false }) { tight ->
        TextEntry("Add text", "Text", "Add", tight, { typing = false }, { text: String -> typing = false; model.addTextLayer(text) }, read = ::layerText)
    }
}

@Composable
private fun SplitSettings(state: EditorState, draft: Draft, model: EditorViewModel) {
    val parts = draft.splittable(draft.positionUs).size
    Setting("Split screen") {
        val kinds = listOf(SplitKind.Columns, SplitKind.Rows) + listOfNotNull(SplitKind.Grid.takeIf { parts == 4 })
        Picker(state.split?.kind?.label ?: "Choose…", if (parts < 2) emptyList() else kinds, { it.label }) { model.split(Split.even(it, parts)) }
    }
    if (parts < 2) {
        Small("Split screen shares the picture between two to four videos or pictures. Add them at this frame first.")
        return
    }
    val split = state.split ?: return
    split.borders.forEachIndexed { i, border ->
        val across = split.kind == SplitKind.Columns || split.kind == SplitKind.Grid && i == 0
        NumberSetting("Border ${i + 1}", "%", percent(border), if (across) "From the left" else "From the top", { it.toDoubleOrNull()?.takeIf { n -> n in 0.0..100.0 } }) {
            model.split(split.moved(i, it / 100))
        }
    }
}

@Composable
private fun LayerSettings(draft: Draft, layer: Layer, model: EditorViewModel, onClose: () -> Unit) {
    val (t, _) = draft.placeOf(layer)!!
    // Changes of a locked layer do nothing.
    val locked = draft.layers[t].locked
    if (locked) {
        Small("This track is locked. Unlock it to change the layer.")
        return
    }
    val time = (draft.positionUs - layer.startUs).coerceIn(0, layer.content.lengthUs - 1)
    val placing = layer.style.placing
    fun change(how: (LayerStyle) -> LayerStyle) = model.changeLayer(layer, layer.copy(style = how(layer.style)))
    fun place(how: (Placing) -> Placing) = change { it.copy(placing = how(it.placing)) }

    FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
        RayTertiaryButton({ model.raiseLayer(layer, true) }) { Text("Bring up") }
        RayTertiaryButton({ model.raiseLayer(layer, false) }) { Text("Send down") }
        RayTertiaryButton({ model.changeLayer(layer, layer.copy(startUs = draft.positionUs)) }) { Text("Start here") }
        RayTertiaryButton({ model.changeLayer(layer, layer.withLength(draft.positionUs - layer.startUs)) }, enabled = draft.positionUs > layer.startUs) { Text("End here") }
        RayTertiaryButton({ model.changeLayer(layer, null) }) { Text("Delete layer") }
        RayTertiaryButton({ model.editPoints(layer); onClose() }) { Text("Movement on the timeline") }
        val content = layer.content
        if (content is LayerContent.Video && content.segment.source.info.audio.isNotEmpty())
            RayTertiaryButton({ model.lineUpLayer(layer) }) { Text("Line up by sound") }
    }
    if (layer.pointTimes.isNotEmpty()) Small("This layer moves. The numbers below set the value at the current frame.")
    Number("Start", "s", seconds(layer.startUs), 0.0..Layer.LONGEST_US / 1e6) { model.changeLayer(layer, layer.copy(startUs = (it * 1e6).roundToLong())) }
    Number("Length", "s", seconds(layer.content.lengthUs), 0.01..Layer.LONGEST_US / 1e6) { model.changeLayer(layer, layer.withLength((it * 1e6).roundToLong())) }
    Number("Across", "%", percent(placing.x.at(time)), -400.0..500.0) { model.changeLayer(layer, layer.moved(it / 100, placing.y.at(time), time)) }
    Number("Down", "%", percent(placing.y.at(time)), -400.0..500.0) { model.changeLayer(layer, layer.moved(placing.x.at(time), it / 100, time)) }
    Number("Size", "%", percent(placing.scale.at(time)), 1.0..2000.0) { model.changeLayer(layer, layer.scaled(it / 100, time)) }
    Number("Turn", "°", plain(placing.turn.at(time)), Placing.TURNS) { n -> place { it.copy(turn = it.turn.with(n, time, Placing.TURNS)) } }
    Number("Opacity", "%", plain(placing.opacity.at(time)), 0.0..100.0) { n -> place { it.copy(opacity = it.opacity.with(n, time, 0.0..100.0)) } }
    Setting("Blend") { Picker(layer.style.blend.label, Blend.entries, { it.label }) { blend -> change { it.copy(blend = blend) } } }

    when (val c = layer.content) {
        is LayerContent.Video -> if (!c.segment.motion.silent && c.segment.source.info.audio.isNotEmpty())
            Number("Volume", "dB", plain(layer.style.volumeDb), CurvePoint.LOWEST_DB..CurvePoint.HIGHEST_DB) { n -> change { it.copy(volumeDb = n) } }
        is LayerContent.Animation -> RayChip(c.repeats, { model.changeLayer(layer, layer.copy(content = c.copy(repeats = !c.repeats))) }, { Text("Repeat") })
        is LayerContent.Text -> TextSettings(layer, c, model)
        is LayerContent.Image -> {}
    }

    KeySettings(layer.style.key) { key -> change { it.copy(key = key) } }

    // Each side that is cut off, of the layer before it is placed.
    val crop = layer.style.crop
    Parts("Crop", crop) { box -> change { it.copy(crop = box) } }
    val mask = layer.style.mask
    Setting("Mask") {
        Picker(mask?.shape?.label ?: "None", MASKS, { it?.label ?: "None" }) { shape -> change { it.copy(mask = shape?.let { s -> (mask ?: Mask(s)).copy(shape = s) }) } }
    }
    if (mask != null) {
        Number("Soft edge", "%", "${mask.softness}", 0.0..100.0) { n -> change { it.copy(mask = mask.copy(softness = n.roundToInt())) } }
        Parts("Mask", mask.box) { box -> change { it.copy(mask = mask.copy(box = box)) } }
    }
}

private val KEY_COLORS = linkedMapOf<Int?, String>(null to "None", 0x00FF00 to "Green", 0x0000FF to "Blue")

/** The color that is transparent. */
@Composable
private fun KeySettings(key: KeyColor?, onSet: (KeyColor?) -> Unit) {
    Setting("Key color") {
        Picker(if (key == null) "None" else KEY_COLORS[key.color] ?: "Other", KEY_COLORS.keys.toList(), KEY_COLORS::getValue) { color ->
            onSet(color?.let { (key ?: KeyColor()).copy(color = it) })
        }
    }
    if (key == null) return
    NumberSetting("Key color value", "RRGGBB", "%06X".format(key.color), "Any color", { it.removePrefix("#").takeIf { hex -> hex.length == 6 }?.toIntOrNull(16)?.takeIf { n -> n >= 0 } }) { color ->
        onSet(key.copy(color = color))
    }
    Number("Strength", "%", "${key.strength}", 0.0..100.0) { onSet(key.copy(strength = it.roundToInt())) }
    Number("Softness", "%", "${key.softness}", 0.0..100.0) { onSet(key.copy(softness = it.roundToInt())) }
    Text("Key matrix", style = MaterialTheme.typography.bodyMedium)
    Chips(listOf(null) + KeyMatrix.entries, key.matrix, { it?.label ?: "As the result" }) { onSet(key.copy(matrix = it)) }
}

@Composable
private fun TextSettings(layer: Layer, content: LayerContent.Text, model: EditorViewModel) {
    var typing by rememberSaveable { mutableStateOf(false) }
    fun change(how: (LayerContent.Text) -> LayerContent.Text) = model.changeLayer(layer, layer.copy(content = how(content)))
    RayTertiaryButton({ typing = true }) { Text("Change text") }
    Number("Text size", "", "${content.size}", 10.0..500.0) { n -> change { it.copy(size = n.roundToInt()) } }
    Setting("Color") { Picker(TEXT_COLORS[content.color] ?: "Other", TEXT_COLORS.keys.toList(), TEXT_COLORS::getValue) { color -> change { it.copy(color = color) } } }
    Setting("Edge") { Picker(content.edge.label, TitleEdge.entries, { it.label }) { edge -> change { it.copy(edge = edge) } } }
    if (typing) TypingDialog({ typing = false }) { tight ->
        TextEntry("Change text", "Text", "Change", tight, { typing = false }, { text: String -> typing = false; change { it.copy(text = text) } }, content.text, read = ::layerText)
    }
}

@Composable
private fun Number(name: String, unit: String, now: String, range: ClosedFloatingPointRange<Double>, onSet: (Double) -> Unit) =
    NumberSetting(name, unit, now, "${plain(range.start)} to ${plain(range.endInclusive)}", { it.toDoubleOrNull()?.takeIf { n -> n in range } }, onSet)

/** A part of a picture by numbers: where it begins and how large it is, in percent. */
@Composable
private fun Parts(name: String, box: Box, onSet: (Box) -> Unit) {
    val least = Area.SMALLEST
    fun set(left: Double = box.left, top: Double = box.top, width: Double = box.width, height: Double = box.height) {
        // What does not fit moves back, so that any number can be typed first.
        val w = width.coerceIn(least, 1.0)
        val h = height.coerceIn(least, 1.0)
        onSet(Box(left.coerceIn(0.0, 1 - w), top.coerceIn(0.0, 1 - h), w, h))
    }
    Number("$name left", "%", percent(box.left), 0.0..100.0) { set(left = it / 100) }
    Number("$name top", "%", percent(box.top), 0.0..100.0) { set(top = it / 100) }
    Number("$name width", "%", percent(box.width), 1.0..100.0) { set(width = it / 100) }
    Number("$name height", "%", percent(box.height), 1.0..100.0) { set(height = it / 100) }
}
