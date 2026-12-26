// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.avidmuxport.engine.Draft
import app.avidmuxport.engine.SHORTEST_SILENCE_US
import app.avidmuxport.engine.SILENCE_LIMIT
import app.avidmuxport.engine.Timeline

/** Silent parts that were found in this [timeline], as frames of it. Nothing is removed before the user says so. */
class Silences(val timeline: Timeline, val parts: List<IntRange>) {
    /** How much would go. */
    val goneUs: Long get() = parts.sumOf { timeline.endUs(it.last) - timeline.startUs(it.first) }
}

private val LIMITS = listOf(-60, -50, -40, -30, -20)
private val SHORTEST = listOf(300_000L, 500_000L, 1_000_000L, 2_000_000L, 5_000_000L)

/** Asks how quiet and how long silence is: [onFind] hears the limit in dB and the length in microseconds. */
@Composable
fun FindSilencesDialog(state: EditorState, draft: Draft, onClose: () -> Unit, onFind: (Int, Long) -> Unit) {
    var limit by rememberSaveable { mutableIntStateOf(SILENCE_LIMIT) }
    var shortest by rememberSaveable { mutableLongStateOf(SHORTEST_SILENCE_US) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Find silent parts") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Quieter than")
                Chips(LIMITS, limit, { "−${-it} dB" }) { limit = it }
                Text("For at least")
                Chips(SHORTEST, shortest, ::formatSeconds) { shortest = it }
                Text(
                    "In track ${state.heardNumber + 1}, which you hear, " + (if (draft.markers.isEmpty || draft.allMarked) "in all of the video" else "in the marked part") +
                        ". 0.1 s stays at each end, so that words are not cut. You see them before anything is removed.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton({ onFind(limit, shortest) }) { Text("Find") } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

/** Below the timeline, which marks them: how much would go, and the choice. */
@Composable
fun SilencesFound(found: Silences, model: EditorViewModel, modifier: Modifier = Modifier) {
    val count = found.parts.size
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            "${if (count == 1) "1 silent part" else "$count silent parts"}: ${formatSeconds(found.goneUs)} would go. In a copy, cuts move to keyframes.",
            Modifier.weight(1f).padding(end = 8.dp), style = MaterialTheme.typography.bodySmall,
        )
        TextButton({ model.useSilences(false) }) { Text("Keep") }
        TextButton({ model.useSilences(true) }) { Text("Remove") }
    }
}
