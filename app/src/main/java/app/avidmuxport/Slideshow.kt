// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.net.Uri
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import app.avidmuxport.engine.Transition
import app.avidmuxport.engine.TransitionKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One picture that is used as a video of [frames] equal frames: one that stands still, more for a slow zoom. */
data class Photo(val uri: Uri, val frames: Int) {
    val address: Uri get() = uri.buildUpon().encodedFragment("$KIND&$frames").build()

    companion object {
        private const val KIND = "photo"
        const val PER_SECOND = 30

        /** Null for the address of anything else. */
        fun of(address: Uri): Photo? {
            val frames = address.encodedFragment?.removePrefix("$KIND&")?.takeIf { address.encodedFragment!!.startsWith("$KIND&") }?.toIntOrNull()
            return Photo(address.buildUpon().encodedFragment(null).build(), frames?.takeIf { it in 1..18_000 } ?: return null)
        }
    }
}

private val TIMES = listOf(1, 2, 3, 5, 8, 10)

/** Order, time each, transition and slow zoom for these photos. The result is a normal edit. */
@Composable
fun SlideshowSheet(chosen: List<Uri>, state: EditorState, model: EditorViewModel, onDismiss: () -> Unit) = Sheet("Slideshow", onDismiss) {
    var photos by rememberSaveable(chosen) { mutableStateOf<List<Uri>>(ArrayList(chosen)) }
    var seconds by rememberSaveable { mutableIntStateOf(3) }
    var kind by rememberSaveable { mutableStateOf<TransitionKind?>(TransitionKind.Crossfade) }
    var zoom by rememberSaveable { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val names by produceState(emptyMap<Uri, String>(), chosen) {
        val loader = VideoLoader(context.applicationContext)
        value = withContext(Dispatchers.IO) { chosen.associateWith(loader::displayName) }
    }
    fun move(from: Int, to: Int) { photos = ArrayList(photos).apply { add(to, removeAt(from)) } }
    photos.forEachIndexed { i, uri ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val name = names[uri] ?: "…"
            Text("${i + 1}. $name", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            TextButton({ move(i, i - 1) }, enabled = i > 0) { Text("Up") }
            TextButton({ move(i, i + 1) }, enabled = i < photos.lastIndex) { Text("Down") }
            TextButton({ photos = ArrayList(photos).apply { removeAt(i) } }, enabled = photos.size > 1) { Text("Remove") }
        }
    }
    Setting("Time for each photo") { Picker("$seconds s", TIMES, { "$it s" }) { seconds = it } }
    Setting("Transition") { Picker(kind?.label ?: "None", listOf(null) + TransitionKind.entries, { it?.label ?: "None" }) { kind = it } }
    Small("A transition takes half a second of both photos, so the slideshow gets shorter by that.")
    FilterChip(zoom, { zoom = !zoom }, { Text("Slow zoom") })
    fun make() {
        model.slideshow(photos, seconds, kind?.let { Transition(it, TRANSITION_US) }, zoom)
        onDismiss()
    }
    Button({ if (state.lastSession != null || state.draft != null && state.hasUnsavedEdits) asking = true else make() }, Modifier.fillMaxWidth()) { Text("Make slideshow") }
    if (asking) Question("Discard your last edit?", "It was not saved. The slideshow takes its place.", "Discard and make", { asking = false; make() }, { asking = false })
}

private const val TRANSITION_US = 500_000L
