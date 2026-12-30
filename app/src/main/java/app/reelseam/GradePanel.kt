// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reelseam.engine.Area
import app.reelseam.engine.Burn
import app.reelseam.engine.Draft
import app.reelseam.engine.Effects
import app.reelseam.engine.Fade
import app.reelseam.engine.Figure
import app.reelseam.engine.Footage
import app.reelseam.engine.Grade
import app.reelseam.engine.Hiding
import app.reelseam.engine.Segment
import app.reelseam.engine.Span
import app.reelseam.engine.Steadying
import app.reelseam.engine.Title
import app.reelseam.engine.TitleEdge
import app.reelseam.engine.subtitles
import kotlin.math.roundToInt

/**
 * Colors, LUT, sharpen, denoise, hidden areas, pictures on top, drawings, text and subtitles in the picture (Part F). Changes go to the [frames] of [reach]; what is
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
        RayTertiaryButton({ lutFile.launch(arrayOf("*/*")) }) { Text(if (grade.lut == null) "Choose a .cube file…" else "Another…") }
        if (grade.lut != null) TextButton({ change { it.copy(grade = it.grade.copy(lut = null)) } }) { Text("Remove") }
    }
    if (grade != Grade.NONE) TextButton({ change { it.copy(grade = Grade.NONE) } }) { Text("Reset the colors") }

    Setting("Sharpen") { Picker(levelName(now.sharpen), LEVELS, ::levelName) { v -> change { it.copy(sharpen = v) } } }
    Setting("Denoise") { Picker(levelName(now.denoise), LEVELS, ::levelName) { v -> change { it.copy(denoise = v) } } }
    var shakiness by rememberSaveable { mutableIntStateOf(Steadying().shakiness) }
    var smoothing by rememberSaveable { mutableIntStateOf(Steadying().smoothing) }
    var zooms by rememberSaveable { mutableStateOf(Steadying().zooms) }
    fun stabilize() = model.stabilize(frames, only, Steadying(shakiness, smoothing, zooms))
    Setting("Stabilize") {
        if (now.steady == null) RayTertiaryButton(::stabilize) { Text("Examine and stabilize") }
        else {
            Text("Stabilized", style = MaterialTheme.typography.bodyMedium)
            TextButton(::stabilize) { Text("Again") }
            TextButton({ change { it.copy(steady = null) } }) { Text("Remove") }
        }
    }
    Advanced("Stabilizer settings") {
        NumberSlider("Shakiness", shakiness, Steadying.SHAKINESS) { shakiness = it }
        NumberSlider("Smoothing", smoothing, Steadying.SMOOTHING) { smoothing = it }
        RayChip(zooms, { zooms = !zooms }, { Text("Enlarge to hide the edges") })
        Small("They count when the video is examined, so choose \"Again\" after a change. More shakiness finds larger jolts and takes longer. Smoothing is how many frames before and after make the path of the camera.")
    }

    Heading("Hidden areas")
    now.hidden.forEachIndexed { i, area ->
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Text("Area ${i + 1}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Picker(area.how.label, Hiding.entries, { it.label }) { how -> change { e -> e.copy(hidden = e.hidden.mapIndexed { j, a -> if (j == i) a.copy(how = how) else a }) } }
            TextButton({ model.adjust(Adjusting(Adjust.Area, reach, index = i)) }) { Text("Place") }
            IconAction(R.drawable.ic_close, "Remove area ${i + 1}") { change { e -> e.copy(hidden = e.hidden.filterIndexed { j, _ -> j != i }) } }
        }
        if (hereUs != null) FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
            Text(if (area.path.isEmpty()) "Stands still" else "Follows something", Modifier.weight(1f).align(Alignment.CenterVertically), style = MaterialTheme.typography.bodySmall)
            TextButton({ model.followArea(i, segment, frames, only) }) { Text("Follow from here") }
            if (area.path.isNotEmpty()) TextButton({ model.stopFollowing(i, segment, frames, only) }) { Text("Stop following") }
        }
        SpanSetting(area.span, hereUs) { s -> change { e -> e.copy(hidden = e.hidden.mapIndexed { j, a -> if (j == i) a.copy(span = s) else a }) } }
    }
    if (now.hidden.size < Effects.MOST_ITEMS) TextButton({
        change { it.copy(hidden = it.hidden + Area(0.35, 0.35, 0.3, 0.3)) }
        model.adjust(Adjusting(Adjust.Area, reach, index = now.hidden.size))
    }) { Text("Hide an area…") }

    Heading("Pictures on top")
    now.pictures.forEachIndexed { i, picture ->
        fun set(how: (app.reelseam.engine.Overlay) -> app.reelseam.engine.Overlay) = change { e -> e.copy(pictures = e.pictures.mapIndexed { j, p -> if (j == i) how(p) else p }) }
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
        fun set(how: (app.reelseam.engine.Drawing) -> app.reelseam.engine.Drawing) = change { e -> e.copy(drawings = e.drawings.mapIndexed { j, d -> if (j == i) how(d) else d }) }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Text("${i + 1}. ${drawing.figure.label}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Picker(DRAW_COLORS[drawing.color] ?: "Color", DRAW_COLORS.keys.toList(), DRAW_COLORS::getValue) { c -> set { it.copy(color = c) } }
            Picker(thicknessName(drawing.thickness), THICKNESSES, ::thicknessName) { t -> set { it.copy(thickness = t) } }
            IconAction(R.drawable.ic_close, "Remove drawing ${i + 1}") { change { e -> e.copy(drawings = e.drawings.filterIndexed { j, _ -> j != i }) } }
        }
        SpanSetting(drawing.span, hereUs) { s -> set { it.copy(span = s) } }
    }
    TextButton({ model.adjust(Adjusting(Adjust.Draw, reach)) }) { Text("Draw…") }

    TextSettings(segment, ::change, hereUs, model, frames, only)
}

/** Texts and subtitles in the picture (F5). */
@Composable
private fun TextSettings(segment: Segment, change: ((Effects) -> Effects) -> Unit, hereUs: Long?, model: EditorViewModel, frames: IntRange, only: Footage?) {
    val now = segment.effects
    // The text that is being written: the number of the one that changes, or -1 for a new one.
    var writing by rememberSaveable { mutableStateOf<Int?>(null) }
    Heading("Text")
    now.titles.forEachIndexed { i, title ->
        fun set(how: (Title) -> Title) = change { e -> e.copy(titles = e.titles.mapIndexed { j, t -> if (j == i) how(t) else t }) }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Text(title.text.lineSequence().first(), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            TextButton({ writing = i }) { Text("Change") }
            IconAction(R.drawable.ic_close, "Remove text ${i + 1}") { change { e -> e.copy(titles = e.titles.filterIndexed { j, _ -> j != i }) } }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Picker(PLACES.getValue(title.align), PLACES.keys.toList(), PLACES::getValue) { a -> set { it.placedAt(a) } }
            Picker(textSizeName(title.size), TEXT_SIZES, ::textSizeName) { v -> set { it.copy(size = v) } }
            Picker(DRAW_COLORS[title.color] ?: "Color", DRAW_COLORS.keys.toList(), DRAW_COLORS::getValue) { c -> set { it.copy(color = c) } }
            Picker(title.edge.label, TitleEdge.entries, { it.label }) { edge -> set { it.copy(edge = edge) } }
        }
        SpanSetting(title.span, hereUs) { s -> set { it.copy(span = s) } }
    }
    if (now.titles.size < Effects.MOST_ITEMS) TextButton({ writing = -1 }) { Text("Add text…") }
    writing?.let { i ->
        TextDialog(now.titles.getOrNull(i)?.text ?: "", { writing = null }) { text ->
            writing = null
            change { e -> if (i in e.titles.indices) e.copy(titles = e.titles.mapIndexed { j, t -> if (j == i) t.copy(text = text) else t }) else e.copy(titles = e.titles + Title(text)) }
        }
    }

    Heading("Subtitles in the picture")
    val burnFile = rememberLauncherForActivityResult(OpenDocument()) { uri -> uri?.let { model.burnSubtitleFile(it, frames, only, now.subtitles?.size ?: 100) } }
    val tracks = segment.source.info.subtitles
    val burn = now.subtitles
    // -2: none, -1: a file, else the number of a text track of the video.
    val choices = listOf(-2) + tracks.indices + listOf(-1)
    fun choiceName(c: Int) = when {
        c == -2 -> "None"
        c == -1 -> burn?.file?.label ?: "From a file…"
        else -> "Track ${c + 1}" + tracks[c].run { listOf(language, name).filter { it.isNotEmpty() }.joinToString(", ").let { if (it.isEmpty()) "" else " ($it)" } }
    }
    Setting("Subtitles") {
        Picker(choiceName(burn?.let { if (it.file != null) -1 else it.track } ?: -2), choices, ::choiceName) { c ->
            when (c) {
                -2 -> change { it.copy(subtitles = null) }
                -1 -> burnFile.launch(arrayOf("*/*"))
                else -> change { it.copy(subtitles = Burn(track = c, size = it.subtitles?.size ?: 100)) }
            }
        }
    }
    if (burn != null) Setting("Size") { Picker("${burn.size} %", SUBTITLE_SIZES, { "$it %" }) { v -> change { it.copy(subtitles = it.subtitles?.copy(size = v)) } } }
    if (burn?.file != null) Small("The times in the file count from the start of the video, as for subtitles that an export keeps.")
}

/** A text to write: line breaks stay. */
@Composable
private fun TextDialog(start: String, onDismiss: () -> Unit, onDone: (String) -> Unit) = TypingDialog(onDismiss) { tight ->
    var text by rememberSaveable { mutableStateOf(start) }
    val fine = text.isNotBlank() && text.length <= Title.MOST_CHARACTERS
    Column(Modifier.padding(horizontal = 24.dp, vertical = if (tight) 8.dp else 24.dp)) {
        if (!tight) Text(if (start.isEmpty()) "Add text" else "Change the text", Modifier.padding(bottom = 16.dp), style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Text") }, minLines = 2, maxLines = if (tight) 2 else 6, isError = text.length > Title.MOST_CHARACTERS)
        Row(Modifier.align(Alignment.End).padding(top = if (tight) 4.dp else 16.dp)) {
            TextButton(onDismiss) { Text("Cancel") }
            TextButton({ onDone(text.trimEnd()) }, enabled = fine) { Text("Done") }
        }
    }
}

/** At the place that [align] names, near the edge of the picture. */
internal fun Title.placedAt(align: Int) = copy(
    align = align,
    x = when (align % 3) { 1 -> 0.05; 2 -> 0.5; else -> 0.95 },
    y = when ((align - 1) / 3) { 0 -> 0.92; 1 -> 0.5; else -> 0.08 },
)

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
    RayTertiaryButton({ model.adjust(null) }) { Text("Done") }
}

@Composable
fun Heading(text: String) = Text(text, style = MaterialTheme.typography.titleSmall)

@Composable
private fun GradeSlider(name: String, value: Int, onSet: (Int) -> Unit) = NumberSlider(name, value, -100..100, onSet = onSet)

/** Moving it makes one undo step when the finger lets go. [tag] says more about the name. */
@Composable
fun NumberSlider(name: String, value: Int, range: IntRange, unit: String = "", tag: String? = null, onSet: (Int) -> Unit) {
    var now by remember(value) { mutableFloatStateOf(value.toFloat()) }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Row(Modifier.width(with(LocalDensity.current) { 112.sp.toDp() }), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Text(name, style = MaterialTheme.typography.bodyMedium)
            if (tag != null) RayKeycap(tag)
        }
        Slider(now, { now = it }, Modifier.weight(1f).semantics { contentDescription = name }, valueRange = range.first.toFloat()..range.last.toFloat(), onValueChangeFinished = { onSet(now.roundToInt()) })
        Text("${now.roundToInt()} $unit".trim(), Modifier.width(with(LocalDensity.current) { (if (unit.isEmpty()) 36 else 48).sp.toDp() }), style = MaterialTheme.typography.bodyMedium)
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
private val PLACES = linkedMapOf(
    7 to "Top left", 8 to "Top", 9 to "Top right", 4 to "Left", 5 to "Middle", 6 to "Right", 1 to "Bottom left", 2 to "Bottom", 3 to "Bottom right",
)
private val TEXT_SIZES = listOf(40, 60, 90, 140)
private fun textSizeName(size: Int) = when (size) {
    40 -> "Small"
    60 -> "Medium"
    90 -> "Large"
    140 -> "Very large"
    else -> "$size"
}
private val SUBTITLE_SIZES = listOf(50, 75, 100, 150, 200)
private val DRAW_COLORS = linkedMapOf(Fade.WHITE to "White", Fade.BLACK to "Black", 0xE53935 to "Red", 0xFDD835 to "Yellow", 0x43A047 to "Green", 0x1E88E5 to "Blue")
