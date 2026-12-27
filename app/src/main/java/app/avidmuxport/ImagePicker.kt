// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.avidmuxport.engine.EngineException
import app.avidmuxport.engine.FrameRate
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Asks for a folder with numbered pictures. */
val LocalImagePicker = staticCompositionLocalOf<(Picking) -> Unit> { {} }

/** Shows [content], and the choice among the series of a folder when something in there asks [LocalImagePicker] for it. A new [edit] closes it. */
@Composable
fun WithImagePicker(edit: Any?, onShow: () -> Unit, onPicked: (Picking, List<Uri>) -> Unit, content: @Composable () -> Unit) {
    var picking by rememberSaveable { mutableStateOf(Picking.Open) }
    var folder by rememberSaveable(edit) { mutableStateOf<Uri?>(null) }
    val folders = rememberLauncherForActivityResult(OpenDocumentTree()) { folder = it }
    CompositionLocalProvider(LocalImagePicker provides { onShow(); picking = it; folders.launch(null) }, content)
    folder?.let { f -> SeriesSheet(f, picking.action, { folder = null; onPicked(picking, listOf(it.uri)) }) { folder = null } }
}

/** The series in the folder, or why there are none. */
private class SeriesList(val series: List<FoundSeries>, val problem: String?)

@Composable
private fun SeriesSheet(folder: Uri, action: String, onChosen: (ImageSeries) -> Unit, onDismiss: () -> Unit) = Sheet("Image sequence", onDismiss) {
    val context = LocalContext.current
    val found by produceState<SeriesList?>(null, folder) {
        value = withContext(Dispatchers.IO) {
            try {
                val all = ImageFolders(context.applicationContext).seriesIn(folder)
                SeriesList(all, "There are no numbered PNG, JPEG, WebP, BMP or TIFF pictures directly in this folder.".takeIf { all.isEmpty() })
            } catch (e: Exception) {
                if (e !is EngineException && e !is SecurityException && e !is IOException) throw e
                SeriesList(emptyList(), explain(e))
            }
        }
    }
    var chosen by rememberSaveable(folder) { mutableIntStateOf(0) }
    var typed by rememberSaveable { mutableStateOf("25") }
    val rate = remember(typed) { FrameRate.parse(typed) }
    val list = found
    val series = list?.series?.getOrNull(chosen)
    if (list == null) LinearProgressIndicator(Modifier.fillMaxWidth())
    else if (list.problem != null) Text(list.problem)
    if (list == null || series == null) return@Sheet
    Column(Modifier.selectableGroup()) {
        for ((i, s) in list.series.take(MAX_SERIES).withIndex()) SeriesRow(s, i == chosen, alone = list.series.size == 1) { chosen = i }
        val more = list.series.size - MAX_SERIES
        if (more > 0) Text("$more more with fewer pictures are not shown.", style = MaterialTheme.typography.bodySmall)
    }
    OutlinedTextField(
        typed, { typed = it }, Modifier.fillMaxWidth(), singleLine = true, isError = rate == null, label = { Text("Pictures per second") },
        supportingText = {
            Text(if (rate == null) "A number from 0.1 to 240, such as 25 or 29.97" else "Length: ${formatTime(rate.durationUs(series.images.size))}")
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
    )
    Text("The first picture sets the size. Others are fitted into it without cropping.", style = MaterialTheme.typography.bodyMedium)
    Button({ onChosen(ImageSeries(folder, series.before, series.after, rate!!)) }, Modifier.fillMaxWidth(), enabled = rate != null) { Text(action) }
}

/** What to say about one series. There is nothing to choose if it is [alone]. */
@Composable
private fun SeriesRow(series: FoundSeries, on: Boolean, alone: Boolean, onChoose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().then(if (alone) Modifier else Modifier.selectable(on, role = Role.RadioButton, onClick = onChoose)).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!alone) RadioButton(on, null, Modifier.padding(end = 12.dp))
        Column(Modifier.weight(1f)) {
            Text(series.name, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
            Text("${series.images.size} pictures", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            series.missingText?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
        }
    }
}

private const val MAX_SERIES = 50
