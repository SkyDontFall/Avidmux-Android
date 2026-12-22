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
import app.avidmuxport.engine.Edit
import app.avidmuxport.engine.Exporter
import app.avidmuxport.engine.FrameIndex
import app.avidmuxport.engine.Sound
import app.avidmuxport.engine.VideoInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun ExportSheet(
    video: OpenVideo,
    range: IntRange,
    onExport: (Edit, Container) -> Unit,
    onPictures: (IntRange, PictureFormat) -> Unit,
    onDismiss: () -> Unit,
) {
    val source = video.source
    var container by remember { mutableStateOf(Container.defaultFor(source.info)) }
    val copy = remember(range) { Edit.losslessTrim(source, range) }
    val problem = remember(container) { Exporter.copyProblem(source, container) }
    OptionsSheet("Export", source.info, container, { container = it }, onDismiss) {
        Choice(
            title = "Lossless trim",
            description = "Does not re-encode: picture and sound are copied exactly. Can only cut at keyframes.",
            problem = problem ?: "This range has no place where the video can be cut cleanly.".takeIf { copy == null },
            button = "Export without re-encoding",
            onClick = { copy?.let { onExport(it, container) } },
        ) {
            copy?.let { SnappedTimes(source.index, range, it.segments.single().frames) }
        }
        ReencodeChoice(
            title = "Frame-exact trim",
            about = "Keeps exactly the frames you chose.",
            edit = remember(range) { Edit.exactTrim(source, range) },
            container = container,
            onExport = { onExport(it, container) },
        ) { SnappedTimes(source.index, range, range) }
        val count = range.count()
        var format by remember { mutableStateOf(PictureFormat.Png) }
        Choice(
            title = "Pictures",
            description = "Saves every frame of the range as a picture, ${source.info.pictureSize(format)}.",
            problem = ("The range has $count frames. Pictures can be saved for up to $MAX_PICTURES frames at a " +
                "time; choose a shorter range.").takeIf { count > MAX_PICTURES },
            button = if (count == 1) "Save 1 picture" else "Save $count pictures",
            onClick = { onPictures(range, format) },
        ) {
            Chips(PictureFormat.entries, format, { it.label }) { format = it }
            when {
                format == PictureFormat.Jpeg -> source.info.jpegLoss?.let { Warning(it) }
                source.info.isHdr -> Text(
                    "HDR video: the pictures may look flat in apps that ignore their color information.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

/** Confirms where [clip] goes before the video is rendered with it. */
@Composable
fun InsertSheet(
    video: OpenVideo, clip: OpenVideo, frame: Int, onExport: (Edit, Container) -> Unit, onDismiss: () -> Unit,
) {
    val index = video.source.index
    var container by remember { mutableStateOf(Container.defaultFor(video.source.info)) }
    var atEnd by remember { mutableStateOf(false) }
    val at = if (atEnd) index.count else frame
    val edit = remember(at) { Edit.insert(video.source, clip.source, at) }
    OptionsSheet("Insert clip", video.source.info, container, { container = it }, onDismiss) {
        if (frame == index.lastFrame) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            FilterChip(!atEnd, { atEnd = false }, { Text("Before the last frame") })
            FilterChip(atEnd, { atEnd = true }, { Text("After the end") })
        }
        ReencodeChoice(
            title = clip.name,
            about = "Plays the whole clip, then continues the video.",
            edit = edit,
            container = container,
            onExport = { onExport(it, container) },
        ) {
            val start = if (atEnd) index.durationUs else index.startUs(frame)
            Text(
                "Starts at ${formatTime(start)}" + (if (atEnd) ", after the last frame" else ", in front of frame $frame") +
                    "\nClip ${formatTime(clip.source.index.durationUs)}, result ${formatTime(edit.durationUs)}",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
            )
            val silent = clip.source.info.audio.isEmpty() && video.source.info.audio.isNotEmpty()
            Text(
                "The clip is fitted into the video's frame without cropping." +
                    if (silent) " It has no sound, so that part will be silent." else "",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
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
    title: String, about: String, edit: Edit, container: Container, onExport: (Edit) -> Unit,
    details: @Composable () -> Unit,
) {
    val plan by produceState<Reencoding?>(null, edit) {
        value = withContext(Dispatchers.Default) { Reencoding(Exporter.reencodedAs(edit.main), Exporter.reencodeWarnings(edit)) }
    }
    val soundPlan by produceState<SoundPlan?>(null, edit, container) {
        value = null
        value = withContext(Dispatchers.IO) { SoundPlan(Exporter.originalSoundProblem(edit, container)) }
    }
    var wanted by remember { mutableStateOf(Sound.Original) }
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
                Chips(Sound.entries, sound, { it.label }) { wanted = it }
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

@Composable
private fun SnappedTimes(index: FrameIndex, chosen: IntRange, actual: IntRange) {
    Column {
        Snapped("Starts", index.startUs(actual.first), actual.first, actual.first - chosen.first)
        Snapped("Ends", index.endUs(actual.last), actual.last, actual.last - chosen.last)
        Text(
            "Length ${formatTime(index.endUs(actual.last) - index.startUs(actual.first))}",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun Snapped(label: String, timeUs: Long, frame: Int, moved: Int) {
    val shift = when {
        moved == 0 -> "as chosen"
        moved < 0 -> "${frames(-moved)} earlier than chosen"
        else -> "${frames(moved)} later than chosen"
    }
    Text(
        "$label at ${formatTime(timeUs)} (frame $frame), $shift",
        style = MaterialTheme.typography.bodyMedium,
        color = if (moved == 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
    )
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
