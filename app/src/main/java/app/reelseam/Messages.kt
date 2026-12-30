// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

/** How long a message stays that only says that something worked. */
const val SHORT_MESSAGE_MS = 6_000L

/** Everything the app has to say at the moment. It lies over the controls, never over the picture, and changes no sizes. */
@Composable
fun Messages(state: EditorState, export: ExportState, problem: String?, onProblemSeen: () -> Unit, model: EditorViewModel, modifier: Modifier = Modifier) {
    Column(modifier.padding(horizontal = 8.dp).padding(bottom = 4.dp), Arrangement.spacedBy(8.dp)) {
        if (problem != null) Notice(problem, onProblemSeen)
        state.message?.let { Notice(it, model::dismissMessage) }
        state.done?.let {
            ShortLived(it, model::dismissMessage)
            Message(it, ReelColors.SurfaceElevated) { TextButton(model::dismissMessage) { Text("OK") } }
        }
        ExportStatus(state, export, model)
    }
}

/** Something that did not work, or that the user has to know. It stays until they close it. */
@Composable
fun Notice(text: String, onDismiss: () -> Unit) = Message(text, MaterialTheme.colorScheme.errorContainer) {
    TextButton(onDismiss) { Text("OK", color = MaterialTheme.colorScheme.onErrorContainer) }
}

/** With [many] buttons, these stand below the text, which would be too narrow beside them. */
@Composable
private fun Message(text: String, color: Color, many: Boolean = false, buttons: @Composable () -> Unit) =
    Surface(shape = MaterialTheme.shapes.medium, color = color, border = BorderStroke(1.dp, ReelColors.HairlineStrong)) {
        Column {
            Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text, Modifier.weight(1f).padding(top = 8.dp, bottom = if (many) 0.dp else 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (!many) buttons()
            }
            if (many) Row(Modifier.align(Alignment.End)) { buttons() }
        }
    }

/** Closes a message by itself. Only time when the app is on screen counts, and Android can ask for more of it. */
@Composable
private fun ShortLived(message: Any, onEnd: () -> Unit) {
    val end by rememberUpdatedState(onEnd)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(message) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(accessibility?.calculateRecommendedTimeoutMillis(SHORT_MESSAGE_MS, containsText = true, containsControls = true) ?: SHORT_MESSAGE_MS)
            end()
        }
    }
}

/** Progress and outcome of the current export. */
@Composable
private fun ExportStatus(editor: EditorState, state: ExportState, model: EditorViewModel) {
    val context = LocalContext.current
    when (state) {
        ExportState.Idle -> {}
        is ExportState.Failed -> {
            val again = state.software
            val text = if (state.waits) state.message else "Export failed. ${state.message}"
            if (again == null) Notice(text, model::dismissExport)
            else Message(text, MaterialTheme.colorScheme.errorContainer, many = true) {
                val color = MaterialTheme.colorScheme.onErrorContainer
                TextButton({ model.tryInSoftware(again) }) { Text("Export with software", color = color) }
                TextButton(model::dismissExport) { Text("OK", color = color) }
            }
        }
        is ExportState.Running -> if (state.paused != null) {
            Message("The queue waits, as ${state.paused}. It goes on by itself.", ReelColors.SurfaceElevated) {
                TextButton(model::goOnAnyway) { Text("Go on now") }
            }
        } else Surface(shape = MaterialTheme.shapes.medium, color = ReelColors.SurfaceElevated, border = BorderStroke(1.dp, ReelColors.HairlineStrong)) {
            Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 8.dp), Arrangement.spacedBy(6.dp)) {
                    val waiting = if (state.waiting > 0) ", ${state.waiting} more waiting" else ""
                    Text("Exporting ${state.title}, ${state.tryText}${(state.progress * 100).toInt()}%$waiting", style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator({ state.progress }, Modifier.fillMaxWidth())
                }
                if (state.queued) TextButton({ model.showQueue(true) }) { Text("List") }
                TextButton(model::cancelExport) { Text("Cancel") }
            }
        }
        is ExportState.Saved -> {
            // A note is about the result, so the user has to see it.
            if (state.note == null) ShortLived(state, model::dismissExport)
            val canCompare = editor.canCompare(state)
            Message("Saved to ${state.place}" + state.note?.let { "\n$it" }.orEmpty(), ReelColors.SurfaceElevated, many = canCompare) {
                if (canCompare) TextButton({ model.compare(state) }) { Text("Compare") }
                TextButton({ if (!context.view(state)) model.cannotView(state) }) { Text("View") }
                TextButton(model::dismissExport) { Text("OK") }
            }
        }
    }
}

/** Opens a saved file in another app. False if there is none for it. */
fun Context.view(saved: ExportState.Saved): Boolean = try {
    startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(saved.uri, saved.mimeType).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    true
} catch (_: ActivityNotFoundException) {
    false
}
