// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.core.content.edit
import app.reelseam.engine.Preset
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONException
import org.json.JSONObject

/** Things that the user saved under a name, such as presets, in the order of their names. A new one replaces one of the same name. */
class NamedStore<T : Any>(context: Context, kind: String, private val name: (T) -> String, private val write: (T) -> JSONObject, read: (JSONObject) -> T) {
    private val file = context.getSharedPreferences(kind, Context.MODE_PRIVATE)
    private val _all = MutableStateFlow(
        file.all.values.mapNotNull { text ->
            // One that is damaged, or from a newer version, is not shown. It stays in the file.
            try {
                read(JSONObject(text as String))
            } catch (_: JSONException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }.sortedBy { name(it).lowercase() },
    )
    val all: StateFlow<List<T>> = _all.asStateFlow()

    fun save(item: T) {
        file.edit { putString(name(item), write(item).toString()) }
        _all.value = (_all.value.filter { name(it) != name(item) } + item).sortedBy { name(it).lowercase() }
    }

    fun remove(item: T) {
        file.edit { remove(name(item)) }
        _all.value = _all.value.filter { name(it) != name(item) }
    }
}

private val PLACE = Regex("\\{(name|date|index)\\}")

/**
 * The name of a result after [pattern], for the video called [name] without its ending. [index] counts from 1 to
 * [of], and has as many digits as that needs.
 */
fun nameFrom(pattern: String, name: String, index: Int = 1, of: Int = 1, date: LocalDate = LocalDate.now()): String = fileName(
    PLACE.replace(pattern) {
        when (it.groupValues[1]) {
            "name" -> name
            "date" -> date.toString()
            else -> index.toString().padStart(of.toString().length, '0')
        }
    }.trim(),
).ifEmpty { fileName(name) }

/**
 * The saved presets on the export sheet. [onApply] returns what could not be done. [needsReencode] is whether the edit
 * has settings that a copy of the frames cannot have.
 */
@Composable
fun PresetSettings(
    presets: List<Preset>, needsReencode: Boolean, onApply: (Preset) -> List<String>, onSave: (String, String, Boolean) -> Unit, onRemove: (Preset) -> Unit,
) {
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var notes by remember { mutableStateOf(emptyList<String>()) }
    var saving by rememberSaveable { mutableStateOf(false) }
    val preset = presets.find { it.name == chosen }
    if (presets.isNotEmpty()) {
        Text("Presets")
        Chips(presets, preset, { it?.name.orEmpty() }) {
            if (it == null) return@Chips
            chosen = it.name
            notes = onApply(it)
        }
        notes.forEach { Warning(it) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!saving) TextButton({ saving = true }) { Text("Save settings as preset") }
        if (preset != null) TextButton({ onRemove(preset); chosen = null; notes = emptyList() }) { Text("Remove “${preset.name}”") }
    }
    if (!saving) return
    var name by rememberSaveable { mutableStateOf(chosen.orEmpty()) }
    var pattern by rememberSaveable { mutableStateOf(preset?.pattern ?: "{name}") }
    var reencodes by rememberSaveable { mutableStateOf(preset?.reencodes ?: needsReencode) }
    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name of the preset") }, singleLine = true)
    OutlinedTextField(
        pattern, { pattern = it }, Modifier.fillMaxWidth(), label = { Text("Names of the results") }, singleLine = true,
        supportingText = { Text("{name} is the video's name, {date} today, {index} its number in a batch.") },
    )
    Chips(listOf(false, true), reencodes || needsReencode, { if (it) "Re-encodes" else "Without re-encoding" }, { it || !needsReencode }) { reencodes = it }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton({
            onSave(name.trim(), pattern.trim().ifEmpty { "{name}" }, reencodes || needsReencode)
            chosen = name.trim()
            saving = false
        }, enabled = name.isNotBlank()) { Text("Save preset") }
        TextButton({ saving = false }) { Text("Cancel") }
    }
}
