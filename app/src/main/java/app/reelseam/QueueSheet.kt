// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** What a job's line says about it. [running] is the progress of what runs now. */
private fun QueuedJob.status(running: ExportState.Running?): String = when (state) {
    JobState.Waiting -> when {
        running?.paused != null -> "Waits, as ${running.paused}."
        needsForeground -> "Waits until the app is open, as it takes too long for the background."
        else -> "Waits for its turn."
    }
    JobState.Running -> "Exporting, ${((running?.progress ?: 0f) * 100).toInt()}%"
    JobState.Complete, JobState.Published -> "Written. It is shown when the app is started again."
    JobState.Done -> "Saved to $folder/$saved" + note?.let { "\n$it" }.orEmpty()
    JobState.Failed -> "Failed. $note"
    JobState.NeedsSpace -> "Waits for room. $note"
    JobState.NeedsFile -> "Waits for a file. $note"
    JobState.ResultMissing -> "The result is missing. $note"
}

/** All exports that wait, run or ran, and what can be done with each. */
@Composable
fun QueueSheet(model: EditorViewModel, onDismiss: () -> Unit) {
    val jobs by model.jobs.collectAsStateWithLifecycle()
    val running by model.busy.collectAsStateWithLifecycle()
    val settings by model.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // The job for which a file or folder is being chosen.
    var choosing by rememberSaveable { mutableLongStateOf(0) }
    val files = rememberLauncherForActivityResult(OpenDocument()) { uri: Uri? -> if (uri != null) model.relink(choosing, uri) }
    val folders = rememberLauncherForActivityResult(OpenDocumentTree()) { uri: Uri? -> if (uri != null) model.relink(choosing, uri) }
    Sheet("Exports", onDismiss) {
        if (jobs.isEmpty()) Text("Nothing waits to be exported.")
        SwitchRow(
            "Wait when hot or low on battery", null, "The queue waits while the phone is very hot, or has little battery left and no charger.",
            settings.pauseWhenHot,
        ) { model.pauseWhenHot(it) }
        if (running?.paused != null) TextButton(model::goOnAnyway) { Text("Go on now") }
        for (job in jobs) Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
            Column(Modifier.fillMaxWidth().padding(12.dp), Arrangement.spacedBy(4.dp)) {
                Text(job.title, style = MaterialTheme.typography.titleSmall)
                Text(job.status(running), style = MaterialTheme.typography.bodyMedium)
                if (job.state == JobState.Running) LinearProgressIndicator({ running?.progress ?: 0f }, Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    /** Says which job it is for, as every job has its own buttons. */
                    @Composable
                    fun button(text: String, onClick: () -> Unit) =
                        TextButton(onClick, Modifier.semantics { contentDescription = "$text: ${job.title}" }) { Text(text) }
                    if (job.state == JobState.NeedsFile) {
                        val series = job.missing?.let { ImageSeries.of(Uri.parse(it)) }
                        button(if (series == null) "Choose file" else "Choose folder") {
                            choosing = job.id
                            if (series == null) files.launch(arrayOf("*/*")) else folders.launch(null)
                        }
                    }
                    if (job.state.canTryAgain) button("Try again") { model.tryAgain(job.id) }
                    if (job.state == JobState.Done) {
                        button("View") { model.view(context, job) }
                    }
                    button(if (job.state == JobState.Running) "Cancel" else "Remove") { model.removeJob(job.id) }
                }
            }
        }
        if (jobs.any { it.state == JobState.Done }) TextButton(model::clearFinished) { Text("Remove all finished") }
    }
}
