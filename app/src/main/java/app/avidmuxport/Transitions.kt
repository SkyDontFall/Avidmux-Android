// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.avidmuxport.engine.Draft
import app.avidmuxport.engine.Transition
import app.avidmuxport.engine.TransitionKind

private val LENGTHS = listOf(250_000L, 500_000L, 1_000_000L, 2_000_000L, 3_000_000L)

private fun seconds(us: Long) = "${plain(us / 1e6)} s"

/** How much shorter the transitions make the edit, or null without any. */
fun Draft.transitionsText(): String? = timeline.segments.drop(1).sumOf { it.transition?.lengthUs ?: 0 }.takeIf { it > 0 }?.let { "Transitions −${seconds(it)}" }

/** The transition at one cut of the edit, at first the one before the current part. */
@Composable
fun TransitionSheet(draft: Draft, model: EditorViewModel, onDismiss: () -> Unit) = Sheet("Transitions", onDismiss) {
    val segments = draft.timeline.segments
    if (segments.size < 2) {
        Small("Transitions go between two parts. Cut or add a part first.")
        return@Sheet
    }
    var cut by rememberSaveable { mutableIntStateOf(draft.timeline.segmentAt(draft.frame).coerceIn(1, segments.lastIndex)) }
    val at = cut.coerceAtMost(segments.lastIndex)
    val cuts = (1..segments.lastIndex).toList()
    fun name(i: Int) = "Part $i to part ${i + 1}, at ${formatTime(draft.timeline.startUsOf(i))}"
    Setting("Cut") { Picker(name(at), cuts, ::name) { cut = it } }
    val now = segments[at].transition
    val longest = draft.timeline.longestTransitionUs(at)
    Setting("Kind") {
        Picker(now?.kind?.label ?: "None", listOf(null) + TransitionKind.entries, { it?.label ?: "None" }) { kind ->
            val length = minOf(now?.lengthUs ?: 500_000L, longest ?: 0)
            model.changeTransition(listOf(at), kind?.let { if (length >= Transition.SHORTEST_US) Transition(it, length) else null })
        }
    }
    if (longest == null) Small("The parts here are too short for a transition.")
    if (now == null) return@Sheet
    Setting("Length") {
        Picker(seconds(now.lengthUs), LENGTHS.filter { it <= (longest ?: 0) }, ::seconds) { model.changeTransition(listOf(at), now.copy(lengthUs = it)) }
    }
    Small("This one makes the edit ${seconds(now.lengthUs)} shorter.")
    OutlinedButton({ model.changeTransition(cuts, now) }, Modifier.fillMaxWidth()) { Text("Use on every cut") }
}
