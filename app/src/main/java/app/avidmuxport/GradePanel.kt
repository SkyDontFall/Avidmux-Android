// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.avidmuxport.engine.Area
import app.avidmuxport.engine.Draft
import app.avidmuxport.engine.Effects
import app.avidmuxport.engine.Fade
import app.avidmuxport.engine.Figure
import app.avidmuxport.engine.Footage
import app.avidmuxport.engine.Grade
import app.avidmuxport.engine.Hiding
import app.avidmuxport.engine.Segment
import app.avidmuxport.engine.Span
import kotlin.math.roundToInt

/**
 * Colors, LUT, sharpen, denoise, hidden areas, pictures on top and drawings (Part F). Changes go to the [frames] of [reach]; what is
 * shown is that of [segment].
 */
@Composable
fun GradeSettings(draft: Draft, model: EditorViewModel, segment: Segment, frames: IntRange, only: Footage?, reach: Reach) {
    val now = segment.effects
    fun change(how: (Effects) -> Effects) = model.changeEffects(frames, only) { how(it.effects) }
    val lutFile = rememberLauncherForActivityResult(OpenDocument()) { uri -> uri?.let { model.chooseLut(it, frames, only) } }
    val pictureFile = rememberLauncherForActivityResult(OpenDocument()) { uri -> uri?.let { model.addPicture(it, reach) } }
    // The time of the shown frame in its video, for what starts or ends there.
    val hereUs = draft.timeline.run { if (segments[segmentAt(draft.frame)] == segment) segment.source.index.startUs(sourceFrame(draft.frame).frame) else null }

    Heading("Colors")
    val grade = now.grade
    GradeSlider("Brightness", grade.brightness) { v -> change { it.copy(grade = it.grade.copy(brightness = v)) } }
    GradeSlider("Contrast", grade.contrast) { v -> change { it.copy(grade = it.grade.copy(contrast = v)) } }
    GradeSlider("Saturation", grade.saturation) { v -> change { it.copy(grade = it.grade.copy(saturation = v)) } }
    GradeSlider("Warmth", grade.warmth) { v -> change { it.copy(grade = it.grade.copy(warmth = v)) } }
    Setting("LUT") {
        grade.lut?.let { Text(it.label, Modifier.width(120.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium) }
        FilledTonalButton({ lutFile.launch(arrayOf("*/*")) }) { Text(if (grade.lut == null) "Choose a .cube file…" else "Another…") }
        if (grade.lut != null) TextButton({ change { it.copy(grade = it.grade.copy(lut = null)) } }) { Text("Remove") }
    }
    if (grade != Grade.NONE) TextButton({ change { it.copy(grade = Grade.NONE) } }) { Text("Reset the colors") }

    Setting("Sharpen") { Picker(levelName(now.sharpen), LEVELS, ::levelName) { v -> change { it.copy(sharpen = v) } } }
    Setting("Denoise") { Picker(levelName(now.denoise), LEVELS, ::levelName) { v -> change { it.copy(denoise = v) } } }

    Heading("Hidden areas")
    now.hidden.forEachIndexed { i, area ->
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Text("Area ${i + 1}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Picker(area.how.label, Hiding.entries, { it.label }) { how -> change { e -> e.copy(hidden = e.hidden.mapIndexed { j, a -> if (j == i) a.copy(how = how) else a }) } }
            TextButton({ model.adjust(Adjusting(Adjust.Area, reach, index = i)) }) { Text("Place") }
            IconAction(R.drawable.ic_close, "Remove area ${i + 1}") { change { e -> e.copy(hidden = e.hidden.filterIndexed { j, _ -> j != i }) } }
        }
    }
    if (now.hidden.size < Effects.MOST_ITEMS) TextButton({
        change { it.copy(hidden = it.hidden + Area(0.35, 0.35, 0.3, 0.3)) }
        model.adjust(Adjusting(Adjust.Area, reach, index = now.hidden.size))
    }) { Text("Hide an area…") }

    Heading("Pictures on top")
    now.pictures.forEachIndexed { i, picture ->
        fun set(how: (app.avidmuxport.engine.Overlay) -> app.avidmuxport.engine.Overlay) = change { e -> e.copy(pictures = e.pictures.mapIndexed { j, p -> if (j == i) how(p) else p }) }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Text(picture.file.label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            Picker("${picture.opacity} %", OPACITIES, { "$it %" }) { o -> set { it.copy(opacity = o) } }
            TextButton({ model.adjust(Adjusting(Adjust.Picture, reach, index = i)) }) { Text("Place") }
            IconAction(R.drawable.ic_close, "Remove ${picture.file.label}") { change { e -> e.copy(pictures = e.pictures.filterIndexed { j, _ -> j != i }) } }
        }
        SpanSetting(picture.span, hereUs) { s -> set { it.copy(span = s) } }
    }
    if (now.pictures.size < Effects.MOST_ITEMS) TextButton({ pictureFile.launch(arrayOf("image/png", "image/jpeg", "image/webp")) }) { Text("Add a picture…") }

    Heading("Drawings")
    now.drawings.forEachIndexed { i, drawing ->
        fun set(how: (app.avidmuxport.engine.Drawing) -> app.avidmuxport.engine.Drawing) = change { e -> e.copy(drawings = e.drawings.mapIndexed { j, d -> if (j == i) how(d) else d }) }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Text("${i + 1}. ${drawing.figure.label}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Picker(DRAW_COLORS[drawing.color] ?: "Color", DRAW_COLORS.keys.toList(), DRAW_COLORS::getValue) { c -> set { it.copy(color = c) } }
            Picker(thicknessName(drawing.thickness), THICKNESSES, ::thicknessName) { t -> set { it.copy(thickness = t) } }
            IconAction(R.drawable.ic_close, "Remove drawing ${i + 1}") { change { e -> e.copy(drawings = e.drawings.filterIndexed { j, _ -> j != i }) } }
        }
        SpanSetting(drawing.span, hereUs) { s -> set { it.copy(span = s) } }
    }
    TextButton({ model.adjust(Adjusting(Adjust.Draw, reach)) }) { Text("Draw…") }
}

/** What the panel shows while the user places a hidden area or a picture, or draws. */
@Composable
fun GradeAdjustments(how: Adjusting, now: Effects, model: EditorViewModel, frames: IntRange, only: Footage?) {
    when (how.what) {
        Adjust.Area -> {
            Small("Drag the frame over what nobody shall see. It stays on that part of the video when the picture is turned or cropped.")
            now.hidden.getOrNull(how.index)?.let { area ->
                Chips(Hiding.entries, area.how, { it.label }) { h ->
                    model.changeEffects(frames, only) { s -> s.effects.copy(hidden = s.effects.hidden.mapIndexed { j, a -> if (j == how.index) a.copy(how = h) else a }) }
                }
            }
            Chips(listOf(false, true), how.keepsShape, { if (it) "Keep the shape" else "Free" }) { model.adjust(how.copy(keepsShape = it)) }
        }
        Adjust.Picture -> Small("Drag the picture to its place, or a corner to change its size.")
        Adjust.Draw -> {
            Small("Drag a finger over the picture. Undo takes the last drawing away.")
            Chips(Figure.entries, how.figure, { it.label }) { model.adjust(how.copy(figure = it)) }
            Chips(DRAW_COLORS.keys.toList(), how.color, DRAW_COLORS::getValue) { model.adjust(how.copy(color = it)) }
            Chips(THICKNESSES, how.thickness, ::thicknessName) { model.adjust(how.copy(thickness = it)) }
        }
        else -> Unit
    }
    FilledTonalButton({ model.adjust(null) }) { Text("Done") }
}

@Composable
private fun Heading(text: String) = Text(text, style = MaterialTheme.typography.titleSmall)

/** From -100 to 100. Moving it makes one undo step when the finger lets go. */
@Composable
private fun GradeSlider(name: String, value: Int, onSet: (Int) -> Unit) {
    var now by remember(value) { mutableFloatStateOf(value.toFloat()) }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(name, Modifier.width(88.dp), style = MaterialTheme.typography.bodyMedium)
        Slider(now, { now = it }, Modifier.weight(1f).semantics { contentDescription = name }, valueRange = -100f..100f, onValueChangeFinished = { onSet(now.roundToInt()) })
        Text("${now.roundToInt()}", Modifier.width(36.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

/** When something is seen: from where to where in its video. */
@Composable
private fun SpanSetting(span: Span, hereUs: Long?, onSet: (Span) -> Unit) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Small(spanName(span))
        TextButton({ hereUs?.let { onSet(Span(it, span.endUs?.takeIf { end -> end >= it })) } }, enabled = hereUs != null) { Text("Starts here") }
        TextButton({ hereUs?.let { onSet(Span(span.startUs?.takeIf { start -> start <= it }, it)) } }, enabled = hereUs != null) { Text("Ends here") }
        if (span != Span.ALWAYS) TextButton({ onSet(Span.ALWAYS) }) { Text("Always") }
    }
}

private fun spanName(span: Span): String {
    val start = span.startUs
    val end = span.endUs
    return when {
        start == null && end == null -> "Always"
        end == null -> "From ${seconds(start!!)}"
        start == null -> "Until ${seconds(end)}"
        else -> "${seconds(start)} to ${seconds(end)}"
    }
}

private fun seconds(us: Long) = "${plain((us / 10_000.0).roundToInt() / 100.0)} s"

private val LEVELS = listOf(0, 25, 50, 100)
private fun levelName(v: Int) = when (v) {
    0 -> "None"
    25 -> "Light"
    50 -> "Medium"
    100 -> "Strong"
    else -> "$v %"
}
private val OPACITIES = listOf(100, 75, 50, 25)
private val THICKNESSES = listOf(4, 8, 16, 32)
private fun thicknessName(t: Int) = when (t) {
    4 -> "Thin"
    8 -> "Medium"
    16 -> "Thick"
    32 -> "Very thick"
    else -> "$t"
}
private val DRAW_COLORS = linkedMapOf(Fade.WHITE to "White", Fade.BLACK to "Black", 0xE53935 to "Red", 0xFDD835 to "Yellow", 0x43A047 to "Green", 0x1E88E5 to "Blue")
