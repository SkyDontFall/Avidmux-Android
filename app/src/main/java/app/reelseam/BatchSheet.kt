// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.reelseam.engine.Draft
import app.reelseam.engine.Template

/** Templates made of the edit, and the export of many videos with a template and a preset. */
@Composable
fun BatchSheet(model: EditorViewModel, draft: Draft?, onDismiss: () -> Unit) {
    val batch by model.batch.state.collectAsStateWithLifecycle()
    val templates by model.templates.collectAsStateWithLifecycle()
    val presets by model.presets.collectAsStateWithLifecycle()
    val preset = presets.find { it.name == batch.preset }
    val template = templates.find { it.name == batch.template }
    val videos = rememberLauncherForActivityResult(OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) model.batch.change { it.copy(videos = uris) }
    }
    Sheet("Batch export", onDismiss) {
        Text("Template: where each video is cut")
        Chips(listOf<Template?>(null) + templates, template, { it?.name ?: "None" }) { chosen -> model.batch.change { it.copy(template = chosen?.name) } }
        if (template != null) TextButton({ model.removeTemplate(template) }) { Text("Remove “${template.name}”") }
        if (draft != null) SaveTemplate(draft, model)
        HorizontalDivider()
        Text("Preset: how each video is exported")
        Chips(listOf(null) + presets, preset, { it?.name ?: "None" }) { chosen ->
            model.batch.change { it.copy(preset = chosen?.name, pattern = chosen?.pattern ?: it.pattern) }
        }
        if (presets.isEmpty()) Text("Presets are saved on the export sheet.", style = MaterialTheme.typography.bodySmall)
        if (preset == null) Chips(listOf(false, true), batch.reencodes, { if (it) "Re-encodes" else "Without re-encoding" }) { chosen ->
            model.batch.change { it.copy(reencodes = chosen) }
        }
        val branded by model.brand.files.collectAsStateWithLifecycle()
        if (branded.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (kind in Branding.entries) if (kind in branded) FilterChip(
                kind in batch.added, { model.batch.change { it.copy(added = if (kind in it.added) it.added - kind else it.added + kind) } },
                { Text("With ${kind.label.lowercase()}") },
            )
        }
        // Looking at the videos again waits until the name is done.
        var pattern by remember(batch.pattern) { mutableStateOf(batch.pattern) }
        OutlinedTextField(
            pattern, { pattern = it }, Modifier.fillMaxWidth(), label = { Text("Names of the results") }, singleLine = true,
            supportingText = { Text("{name} is the video's name, {date} today, {index} its number.") },
        )
        if (pattern != batch.pattern) TextButton({ model.batch.change { it.copy(pattern = pattern.trim().ifEmpty { "{name}" }) } }) { Text("Use these names") }
        HorizontalDivider()
        TextButton({ videos.launch(arrayOf("video/*", "application/octet-stream")) }) { Text("Choose videos") }
        val items = batch.items
        if (items == null) Text("Looking at the videos…")
        for (item in items.orEmpty()) {
            Text(item.name, style = MaterialTheme.typography.titleSmall)
            if (item.detail.isNotEmpty()) Text(item.detail, style = MaterialTheme.typography.bodyMedium)
            item.problem?.let { Warning(if (item.job == null) "Left out. $it" else it) }
        }
        val count = items.orEmpty().count { it.job != null }
        val chosen = template != null || preset != null || batch.added.isNotEmpty()
        if (!chosen && !items.isNullOrEmpty()) Warning("Choose what to do: a template, a preset, or something to add.")
        Button({ model.addBatch(); onDismiss() }, Modifier.fillMaxWidth(), enabled = chosen && count > 0 && pattern == batch.pattern) {
            Text(if (count == 1) "Add 1 export to the queue" else "Add $count exports to the queue")
        }
    }
}

/** Saves where the edit is cut. Each cut is counted from the start or the end of a video, as the user chooses. */
@Composable
private fun SaveTemplate(draft: Draft, model: EditorViewModel) {
    var saving by rememberSaveable { mutableStateOf(false) }
    if (!saving) return TextButton({ saving = true }) { Text("Save the cuts of this edit as a template") }
    val refusal = remember(draft) { Template.refusal(draft) }
    if (refusal != null) return Warning(refusal)
    val times = remember(draft) { Template.times(draft) }
    val length = draft.timeline.segments[0].source.index.durationUs
    var fromEnd by remember(draft) { mutableStateOf(Template.usualFromEnd(draft)) }
    var name by rememberSaveable { mutableStateOf("") }
    Text("A template keeps only where the video is cut, not speeds, effects or transitions.", style = MaterialTheme.typography.bodySmall)
    times.forEachIndexed { i, time ->
        Text("Part ${i / 2 + 1} " + if (i % 2 == 0) "starts" else "ends")
        Chips(listOf(false, true), fromEnd[i], { if (it) "${formatTime(length - time)} before the end" else "${formatTime(time)} after the start" }) { end ->
            fromEnd = fromEnd.mapIndexed { at, old -> if (at == i) end else old }
        }
    }
    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name of the template") }, singleLine = true)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton({ model.saveTemplate(name.trim(), fromEnd); saving = false }, enabled = name.isNotBlank()) { Text("Save template") }
        TextButton({ saving = false }) { Text("Cancel") }
    }
}
