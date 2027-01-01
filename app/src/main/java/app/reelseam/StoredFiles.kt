// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.graphics.BitmapFactory
import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.reelseam.engine.EffectFile
import app.reelseam.engine.EngineException
import app.reelseam.engine.effectFiles
import app.reelseam.engine.effectFilesIn
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

/** One of the app's copies of files for effects. [labels] are the names that the user knows, [uses] what is known to use it. */
data class StoredFile(val file: File, val size: Long, val time: Long, val labels: List<String>, val uses: List<String>, val isNeeded: Boolean) {
    val kind: String get() = when (file.extension) {
        "stab" -> "Stabilizer data"
        "srt", "vtt", "ass", "ssa" -> "Subtitles"
        "png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif", "avif" -> "Picture"
        "cube", "3dl", "dat", "m3d", "csp" -> "Color look (LUT)"
        else -> "File"
    }
}

/** [unread] counts the recent projects that could not be looked into. */
data class StoredFiles(val files: List<StoredFile>, val unread: Int)

/**
 * The app's copies of files for effects. Nothing deletes them by itself: projects that were saved elsewhere name them too, and
 * the app cannot know all of those.
 */
class EffectStorage(private val app: App, private val versions: Versions) {
    /** What would break at once without its files. */
    private fun needed(state: EditorState): List<Pair<String, Set<EffectFile>>> = buildList {
        val drafts = state.history?.run { past + present + future }.orEmpty() + listOfNotNull(state.origin)
        add("the open edit" to drafts.flatMapTo(mutableSetOf()) { it.effectFiles() } + state.clipboard.effectFiles())
        state.lastSession?.let { add("the last edit" to filesIn(it.project.toJson())) }
        for (job in app.exports.queue.jobs.value) if (job.state != JobState.Done) add("an export that is not finished" to filesIn(job.project))
    }

    private fun filesIn(text: String): Set<EffectFile> = try {
        effectFilesIn(JSONObject(text))
    } catch (_: JSONException) {
        emptySet()
    }

    /** The largest first. Reads the recent projects, so it can take a while. */
    fun all(state: EditorState): StoredFiles {
        val needed = needed(state)
        var unread = 0
        val others = buildList {
            for (v in versions.all()) add("an earlier version of “${v.title}”" to filesIn(v.file.readText()))
            for (p in app.presets.all.value) add("the preset “${p.name}”" to effectFilesIn(p.toJson()))
            for (recent in state.recents) if (recent.isProject) try {
                val bytes = app.contentResolver.openInputStream(recent.uri)?.use { it.readProject() } ?: throw IOException("no stream")
                add("the project “${recent.name}”" to effectFilesIn(JSONObject(bytes.decodeToString())))
            } catch (e: Exception) {
                if (e !is IOException && e !is SecurityException && e !is JSONException && e !is EngineException && e !is IllegalArgumentException) throw e
                unread++
            }
        }
        val files = EffectFile.folder.listFiles { f -> EffectFile.isName(f.name) }.orEmpty().map { file ->
            fun List<Pair<String, Set<EffectFile>>>.using() = filter { (_, used) -> used.any { it.name == file.name } }.map { it.first }.distinct()
            val labels = (needed + others).flatMap { it.second }.filter { it.name == file.name }.map { it.label }.distinct()
            val now = needed.using()
            StoredFile(file, file.length(), file.lastModified(), labels, now + others.using(), now.isNotEmpty())
        }
        return StoredFiles(files.sortedByDescending { it.size }, unread)
    }

    /** Deletes what the user chose, but nothing that is needed by now. */
    fun delete(chosen: Set<File>, state: EditorState) {
        val needed = needed(state).flatMapTo(mutableSetOf()) { (_, files) -> files.map { it.name } }
        for (file in chosen) if (file.parentFile == EffectFile.folder && file.name !in needed) file.delete()
    }
}

/** The list of the app's copies of files for effects, where the user deletes what they do not need any more. */
@Composable
fun StoredFilesPage(model: EditorViewModel) {
    val context = LocalContext.current
    val app = context.applicationContext as App
    val storage = remember(model) { EffectStorage(app, model.versions) }
    val scope = rememberCoroutineScope()
    var deletions by remember { mutableIntStateOf(0) }
    val stored by produceState<StoredFiles?>(null, deletions) {
        val state = model.state.value
        value = withContext(Dispatchers.IO) { storage.all(state) }
    }
    var chosen by remember { mutableStateOf(emptySet<File>()) }
    var asking by remember { mutableStateOf(false) }
    val busy by app.exports.busy.collectAsStateWithLifecycle()
    val found = stored
    val picked = found?.files.orEmpty().filter { it.file in chosen && !it.isNeeded }
    fun sizeOf(files: List<StoredFile>) = Formatter.formatShortFileSize(context, files.sumOf { it.size })
    LazyColumn(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("Stored effect files", style = MaterialTheme.typography.titleLarge)
            Small(
                "The app keeps a copy of each picture, color look and subtitle file that you add to an edit, and the data of the stabilizer. " +
                    "It never deletes them by itself. Your own files are not touched here.",
            )
            if (found == null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            else if (found.files.isEmpty()) Text("There are none.", Modifier.padding(top = 8.dp))
            else {
                Text("${found.files.size} ${if (found.files.size == 1) "file" else "files"}, ${sizeOf(found.files)}", Modifier.padding(top = 8.dp))
                if (found.unread > 0) Warning("${found.unread} of your recent projects could not be read, so what they use is not shown.")
                val unused = found.files.filter { it.uses.isEmpty() }
                if (unused.isNotEmpty()) TextButton({ chosen = unused.map { it.file }.toSet() }) { Text("Select all without a known use") }
                TextButton({ asking = true }, enabled = picked.isNotEmpty() && busy == null) {
                    Text(if (picked.isEmpty()) "Delete selected" else "Delete selected (${picked.size}, ${sizeOf(picked)})")
                }
                if (busy != null) Small("Files can be deleted when the export is finished.")
            }
        }
        items(found?.files.orEmpty(), { it.file.name }) { file ->
            StoredFileRow(file, file.file in chosen) { chosen = if (it) chosen + file.file else chosen - file.file }
        }
    }
    if (asking) Question(
        if (picked.size == 1) "Delete 1 file?" else "Delete ${picked.size} files?",
        listOfNotNull(
            picked.flatMap { it.uses }.distinct().takeIf { it.isNotEmpty() }?.let { "Still used by: ${it.joinToString()}." },
            "Projects that you saved and that use these files will lose those effects. The app cannot know all of them. This cannot be undone, but you can add the same file again.",
        ).joinToString("\n\n"),
        "Delete",
        {
            asking = false
            val state = model.state.value
            val files = picked.map { it.file }.toSet()
            scope.launch {
                withContext(Dispatchers.IO) { storage.delete(files, state) }
                chosen = emptySet()
                deletions++
            }
        },
        { asking = false },
    )
}

@Composable
private fun StoredFileRow(stored: StoredFile, on: Boolean, onChoose: (Boolean) -> Unit) {
    val context = LocalContext.current
    val preview by produceState<ImageBitmap?>(null, stored.file) {
        if (stored.kind == "Picture") value = withContext(Dispatchers.IO) { previewOf(stored.file) }
    }
    val format = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
    Row(
        Modifier.fillMaxWidth().toggleable(on && !stored.isNeeded, !stored.isNeeded, Role.Checkbox, onValueChange = onChoose).padding(vertical = 6.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Checkbox(on && !stored.isNeeded, null, enabled = !stored.isNeeded)
        if (stored.kind == "Picture") Box(Modifier.size(48.dp), Alignment.Center) { preview?.let { Image(it, null) } }
        Column(Modifier.weight(1f)) {
            Text(stored.labels.joinToString().ifEmpty { "Name not known" })
            val time = format.format(Instant.ofEpochMilli(stored.time).atZone(ZoneId.systemDefault()))
            Small("${stored.kind}, ${Formatter.formatShortFileSize(context, stored.size)}, added $time")
            Small(if (stored.uses.isEmpty()) "No known use" else "Used by ${stored.uses.joinToString()}")
            if (stored.isNeeded) Small("Cannot be deleted now")
        }
    }
}

/** Small, as there can be many of them. Null if it cannot be shown. */
private fun previewOf(file: File): ImageBitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, options)
    options.inJustDecodeBounds = false
    options.inSampleSize = maxOf(1, maxOf(options.outWidth, options.outHeight) / 160)
    return BitmapFactory.decodeFile(file.path, options)?.asImageBitmap()
}
