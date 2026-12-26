// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.avidmuxport.engine.Crop
import app.avidmuxport.engine.Draft
import app.avidmuxport.engine.Effects
import app.avidmuxport.engine.Fade
import app.avidmuxport.engine.Fill
import app.avidmuxport.engine.Footage
import app.avidmuxport.engine.FrameRate
import app.avidmuxport.engine.Motion
import app.avidmuxport.engine.PictureSize
import app.avidmuxport.engine.Segment
import app.avidmuxport.engine.Speed
import app.avidmuxport.engine.VideoInfo
import app.avidmuxport.engine.ZoomPart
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
    var asking by rememberSaveable { mutableStateOf<Ask?>(null) }
    DisposableEffect(model) { onDispose { model.adjust(null) } }

    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp), Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val title = state.adjusting?.run {
                when (what) {
                    Adjust.Crop -> "Crop and straighten"
                    Adjust.Area -> "Hide an area"
                    Adjust.Picture -> "Picture on top"
                    Adjust.Draw -> "Draw"
                    else -> "Zoom"
                }
            }
            Text(title ?: "Effects", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            IconAction(R.drawable.ic_undo, "Undo", state.history!!.canUndo) { model.undo() }
            IconAction(R.drawable.ic_redo, "Redo", state.history.canRedo) { model.redo() }
            IconAction(R.drawable.ic_close, "Close") { onClose() }
        }
        state.adjusting?.let { return@Column Adjustments(it, now, info, frames, only, model) }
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
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
            Act("By hand, straighten", Modifier.weight(1f)) { model.adjust(Adjusting(Adjust.Crop, reach)) }
            Act("Remove black borders", Modifier.weight(1f)) { model.removeBorders(frames, only) }
        }

        val main = state.main!!.source
        val usual = draft.usualSize(main)
        Setting("Size of the result") {
            Picker("${draft.canvas ?: usual}", listOf(null) + SIZES + OTHER_SIZE, { if (it == null) "$usual, as the main video" else if (it == OTHER_SIZE) "Another size…" else "$it" }) {
                if (it == OTHER_SIZE) asking = Ask.Size else model.chooseSize(it)
            }
        }
        val size = draft.canvas ?: usual
        if (!size.hasShapeOf(now.sizeOf(info)) || now.fill != Fill.Borders) {
            Text("This picture has another shape than the result:", style = MaterialTheme.typography.bodyMedium)
            Chips(Fill.entries, now.fill, { it.label }) { change { e -> e.copy(fill = it) } }
        }
        if (!size.hasShapeOf(now.sizeOf(info)) && now.fill == Fill.Borders || now.showsCorners(info)) Setting("Borders") {
            Picker(if (now.blurred) "Blurred picture" else BORDERS[now.border] ?: "Color", listOf(null) + BORDERS.keys, { it?.let(BORDERS::getValue) ?: "Blurred picture" }) {
                change { e -> e.copy(border = it ?: Fade.BLACK, blurred = it == null) }
            }
        }

        Setting("Frame rate") {
            Picker(draft.rate?.label ?: "As it is", listOf(null) + RATES + "", { if (it == null) "As it is" else it.ifEmpty { "Another…" } }) {
                if (it == "") asking = Ask.Rate else model.chooseRate(it?.let(FrameRate::parse))
            }
        }
        draft.rateText?.let { Small(it) }

        val speed = segment.speed
        val motion = segment.motion
        // As the user sees it: backwards, a ramp begins at its end.
        val (first, last) = (speed.percent to (speed.ramp?.toPercent ?: speed.percent)).let { (a, b) -> if (motion.reversed) b to a else a to b }
        Setting("Speed") {
            Picker(speedName(first), SPEEDS + 0, { if (it == 0) "Another…" else speedName(it) }) {
                if (it == 0) asking = Ask.Speed else model.changeSpeed(frames, only, it, if (speed.ramp == null) it else last, speed.keepsPitch)
            }
            if (!speed.isNormal) FilterChip(speed.keepsPitch, { model.changeSpeed(frames, only, first, last, !speed.keepsPitch) }, { Text("Keep the pitch") })
        }
        Setting("Speed at the end") {
            Picker(if (speed.ramp == null) "The same" else speedName(last), listOf(0) + SPEEDS, { if (it == 0) "The same" else speedName(it) }) {
                model.changeSpeed(frames, only, first, if (it == 0) first else it, speed.keepsPitch)
            }
        }
        Setting("Direction") {
            FilterChip(motion.reversed, { model.changeMotion(frames, only) { it.copy(reversed = !motion.reversed) } }, { Text("Backwards") })
            FilterChip(motion.silent, { model.changeMotion(frames, only) { it.copy(silent = !motion.silent) } }, { Text("Without its sound") })
        }
        Act("Freeze this frame…", Modifier.fillMaxWidth()) { asking = Ask.Freeze }

        val zoom = now.zoom?.run { start to end }
        Setting("Zoom") {
            Picker(if (zoom == null) "None" else ZOOMS.entries.find { it.value == zoom }?.key ?: "By hand", ZOOMS.keys.toList() + BY_HAND, { it }) {
                if (it == BY_HAND) model.adjust(Adjusting(Adjust.ZoomEnd, reach))
                else ZOOMS.getValue(it).let { (start, end) -> model.changeZoom(frames, only, start, end) }
            }
        }

        for (isIn in listOf(true, false)) {
            val fade = draft.fadeOf(frames, only, isIn)
            Setting(if (isIn) "Fade in" else "Fade out") {
                if (fade != null) Picker(COLORS.getValue(fade.color), COLORS.keys.toList(), COLORS::getValue) { model.changeFade(frames, only, isIn, draft.fadeUs(frames, only, isIn)!!, it) }
                Picker(draft.fadeUs(frames, only, isIn)?.let(::seconds) ?: "None", listOf(0L) + FADES, { if (it == 0L) "None" else seconds(it) }) {
                    model.changeFade(frames, only, isIn, it, fade?.color ?: Fade.BLACK)
                }
            }
            if (fade != null) FilterChip(fade.sound, { model.changeFadeSound(frames, only, isIn, !fade.sound) }, { Text("The sound fades too") })
        }

        GradeSettings(draft, model, segment, frames, only, reach)

        Setting("Interlaced video") {
            FilterChip(now.deinterlaced, { change { it.copy(deinterlaced = !now.deinterlaced) } }, { Text("Deinterlace") })
        }
        if (main.info.isHdr) {
            Setting("HDR") {
                FilterChip(draft.sdr, { model.chooseSdr(!draft.sdr) }, { Text("Convert to normal colors (SDR)") })
            }
            if (draft.sdr) Small("Of Dolby Vision and HDR10+, the data for single scenes is not used.")
            else if (draft.timeline.segments.any { it.source.info.transfer != main.info.transfer })
                Warning("Not all parts have the same kind of HDR, so some would get wrong colors. Convert everything to normal colors.")
        } else if (draft.timeline.segments.any { it.source.info.isHdr }) Small("HDR parts are converted to the normal colors (SDR) of the main video.")
        if (info.interlaced && !now.deinterlaced) Warning("The file says that this video is interlaced. Deinterlace it if you see fine lines where something moves.")

        if (!now.isNone) TextButton({ change { Effects.NONE } }) { Text("Remove these effects") }
        if (!now.isNone && draft.timeline.segments.size > 1) CopyEffects(draft, segment, model)
        Small("The still picture shows effects exactly. Playing shows them too, apart from what it says. Backwards, the first picture stays until the part ends.")
    }
    asking?.let { Question(it, model, { model.changeSpeed(frames, only, it, keepsPitch = segment.speed.keepsPitch) }) { asking = null } }
}

/** Copies the effects of [segment], all or chosen ones, to the other segments that the user chooses (G1). */
@Composable
private fun CopyEffects(draft: Draft, segment: Segment, model: EditorViewModel) {
    val index = draft.timeline.segments.indexOf(segment)
    val kinds = segment.effects.names
    var left by remember(segment) { mutableStateOf(emptySet<String>()) }
    var to by remember(draft.timeline.segments.size, index) { mutableStateOf(emptySet<Int>()) }
    Heading("Copy these effects")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (kind in kinds) FilterChip(kind !in left, { left = if (kind in left) left - kind else left + kind }, { Text(kind) })
    }
    Text("To", style = MaterialTheme.typography.bodyMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (i in draft.timeline.segments.indices) if (i != index) FilterChip(i in to, { to = if (i in to) to - i else to + i }, { Text("Segment ${i + 1}, ${formatTime(draft.timeline.startUsOf(i))}") })
    }
    val chosen = kinds.toSet() - left
    FilledTonalButton({ model.copyEffects(index, to, chosen); to = emptySet() }, enabled = to.isNotEmpty() && chosen.isNotEmpty()) {
        Text(if (to.size == 1) "Copy to 1 segment" else "Copy to ${to.size} segments")
    }
    if (segment.effects.crop != null || segment.effects.hidden.any { it.path.isNotEmpty() } || segment.effects.subtitles?.track?.let { it >= 0 } == true)
        Small("The crop, an area that follows something and the video's own subtitles go only to segments of the same video.")
}

/** What the panel asks for in a dialog. */
private enum class Ask { Size, Rate, Speed, Freeze }

@Composable
private fun Question(ask: Ask, model: EditorViewModel, onSpeed: (Int) -> Unit, onDone: () -> Unit) = TypingDialog(onDone) { tight ->
    when (ask) {
        Ask.Size -> TextEntry(
            "Size of the result", "Width × height", "Set", tight, onDone, { onDone(); model.chooseSize(it) }, help = "Even numbers from 16 to ${PictureSize.MOST}. For example 1080×1350.",
        ) { parseSize(it) }
        Ask.Rate -> TextEntry(
            "Frame rate", "Frames per second", "Set", tight, onDone, { onDone(); model.chooseRate(it) }, help = "From 1 to 240. For example 30 or 23.976.",
        ) { text -> FrameRate.parse(text)?.takeIf { it.pictures >= it.seconds } }
        Ask.Speed -> TextEntry("Speed", "Times as fast", "Set", tight, onDone, { onDone(); onSpeed(it) }, help = "From 0.25 to 4. For example 1.5 or 0.8.") { Speed.parse(it) }
        Ask.Freeze -> {
            var goesOn by rememberSaveable { mutableStateOf(false) }
            TextEntry(
                "Freeze this frame", "Seconds", "Freeze", tight, onDone, { onDone(); model.freeze(it, goesOn) }, help = "From 0.1 to 600. For example 2.",
                more = { Chips(listOf(false, true), goesOn, { if (it) "The sound goes on" else "The sound pauses" }) { goesOn = it } },
            ) { parseTime(it)?.takeIf { us -> us in 100_000..Motion.LONGEST_US } }
        }
    }
}

private val SPEEDS = listOf(25, 50, 75, 100, 125, 150, 200, 300, 400)
private fun speedName(percent: Int) = if (percent == 100) "Normal" else Speed.labelOf(percent)

/** Such as 1080×1350 or 1080 x 1350, or null. */
fun parseSize(text: String): PictureSize? {
    val (width, height) = Regex("\\s*(\\d{1,5})\\s*[x×X*:]\\s*(\\d{1,5})\\s*").matchEntire(text)?.destructured ?: return null
    return PictureSize(width.toInt(), height.toInt()).takeIf { PictureSize.isPossible(it.width, it.height) }
}

/** Such as 30 or 23.976. */
val FrameRate.label: String get() = plain((pictures * 1000.0 / seconds).roundToInt() / 1000.0)

/** What the chosen rate does to the frames, or null without one. */
val Draft.rateText: String?
    get() {
        val rate = rate ?: return null
        val now = exportSegments.sumOf { it.frames.count() }
        val then = (exportSegments.sumOf { it.durationUs } / 1e6 * rate.pictures / rate.seconds).roundToInt()
        return when {
            then > now -> "About ${then - now} of $then frames are repeated."
            then < now -> "About ${now - then} of $now frames are left out."
            else -> "The number of frames stays the same."
        }
    }

/** What the user sets on the picture, with the numbers for it. */
@Composable
private fun Adjustments(how: Adjusting, now: Effects, info: VideoInfo, frames: IntRange, only: Footage?, model: EditorViewModel) {
    if (how.what == Adjust.Area || how.what == Adjust.Picture || how.what == Adjust.Draw) return GradeAdjustments(how, now, model, frames, only)
    if (how.what != Adjust.Crop) {
        Small("Drag the frame on the picture. It moves evenly from the start to the end.")
        Chips(listOf(Adjust.ZoomStart, Adjust.ZoomEnd), how.what, { it.label }) { model.adjust(how.copy(what = it)) }
        return FilledTonalButton({ model.adjust(null) }) { Text("Done") }
    }
    val whole = now.wholeSize(info)
    Small("Drag the corners, the sides or the middle of the frame on the picture.")
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Chips(listOf(false, true), how.keepsShape, { if (it) "Keep the shape" else "Free" }) { model.adjust(how.copy(keepsShape = it)) }
        FilledTonalButton({ model.adjust(null) }) { Text("Done") }
    }
    val keepsCorners = now.showsCorners(info)
    fun straighten(tilt: Int) = model.changeEffects(frames, only) { it.effects.straightened(tilt.coerceIn(-Effects.MOST_TILT, Effects.MOST_TILT), it.source.info, keepsCorners) }
    var tilt by remember(now.tilt) { mutableFloatStateOf(now.tilt.toFloat()) }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Text("Straighten", style = MaterialTheme.typography.bodyMedium)
        TextButton({ straighten(now.tilt - 1) }, Modifier.semantics { contentDescription = "0.1 degrees to the left" }) { Text("−") }
        Text("${plain(tilt.roundToInt() / 10.0)}°", style = MaterialTheme.typography.bodyMedium)
        TextButton({ straighten(now.tilt + 1) }, Modifier.semantics { contentDescription = "0.1 degrees to the right" }) { Text("+") }
        if (now.tilt != 0) TextButton({ straighten(0) }) { Text("Reset") }
    }
    Slider(
        tilt, { tilt = it }, Modifier.semantics { contentDescription = "Straighten" }, valueRange = -Effects.MOST_TILT.toFloat()..Effects.MOST_TILT.toFloat(),
        onValueChangeFinished = { straighten(tilt.roundToInt()) },
    )
    if (now.tilt != 0) FilterChip(
        keepsCorners, { model.changeEffects(frames, only) { it.effects.copy(crop = null).straightened(it.effects.tilt, it.source.info, !keepsCorners) } }, { Text("Show the empty corners") },
    )
    CropEdges(now.crop ?: Crop.of(whole), whole) { model.setPart(it) }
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
private val OTHER_SIZE = PictureSize(0, 0)
private const val BY_HAND = "By hand…"
private val ZOOMS = linkedMapOf("None" to (ZoomPart.ALL to ZoomPart.ALL)) + listOf(1.2, 1.5, 2.0).flatMap { times ->
    listOf("In, ${plain(times)}×" to (ZoomPart.ALL to ZoomPart.middle(times)), "Out, ${plain(times)}×" to (ZoomPart.middle(times) to ZoomPart.ALL))
}
private val RATES = listOf("23.976", "24", "25", "29.97", "30", "50", "59.94", "60")
private val BORDERS = linkedMapOf(Fade.BLACK to "Black", Fade.WHITE to "White", 0x808080 to "Gray", 0xC62828 to "Red", 0xF9A825 to "Yellow", 0x2E7D32 to "Green", 0x1565C0 to "Blue")
private val FADES = listOf(250_000L, 500_000L, 1_000_000L, 2_000_000L, 3_000_000L, 5_000_000L)
private val COLORS = linkedMapOf(Fade.BLACK to "Black", Fade.WHITE to "White")
