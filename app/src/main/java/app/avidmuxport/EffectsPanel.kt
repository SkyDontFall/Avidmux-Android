// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.avidmuxport.engine.Crop
import app.avidmuxport.engine.Draft
import app.avidmuxport.engine.Effects
import app.avidmuxport.engine.Fade
import app.avidmuxport.engine.Fill
import app.avidmuxport.engine.Footage
import app.avidmuxport.engine.PictureSize
import app.avidmuxport.engine.seenSize
import kotlin.math.abs
import kotlin.math.roundToInt

/** Which frames the user means when changing effects. */
enum class Reach(val label: String) { Video("All of this video"), Segment("This segment"), Marked("Marked part") }

/** Those that make a difference now. */
fun Draft.reaches(): List<Reach> = buildList {
    val now = timeline.segments[timeline.segmentAt(frame)]
    if (timeline.segments.count { it.source == now.source } > 1) add(Reach.Video)
    add(Reach.Segment)
    if (!markers.isEmpty && markers.frames.run { first > 0 || last < timeline.lastFrame } && markers.frames != timeline.framesOf(timeline.segmentAt(frame))) add(Reach.Marked)
}

/** The frames that are meant, and the video that they have to come from, if that matters. */
fun Draft.framesIn(reach: Reach): Pair<IntRange, Footage?> = when (reach) {
    Reach.Video -> timeline.all to timeline.sourceFrame(frame).source
    Reach.Segment -> timeline.framesOf(timeline.segmentAt(frame)) to null
    Reach.Marked -> markers.frames to null
}

/** What is done to the picture. It covers the controls, so that the picture stays visible and shows each change at once. */
@Composable
fun EffectsPanel(state: EditorState, draft: Draft, model: EditorViewModel, onClose: () -> Unit) {
    val reaches = draft.reaches()
    var chosen by rememberSaveable { mutableStateOf(Reach.Video) }
    val reach = chosen.takeIf { it in reaches } ?: reaches.first()
    val (frames, only) = draft.framesIn(reach)
    // Shown are those of the frame that the user sees, or of the first one that is meant.
    val segment = draft.timeline.run { segments[segmentAt(if (draft.frame in frames) draft.frame else frames.first)] }
    val now = segment.effects
    val info = segment.source.info
    fun change(how: (Effects) -> Effects) = model.changeEffects(frames, only) { how(it.effects) }

    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp), Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Effects", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            IconAction(R.drawable.ic_undo, "Undo", state.history!!.canUndo) { model.undo() }
            IconAction(R.drawable.ic_redo, "Redo", state.history.canRedo) { model.redo() }
            IconAction(R.drawable.ic_close, "Close") { onClose() }
        }
        if (reaches.size > 1) Chips(reaches, reach, { it.label }) { chosen = it }

        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Act("Turn left", Modifier.weight(1f)) { model.changeEffects(frames, only) { it.effects.turnedBy(false, it.source.info) } }
            Act("Turn right", Modifier.weight(1f)) { model.changeEffects(frames, only) { it.effects.turnedBy(true, it.source.info) } }
            Act("Mirror", Modifier.weight(1f)) { model.changeEffects(frames, only) { it.effects.swapped(true, it.source.info) } }
            Act("Flip", Modifier.weight(1f)) { model.changeEffects(frames, only) { it.effects.swapped(false, it.source.info) } }
        }

        // Several videos can have other sizes, so each one gets its own crop of the same shape.
        val whole = info.seenSize.turned(now.turn)
        Setting("Crop") {
            Picker(cropName(now.crop, whole), listOf(null) + SHAPES, { it?.name ?: "Nothing cut off" }) { shape ->
                model.changeEffects(frames, only) { it.effects.copy(crop = shape?.crop(it.source.info.seenSize.turned(it.effects.turn))) }
            }
        }
        if (now.crop != null) CropEdges(now.crop!!, whole) { change { e -> e.copy(crop = it) } }

        val main = state.main!!.source
        val usual = draft.usualSize(main)
        Setting("Size of the result") {
            Picker("${draft.canvas ?: usual}", listOf(null) + SIZES, { it?.toString() ?: "$usual, as the main video" }) { model.chooseSize(it) }
        }
        val size = draft.canvas ?: usual
        if (!size.hasShapeOf(now.sizeOf(info)) || now.fill != Fill.Borders) {
            Text("This picture has another shape than the result:", style = MaterialTheme.typography.bodyMedium)
            Chips(Fill.entries, now.fill, { it.label }) { change { e -> e.copy(fill = it) } }
        }

        for (isIn in listOf(true, false)) {
            val fade = draft.fadeOf(frames, only, isIn)
            Setting(if (isIn) "Fade in" else "Fade out") {
                if (fade != null) Picker(COLORS.getValue(fade.color), COLORS.keys.toList(), COLORS::getValue) { model.changeFade(frames, only, isIn, fade.endUs - fade.startUs, it) }
                Picker(fade?.let { seconds(it.endUs - it.startUs) } ?: "None", listOf(0L) + FADES, { if (it == 0L) "None" else seconds(it) }) {
                    model.changeFade(frames, only, isIn, it, fade?.color ?: Fade.BLACK)
                }
            }
        }

        if (!now.isNone) TextButton({ change { Effects.NONE } }) { Text("Remove these effects") }
        Small("The still picture shows effects exactly. Playing shows the original for now.")
    }
}

/** How much is cut off at each side. */
@Composable
private fun CropEdges(crop: Crop, whole: PictureSize, onSet: (Crop) -> Unit) {
    val right = whole.width - crop.left - crop.width
    val bottom = whole.height - crop.top - crop.height

    @Composable
    fun edge(name: String, now: Int, most: Int, with: (Int) -> Crop) =
        NumberSetting(name, "pixels", "$now", "Even, up to $most", { text -> text.toIntOrNull()?.takeIf { it in 0..most && it % 2 == 0 } }) { onSet(with(it)) }
    val across = whole.width - Crop.SMALLEST
    val down = whole.height - Crop.SMALLEST
    edge("Cut off left", crop.left, across - right) { Crop(it, crop.top, whole.width - it - right, crop.height) }
    edge("Cut off right", right, across - crop.left) { Crop(crop.left, crop.top, whole.width - crop.left - it, crop.height) }
    edge("Cut off top", crop.top, down - bottom) { Crop(crop.left, it, crop.width, whole.height - it - bottom) }
    edge("Cut off bottom", bottom, down - crop.top) { Crop(crop.left, crop.top, crop.width, whole.height - crop.top - it) }
}

@Composable
private fun Act(label: String, modifier: Modifier, onClick: () -> Unit) =
    FilledTonalButton(onClick, modifier, contentPadding = PaddingValues(horizontal = 2.dp)) { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }

/** A shape of a picture, such as 16 to 9. */
class Shape(val wide: Int, val high: Int) {
    val name get() = "$wide:$high"

    /** The largest part of a picture that has this shape, from its middle. */
    fun crop(whole: PictureSize): Crop {
        val scale = minOf(whole.width.toDouble() / wide, whole.height.toDouble() / high)
        val width = (2 * (wide * scale / 2).roundToInt()).coerceIn(Crop.SMALLEST, whole.width)
        val height = (2 * (high * scale / 2).roundToInt()).coerceIn(Crop.SMALLEST, whole.height)
        return Crop((whole.width - width) / 4 * 2, (whole.height - height) / 4 * 2, width, height)
    }
}

private fun cropName(crop: Crop?, whole: PictureSize): String =
    if (crop == null) "Nothing cut off" else (SHAPES.find { it.crop(whole) == crop }?.let { "${it.name}, " } ?: "") + crop.size

/** Whether a picture of the [other] size fills this one without borders that anybody would see. */
private fun PictureSize.hasShapeOf(other: PictureSize): Boolean {
    val scale = minOf(width.toDouble() / other.width, height.toDouble() / other.height)
    return abs(width - other.width * scale) < 1.5 && abs(height - other.height * scale) < 1.5
}

private fun seconds(us: Long) = "${plain((us / 10_000.0).roundToInt() / 100.0)} s"

private val SHAPES = listOf(Shape(16, 9), Shape(9, 16), Shape(1, 1), Shape(4, 3), Shape(3, 4), Shape(4, 5), Shape(21, 9))
private val SIZES = listOf(1920 to 1080, 1280 to 720, 854 to 480, 3840 to 2160, 1080 to 1920, 720 to 1280, 1080 to 1080, 1080 to 1350).map { (w, h) -> PictureSize(w, h) }
private val FADES = listOf(250_000L, 500_000L, 1_000_000L, 2_000_000L, 3_000_000L, 5_000_000L)
private val COLORS = linkedMapOf(Fade.BLACK to "Black", Fade.WHITE to "White")
