// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.reelseam.engine.EngineException
import app.reelseam.engine.Project
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** An edit as it was at [time]: a project [file] in the app's own storage. */
data class Version(val file: File, val time: Long, val title: String) {
    val uri: Uri get() = Uri.fromFile(file)
}

/** While an edit changes, at least this long passes between two versions of it. */
const val VERSION_EVERY_MS = 5 * 60_000L
/** The oldest go beyond this many, of all edits together. */
const val MOST_VERSIONS = 30

/** Earlier states of edits. They hold what a project file holds, so no video or sound is copied. */
class Versions(private val folder: File) {
    /** The newest first. One that cannot be read is not shown. */
    @Synchronized
    fun all(): List<Version> = newestFirst().toList()

    /** Each is read only when it is asked for. */
    private fun newestFirst(): Sequence<Version> = files().asSequence().mapNotNull { (time, file) ->
        try {
            Version(file, time, Project.fromJson(file.readText()).sources[0].name)
        } catch (_: IOException) {
            null
        } catch (_: EngineException) {
            null
        }
    }

    fun holds(uri: Uri): Boolean = uri.scheme == "file" && uri.path?.let { File(it).parentFile } == folder

    /**
     * Keeps [project] as it is now, unless the newest version of its video is the same. With [onlyIfDue], only if that one
     * is old enough.
     */
    @Synchronized
    fun add(project: Project, onlyIfDue: Boolean, now: Long = System.currentTimeMillis()) {
        val latest = newestFirst().find { it.title == project.sources[0].name }
        if (latest != null && onlyIfDue && now - latest.time in 0..<VERSION_EVERY_MS) return
        val text = project.toJson()
        if (latest != null && latest.file.readText() == text) return
        folder.mkdirs()
        val next = maxOf(now, (files().firstOrNull()?.first ?: 0) + 1)
        // Written aside first, so that a version is whole or not there.
        val aside = File(folder, "$next.new")
        try {
            aside.writeText(text)
            if (!aside.renameTo(File(folder, "$next.json"))) throw IOException("The version could not be kept.")
        } finally {
            // Also those that stayed when the app was stopped here.
            folder.listFiles { file -> file.name.endsWith(".new") }.orEmpty().forEach { it.delete() }
        }
        files().drop(MOST_VERSIONS).forEach { it.second.delete() }
    }

    private fun files(): List<Pair<Long, File>> = folder.listFiles().orEmpty()
        .mapNotNull { file -> file.name.removeSuffix(".json").toLongOrNull()?.takeIf { file.name.endsWith(".json") }?.let { it to file } }
        .sortedByDescending { it.first }
}

/** Earlier states of edits, to open one of them as a new edit. */
@Composable
fun VersionsSheet(versions: Versions, onOpen: (Version) -> Unit, onDismiss: () -> Unit) {
    val all by produceState<List<Version>?>(null) { value = withContext(Dispatchers.IO) { versions.all() } }
    val format = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
    Sheet("Earlier versions", onDismiss) {
        Text(
            "Kept when you save a project, and now and then while you edit: the newest $MOST_VERSIONS. Opening one makes a new edit that is not saved yet.",
            style = MaterialTheme.typography.bodySmall,
        )
        if (all?.isEmpty() == true) Text("There are none yet.")
        for (version in all.orEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
            val time = format.format(Instant.ofEpochMilli(version.time).atZone(ZoneId.systemDefault()))
            Column(Modifier.weight(1f), Arrangement.Center) {
                Text(version.title)
                Text(time, style = MaterialTheme.typography.bodySmall)
            }
            TextButton({ onOpen(version) }, Modifier.semantics { contentDescription = "Open ${version.title}, $time" }) { Text("Open") }
        }
    }
}
