// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.text.format.Formatter
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.avidmuxport.engine.Animation
import app.avidmuxport.engine.AnimationType
import app.avidmuxport.engine.EngineException
import app.avidmuxport.engine.LayersOver
import app.avidmuxport.engine.OutputPicture
import app.avidmuxport.engine.Segment
import app.avidmuxport.engine.Timeline
import app.avidmuxport.engine.VideoInfo
import app.avidmuxport.engine.lengthUs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Saves the part as an image that plays by itself. */
@Composable
fun AnimationChoice(info: VideoInfo, segments: List<Segment>, output: OutputPicture?, layers: LayersOver?, isHdr: Boolean, onSave: (Animation) -> Unit) {
    // Folded, as finding out the size takes work.
    var open by rememberSaveable { mutableStateOf(false) }
    val about = "Saves an image file that plays by itself in chats and on web pages, without sound."
    if (!open) return Choice("GIF or animated WebP", about, null, "Set up", { open = true }, exports = false) {}

    val length = segments.lengthUs
    val fps = segments.sumOf { it.frames.count() } * 1e6 / length
    var type by rememberSaveable { mutableStateOf(AnimationType.Gif) }
    var side by rememberSaveable { mutableIntStateOf(480) }
    var rate by rememberSaveable { mutableStateOf<Int?>(12) }
    var plays by rememberSaveable { mutableIntStateOf(0) }
    var quality by rememberSaveable { mutableIntStateOf(75) }
    fun sizeOf(longest: Int) = if (output != null) Animation.sizeOf(output.size, longest) else Animation.sizeOf(info, longest)
    val (width, height) = sizeOf(side)
    val animation = Animation(type, width, height, rate?.takeIf { it < fps }, plays, quality)
    val context = LocalContext.current
    /** Null while it is being found out. */
    val size by produceState<Result<Long>?>(null, animation, segments, output, layers) {
        value = null
        delay(300)
        value = withContext(Dispatchers.Default) {
            try {
                Result.success(animation.expectedBytes(segments, { isActive }, output, layers))
            } catch (e: CancellationException) {
                throw e
            } catch (e: EngineException) {
                Result.failure(e)
            }
        }
    }
    Choice(
        "GIF or animated WebP", about, null, "Save as ${type.label}", { onSave(animation) },
    ) {
        Chips(AnimationType.entries, type, { it.label }) { type = it }
        Setting("Size") {
            val all = sizeOf(Int.MAX_VALUE).let { (w, h) -> maxOf(w, h) }
            fun name(longest: Int) = sizeOf(longest).let { (w, h) -> "$w×$h" }
            Picker(name(side), Animation.SIDES.filter { it < all } + all.coerceAtMost(MOST_SIDE), ::name) { side = it }
        }
        Setting("Frames per second") {
            fun name(rate: Int?) = rate?.toString() ?: if (fps > 50.5) "50, the most" else "All, ${plain((fps * 100).roundToInt() / 100.0)}"
            Picker(name(animation.rate), Animation.RATES.filter { it < fps } + null, ::name) { rate = it }
        }
        Setting("Plays") {
            fun name(times: Int) = when (times) { 0 -> "Forever"; 1 -> "Once"; else -> "$times times" }
            Picker(name(plays), listOf(0, 1, 2, 3, 5, 10), ::name) { plays = it }
        }
        if (type == AnimationType.WebP) Setting("Quality") {
            Picker(QUALITIES.getValue(quality), QUALITIES.keys.toList(), QUALITIES::getValue) { quality = it }
        }
        when (val s = size) {
            null -> {
                Small("Finding out the size…")
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            else -> s.fold({ Text("About ${Formatter.formatShortFileSize(context, it)} for ${formatTime(length)}") }, { Warning(it.message!!) })
        }
        if (length > Animation.SUGGESTED_US) Warning("Up to 10 seconds are usual. Longer ones get large, and many apps show them slowly or not at all. Mark a shorter part, or export a video.")
        if (type == AnimationType.Gif) Small("GIF has only 256 colors. WebP looks better and is smaller, but fewer apps know it.")
        if (isHdr) Warning("This is an HDR video, and ${type.label} cannot hold that. Its colors are converted to normal ones.")
    }
}

private const val MOST_SIDE = 1920
private val QUALITIES = linkedMapOf(50 to "Small file", 75 to "Good", 90 to "Very good", Animation.LOSSLESS to "Without loss")

/** Saves one picture with many frames of the part. */
@Composable
fun ContactSheetChoice(aspect: Double, timeline: Timeline, range: IntRange, onSave: (ContactSheet, PictureFormat) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val about = "Saves one picture that shows frames of the whole part in a grid."
    if (!open) return Choice("Contact sheet", about, null, "Set up", { open = true }, exports = false) {}

    var columns by rememberSaveable { mutableIntStateOf(4) }
    var rows by rememberSaveable { mutableIntStateOf(4) }
    var width by rememberSaveable { mutableIntStateOf(1920) }
    var times by rememberSaveable { mutableStateOf(true) }
    var format by rememberSaveable { mutableStateOf(PictureFormat.Jpeg) }
    val sheet = ContactSheet(columns, rows, width, times)
    val frames = sheet.frames(timeline, range)
    val layout = sheet.Layout(aspect, frames.size)
    Choice("Contact sheet", about, null, "Save contact sheet", { onSave(sheet, format) }) {
        Chips(PictureFormat.entries, format, { it.label }) { format = it }
        Setting("Columns") { Picker("$columns", (1..10).toList(), { "$it" }) { columns = it } }
        Setting("Rows") { Picker("$rows", (1..20).toList(), { "$it" }) { rows = it } }
        Setting("Width") { Picker("$width pixels", ContactSheet.WIDTHS, { "$it pixels" }) { width = it } }
        SwitchRow("Times", null, "Below each frame, counted from the start of the edit", times) { times = it }
        Text("${frames.size} frames, ${layout.width}×${layout.height} pixels", style = MaterialTheme.typography.bodyMedium)
        if (layout.width < width) Small("It would be too large in the width you chose.")
    }
}
