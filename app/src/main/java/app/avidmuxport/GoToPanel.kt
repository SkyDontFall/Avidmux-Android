// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.avidmuxport.engine.Draft
import app.avidmuxport.engine.Scenes
import app.avidmuxport.engine.Sensitivity
import kotlin.math.abs

/** Every place one can jump to. It stays open, so that the user can jump several times in a row. */
@Composable
fun GoToPanel(state: EditorState, draft: Draft, model: EditorViewModel, onClose: () -> Unit) {
    val scenes = state.scenes
    val timeline = draft.timeline
    val frame = draft.frame
    var typing by rememberSaveable { mutableStateOf(false) }
    /** The frame that is getting a name. */
    var naming by rememberSaveable { mutableStateOf<Int?>(null) }
    var silent by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Go to", Modifier.padding(end = 12.dp), style = MaterialTheme.typography.titleMedium)
            Text(
                "${formatTime(draft.positionUs)}  frame $frame", Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            )
            IconAction(R.drawable.ic_close, "Close") { onClose() }
        }
        TimeJumps(draft, model)

        @Composable
        fun places(vararg all: Pair<String, Int?>) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            for ((label, target) in all) Place(label, target != null && target != frame, Modifier.weight(1f)) { target?.let(model::goTo) }
        }
        places("First frame" to 0, "Last frame" to timeline.lastFrame)
        // The end of the video has no frame of its own.
        places("Start marker" to draft.markers.start.coerceAtMost(timeline.lastFrame), "End marker" to draft.markers.end.coerceAtMost(timeline.lastFrame))
        places("Previous cut" to timeline.cutBefore(frame), "Next cut" to timeline.cutAfter(frame))
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Place("Previous black frame", frame > 0, Modifier.weight(1f)) { model.findBlack(backward = true) }
            Place("Next black frame", frame < timeline.lastFrame, Modifier.weight(1f)) { model.findBlack(backward = false) }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Place("Find scene changes…", timeline.frameCount > 1, Modifier.weight(1f)) { model.findScenes() }
            Place("Find silent parts…", state.heardTrack != null, Modifier.weight(1f)) { model.pause(); silent = true }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Place("Time…", true, Modifier.weight(1f)) { typing = true }
            Place("Name this frame…", draft.named.none { it.frame == frame }, Modifier.weight(1f)) { model.pause(); naming = frame }
        }
        for (marker in draft.named) Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ model.goTo(marker.frame) }, Modifier.weight(1f), enabled = marker.frame != frame) {
                Text(marker.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Text(formatTime(timeline.startUs(marker.frame)), Modifier.padding(start = 8.dp))
            }
            IconAction(R.drawable.ic_edit, "Rename ${marker.name}") { naming = marker.frame }
            IconAction(R.drawable.ic_delete, "Remove ${marker.name}") { model.removeName(marker) }
        }
    }
    scenes?.let { ScenesFound(it, model) }
    if (silent) FindSilencesDialog(state, draft, { silent = false }) { limit, shortest ->
        silent = false
        // The timeline shows what is found, and this panel can lie over it.
        onClose()
        model.findSilences(limit, shortest)
    }
    if (typing) TypingDialog({ typing = false }) { tight ->
        TimeEntry(timeline.durationUs, tight, { typing = false }) { typing = false; model.goToTime(it) }
    }
    naming?.let { at ->
        val marker = draft.named.find { it.frame == at }
        TypingDialog({ naming = null }) { tight ->
            NameEntry(marker?.name ?: draft.freeName(), marker == null, tight, { naming = null }) { name ->
                naming = null
                if (marker == null) model.nameFrame(name) else model.rename(marker, name)
            }
        }
    }
}

/** Nothing changes until the user has seen how many there are. */
@Composable
private fun ScenesFound(scenes: Scenes, model: EditorViewModel) {
    var sensitivity by rememberSaveable { mutableStateOf(Sensitivity.Normal) }
    val starts = scenes.starts(sensitivity)
    AlertDialog(
        onDismissRequest = { model.useScenes(emptyList()) },
        title = { Text(when (starts.size) { 0 -> "No scene changes"; 1 -> "1 scene change"; else -> "${starts.size} scene changes" }) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Sensitivity")
                Chips(Sensitivity.entries, sensitivity, { it.label }) { sensitivity = it }
                Text("Each one gets a named marker. Nothing is cut. Slow fades from one scene to the next are not found.")
            }
        },
        confirmButton = { TextButton({ model.useScenes(starts) }, enabled = starts.isNotEmpty()) { Text("Set markers") } },
        dismissButton = { TextButton({ model.useScenes(emptyList()) }) { Text("Cancel") } },
    )
}

@Composable
private fun Place(label: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) =
    FilledTonalButton(onClick, modifier, enabled, contentPadding = PaddingValues(horizontal = 4.dp)) {
        Text(label, textAlign = TextAlign.Center)
    }

@Composable
fun TimeJumps(draft: Draft, model: EditorViewModel) = FlowRow(
    // With large text, eight of them do not fit side by side.
    Modifier.fillMaxWidth(), maxItemsInEachRow = if (LocalDensity.current.fontScale > 1.2f) 4 else 8,
) {
    for (seconds in listOf(-60, -4, -2, -1, 1, 2, 4, 60)) {
        val label = if (seconds < 0) "Back ${-seconds} s" else "Forward $seconds s"
        TextButton(
            { model.jump(seconds) }, Modifier.weight(1f).semantics { contentDescription = label },
            enabled = if (seconds < 0) draft.frame > 0 else draft.frame < draft.timeline.lastFrame, contentPadding = PaddingValues(0.dp),
        ) { Text((if (seconds < 0) "−" else "+") + "${abs(seconds)}s", maxLines = 1, softWrap = false) }
    }
}

/** The first of "Marker 1", "Marker 2" and so on that is not in use. */
private fun Draft.freeName(): String = generateSequence(1) { it + 1 }.map { "Marker $it" }.first { name -> named.none { it.name == name } }
