// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.avidmuxport.engine.Container
import app.avidmuxport.engine.CopyPlan
import app.avidmuxport.engine.Draft
import app.avidmuxport.engine.Edit
import app.avidmuxport.engine.ExportChoices
import app.avidmuxport.engine.ExportMode
import app.avidmuxport.engine.Exporter
import app.avidmuxport.engine.MovedCut
import app.avidmuxport.engine.Segment
import app.avidmuxport.engine.Sound
import app.avidmuxport.engine.Timeline
import app.avidmuxport.engine.VideoInfo
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Exports the marked part. */
@Composable
fun ExportSheet(
    state: EditorState,
    draft: Draft,
    onChoose: (ExportChoices) -> Unit,
    onExport: (Edit, Container) -> Unit,
    onPictures: (IntRange, PictureFormat) -> Unit,
    onGoTo: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val marked = draft.marked
    val segments = remember(draft) { draft.markedSegments }
    val main = remember(draft) { state.mainOf(segments) }
    val info = main.source.info
    val container = state.export.container ?: Container.defaultFor(info)
    OptionsSheet("Export", info, container, { onChoose(state.export.copy(container = it)) }, onDismiss) {
        Text(
            (if (draft.allMarked) "The whole edit" else "The marked part, frames ${marked.first}–${marked.last}") +
                ": ${formatTime(segments.sumOf { it.durationUs })}" +
                if (segments.size > 1) " in ${segments.size} segments" else "",
        )
        CopyChoice(state, draft, segments, main, container, { onExport(it, container) }, onGoTo)
        ReencodeChoice(
            title = "Frame-exact",
            about = "Keeps exactly the frames you chose.",
            edit = remember(segments) { Edit(main.source, segments, ExportMode.Reencode) },
            container = container,
            wanted = state.export.sound,
            onSound = { onChoose(state.export.copy(sound = it)) },
            onExport = { onExport(it, container) },
        ) {
            val others = segments.map { it.source }.filter { it != main.source }.distinct()
            if (others.isNotEmpty()) {
                val silent = info.audio.isNotEmpty() && others.any { it.info.audio.isEmpty() }
                Text(
                    "Parts from other videos are fitted into the frame of ${main.name} without cropping." +
                        if (silent) " Parts without sound will be silent." else "",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        val count = marked.count()
        var format by remember { mutableStateOf(PictureFormat.Png) }
        val sizes = segments.map { it.source.info.pictureSize(format) }.distinct()
        Choice(
            title = "Pictures",
            description = "Saves every marked frame as a picture, " +
                (sizes.singleOrNull() ?: "each in the size of its video") + ".",
            problem = ("$count frames are marked. Pictures can be saved for up to $MAX_PICTURES frames at a " +
                "time; mark a shorter part.").takeIf { count > MAX_PICTURES },
            button = if (count == 1) "Save 1 picture" else "Save $count pictures",
            onClick = { onPictures(marked, format) },
        ) {
            Chips(PictureFormat.entries, format, { it.label }) { format = it }
            when {
                format == PictureFormat.Jpeg -> segments.firstNotNullOfOrNull { it.source.info.jpegLoss }?.let { Warning(it) }
                segments.any { it.source.info.isHdr } -> Text(
                    "HDR video: the pictures may look flat in apps that ignore their color information.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

/** [problem] says why the segments cannot be copied. */
private class CopyCheck(val problem: String?, val risky: Boolean)

@Composable
private fun CopyChoice(
    state: EditorState, draft: Draft, segments: List<Segment>, main: OpenVideo, container: Container,
    onExport: (Edit) -> Unit, onGoTo: (Int) -> Unit,
) {
    val plan = remember(segments) { CopyPlan.of(segments) }
    val check by produceState<CopyCheck?>(null, segments, container) {
        value = null
        value = withContext(Dispatchers.IO) {
            val problem = Exporter.joinProblem(segments, container) { state.videos.getValue(it).name }
            CopyCheck(problem, problem == null && Exporter.isRiskyJoin(segments))
        }
    }
    val moves = plan?.moves.orEmpty()
    Choice(
        title = "Lossless",
        description = "Does not re-encode: picture and sound are copied exactly. Can only cut at certain keyframes.",
        problem = check?.problem ?: "This part has no place where the video can be cut cleanly.".takeIf { plan == null },
        ready = check != null,
        button = when (moves.size) {
            0 -> "Export without re-encoding"
            1 -> "Move 1 cut and export"
            else -> "Move ${moves.size} cuts and export"
        },
        onClick = { plan?.let { onExport(Edit(main.source, it.segments, ExportMode.Copy)) } },
    ) {
        if (plan == null) return@Choice
        if (moves.isEmpty()) Text("All cuts are clean and stay where they are.", style = MaterialTheme.typography.bodyMedium)
        else {
            Text(
                if (segments.size > 1) "These cuts are not at clean places and would move to the nearest ones:"
                else "These ends are not at clean places and would move outward, so that nothing you chose is lost:",
                style = MaterialTheme.typography.bodyMedium,
            )
            val shown = remember(segments) { Timeline.of(segments) }
            for (move in moves) {
                val range = shown.framesOf(move.segment)
                MovedCutRow(move, segments, draft.timeline, draft.marked.first + if (move.isEnd) range.last else range.first, onGoTo)
            }
            if (plan.vanished > 0) Warning(
                (if (plan.vanished == 1) "One cut" else "${plan.vanished} cuts") +
                    " would disappear: with the ends moved, nothing is left out there.",
            )
        }
        Text(
            "Length ${formatTime(plan.segments.sumOf { it.durationUs })}" +
                if (moves.isEmpty()) "" else " instead of ${formatTime(segments.sumOf { it.durationUs })}",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
        )
        if (check?.risky == true) Warning(
            "These parts were encoded with different settings. The settings are stored inside the video, " +
                "and some players may stop or show errors where they change.",
        )
    }
}

/** [frame] is where the cut is in the edit. */
@Composable
private fun MovedCutRow(move: MovedCut, segments: List<Segment>, timeline: Timeline, frame: Int, onGoTo: (Int) -> Unit) {
    val index = segments[move.segment].source.index
    val us = if (move.isEnd) index.endUs(move.possible) - index.endUs(move.chosen) else index.startUs(move.possible) - index.startUs(move.chosen)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            (if (segments.size > 1) "Segment ${move.segment + 1} " else "") +
                (if (move.isEnd) "ends at ${formatTime(timeline.endUs(frame))}" else "starts at ${formatTime(timeline.startUs(frame))}") +
                " (frame $frame): ${frames(abs(move.shift))} ${if (move.shift < 0) "earlier" else "later"}, ${formatTime(abs(us))}",
            Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
        )
        TextButton({ onGoTo(frame) }) { Text("Go to") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OptionsSheet(
    title: String, info: VideoInfo, container: Container, onContainer: (Container) -> Unit, onDismiss: () -> Unit,
    choices: @Composable ColumnScope.() -> Unit,
) {
    val state = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    ModalBottomSheet(onDismiss, sheetState = state) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text("File type")
                Chips(Container.entries, container, { it.label }, onContainer)
            }
            if (info.otherTracks > 0) Text(
                "Subtitles and other extra tracks in this file will not be exported.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            choices()
        }
    }
}

@Composable
fun <T> Chips(all: List<T>, chosen: T, label: (T) -> String, onChoose: (T) -> Unit) =
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        all.forEach { FilterChip(it == chosen, { onChoose(it) }, { Text(label(it)) }) }
    }

@Composable
private fun Warning(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)

/** What re-encoding will do to a video, found out in the background as it tries the phone's encoder. */
private class Reencoding(val codec: String, val warnings: List<String>)

/** [problem] says why the original sound cannot be kept. */
private class SoundPlan(val problem: String?)

@Composable
private fun ReencodeChoice(
    title: String, about: String, edit: Edit, container: Container, wanted: Sound, onSound: (Sound) -> Unit,
    onExport: (Edit) -> Unit, details: @Composable () -> Unit,
) {
    val plan by produceState<Reencoding?>(null, edit) {
        value = withContext(Dispatchers.Default) { Reencoding(Exporter.reencodedAs(edit.main), Exporter.reencodeWarnings(edit)) }
    }
    val soundPlan by produceState<SoundPlan?>(null, edit, container) {
        value = null
        value = withContext(Dispatchers.IO) { SoundPlan(Exporter.originalSoundProblem(edit, container)) }
    }
    val sound = if (soundPlan?.problem == null) wanted else Sound.Aac
    val hasSound = edit.segments.any { it.source.info.audio.isNotEmpty() }
    var asking by remember { mutableStateOf(false) }
    val warnings = plan?.warnings.orEmpty()
    val export = { onExport(edit.copy(sound = sound)) }
    Choice(
        title = title,
        description = "$about Re-encodes the picture" + plan?.let { " to ${it.codec}" }.orEmpty() +
            ", which takes longer and loses a little quality.",
        problem = null,
        ready = plan != null && soundPlan != null,
        button = "Re-encode and export",
        onClick = { if (warnings.isEmpty()) export() else asking = true },
    ) {
        details()
        if (hasSound) {
            val problem = soundPlan?.problem
            if (problem == null) {
                Chips(Sound.entries, sound, { it.label }, onSound)
                if (sound == Sound.Original) Text(
                    "The original sound can only be cut between its packets, so it may start or stop up to 50 ms from the picture.",
                    style = MaterialTheme.typography.bodySmall,
                )
            } else Text("The sound will be converted to AAC. $problem", style = MaterialTheme.typography.bodyMedium)
        }
        warnings.forEach { Warning(it) }
    }
    if (asking) Question(
        "The result will differ", warnings.joinToString("\n\n"), "Export anyway", { asking = false; export() }, { asking = false },
    )
}

private const val MAX_PICTURES = 300

private fun VideoInfo.pictureSize(format: PictureFormat): String =
    (if (rotation % 180 == 0) "$width×$height" else "$height×$width") +
        if (bitDepth > 8 && format == PictureFormat.Png) ", 16 bits per channel" else ", 8 bits per channel"

/** What a JPEG of this video cannot hold, or null when nothing is missing. */
val VideoInfo.jpegLoss: String?
    get() = when {
        isHdr -> "JPEG cannot hold this HDR video's $bitDepth-bit brightness range. The picture is reduced to 8 bits " +
            "without converting its brightness, so it will look flat and pale. PNG keeps everything."
        bitDepth > 8 -> "JPEG holds 8 bits per channel and this video has $bitDepth, so smooth areas such as skies may " +
            "show bands. PNG keeps everything."
        else -> null
    }

@Composable
private fun Choice(
    title: String, description: String, problem: String?, button: String, onClick: () -> Unit,
    ready: Boolean = true, details: @Composable () -> Unit,
) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(description, style = MaterialTheme.typography.bodyMedium)
            if (problem == null) details()
            else Text(problem, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            Button(onClick, Modifier.fillMaxWidth(), enabled = ready && problem == null) { Text(button) }
        }
    }
}

private fun frames(n: Int) = if (n == 1) "1 frame" else "$n frames"

/** Progress and outcome of the current export. */
@Composable
fun ExportStatus(state: ExportState, onCancel: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    when (state) {
        ExportState.Idle -> {}
        is ExportState.Failed -> Notice("Export failed. ${state.message}", onDismiss)
        is ExportState.Running -> Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
            Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 8.dp), Arrangement.spacedBy(6.dp)) {
                    Text("Exporting ${state.title}, ${(state.progress * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator({ state.progress }, Modifier.fillMaxWidth())
                }
                TextButton(onCancel) { Text("Cancel") }
            }
        }
        is ExportState.Saved -> Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
            Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Saved to ${state.place}" + state.note?.let { "\n$it" }.orEmpty(),
                    Modifier.weight(1f).padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium,
                )
                TextButton({
                    val view = Intent(Intent.ACTION_VIEW).setDataAndType(state.uri, state.mimeType)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    try {
                        context.startActivity(view)
                    } catch (_: ActivityNotFoundException) {
                        // Nothing on the phone opens this type; the path above still says where it is.
                    }
                }) { Text("View") }
                TextButton(onDismiss) { Text("OK") }
            }
        }
    }
}
