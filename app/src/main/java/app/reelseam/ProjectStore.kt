// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.AtomicFile
import androidx.core.content.edit
import app.reelseam.engine.EngineException
import app.reelseam.engine.Project
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Where a project is saved. */
data class ProjectFile(val uri: Uri, val name: String)

/** The edit that was open when the app last stopped. [file] is the project it began as, if any. */
data class Session(val project: Project, val file: ProjectFile?, val unsaved: Boolean)

/** A video or project that was opened before. */
data class Recent(val uri: Uri, val name: String, val isProject: Boolean)

private const val MAX_PROJECT = 10_000_000

/** All of it, unless that is more than a project can be. [onStart] is given the first bytes as text. */
internal inline fun InputStream.readProject(onStart: (String) -> Unit = {}): ByteArray {
    val bytes = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    var started = false
    while (true) {
        val n = read(buffer)
        if (n > 0) bytes.write(buffer, 0, n)
        // A first read can be too short to say anything.
        if (!started && (n < 0 || bytes.size() >= 16)) {
            started = true
            onStart(bytes.toString())
        }
        if (n < 0) return bytes.toByteArray()
        if (bytes.size() > MAX_PROJECT) throw EngineException("This file is too large to be opened as a project.")
    }
}

/** Reads and writes project files, the current session and the list of recent files. */
class ProjectStore(private val context: Context) {
    private val sessionFile = AtomicFile(File(context.filesDir, "session.json"))
    private val settings = context.getSharedPreferences("recent", Context.MODE_PRIVATE)

    /** Null if the file is not a project. */
    fun read(uri: Uri): Project? {
        context.contentResolver.openInputStream(uri)?.use { input ->
            // Videos are recognized by their first bytes and not read any further.
            val bytes = input.readProject { if (!Project.startsLikeOne(it)) return null }
            return Project.fromJson(bytes.decodeToString()).also { keepAccess(uri) }
        }
        throw EngineException("The file could not be opened.")
    }

    /** Throws [EngineException] and leaves the file as it is if [read] would not take the project. */
    fun write(project: Project, uri: Uri) {
        val bytes = project.toJson().toByteArray()
        if (bytes.size > MAX_PROJECT) throw EngineException(
            "The project was not saved, as it would be too large to open again. It holds the text of the subtitle files that you added. Remove one of them.",
        )
        val before = contentOf(uri)
        try {
            replace(uri, bytes)
        } catch (e: Exception) {
            // Opening the file has emptied it. This helps if the storage is full, not if the app is stopped.
            if (before != null && before.isNotEmpty()) try {
                replace(uri, before)
            } catch (e2: Exception) {
                e.addSuppressed(e2)
                // If it could not even be opened, it is as it was.
                if (!contentOf(uri).contentEquals(before)) throw EngineException(
                    "The project was not saved, and the file now is damaged: what was in it before could not be put back. The edit is still open here. Save it in another place.",
                ).apply { initCause(e) }
            }
            throw e
        }
        keepAccess(uri)
    }

    private fun replace(uri: Uri, bytes: ByteArray) {
        val stream = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("no stream")
        stream.use { it.write(bytes) }
    }

    /** Null if there is nothing to read, or more than a project can be. */
    private fun contentOf(uri: Uri): ByteArray? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { it.readProject() }
    }.getOrNull()

    /** Without this a project could be opened and saved again only until the phone restarts. */
    private fun keepAccess(uri: Uri) {
        for (access in listOf(Intent.FLAG_GRANT_READ_URI_PERMISSION, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)) try {
            context.contentResolver.takePersistableUriPermission(uri, access)
            (context.applicationContext as App).grants.claim(uri)
        } catch (_: SecurityException) {
            // Not every app that offers files allows this.
        }
    }

    /** Null if there is none, or if it cannot be read, which [onDamaged] is told. */
    fun loadSession(onDamaged: (Exception) -> Unit): Session? = try {
        val json = JSONObject(sessionFile.readFully().decodeToString())
        val file = json.optJSONObject("file")?.let { ProjectFile(Uri.parse(it.getString("uri")), it.getString("name")) }
        Session(Project.fromJson(json.getString("project")), file, json.getBoolean("unsaved"))
    } catch (_: FileNotFoundException) {
        null // there is none
    } catch (e: Exception) {
        if (e !is IOException && e !is JSONException && e !is EngineException) throw e
        // Kept for a look at it, as the next edit writes over the file.
        try {
            sessionFile.baseFile.copyTo(File(sessionFile.baseFile.path + ".damaged"), overwrite = true)
        } catch (_: IOException) {
            // A full phone must not stop the app here.
        }
        onDamaged(e)
        null
    }

    fun saveSession(session: Session) {
        val json = JSONObject().put("project", session.project.toJson()).put("unsaved", session.unsaved)
        session.file?.let { json.put("file", JSONObject().put("uri", it.uri.toString()).put("name", it.name)) }
        val stream = sessionFile.startWrite()
        try {
            stream.write(json.toString().toByteArray())
            sessionFile.finishWrite(stream)
        } catch (e: IOException) {
            sessionFile.failWrite(stream)
            throw e
        }
    }

    fun deleteSession() = sessionFile.delete()

    fun recents(): List<Recent> = try {
        val array = JSONArray(settings.getString(RECENTS, "[]"))
        List(array.length()) { i -> array.getJSONObject(i).run { Recent(Uri.parse(getString("uri")), getString("name"), getBoolean("project")) } }
    } catch (_: JSONException) {
        emptyList()
    }

    fun addRecent(recent: Recent): List<Recent> {
        val all = (listOf(recent) + recents().filter { it.uri != recent.uri }).take(MAX_RECENTS)
        val array = JSONArray()
        for (r in all) array.put(JSONObject().put("uri", r.uri.toString()).put("name", r.name).put("project", r.isProject))
        settings.edit { putString(RECENTS, array.toString()) }
        return all
    }

    fun clearRecents() = settings.edit { remove(RECENTS) }

    private companion object {
        const val MAX_RECENTS = 10
        const val RECENTS = "files"
    }
}
