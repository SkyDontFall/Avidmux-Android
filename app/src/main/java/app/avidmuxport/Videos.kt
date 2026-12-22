// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import app.avidmuxport.engine.EngineException
import app.avidmuxport.engine.VideoSource
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** [temporary] means Android will forget the permission to read the file, so it cannot be opened again later. */
class OpenVideo(val name: String, val uri: Uri, val size: Long, val temporary: Boolean, val source: VideoSource)

class VideoLoader(private val context: Context) {
    /**
     * Opens and indexes a file. [progress] gets 0..1 on a background thread. [opened] gets the result even if
     * the caller was cancelled at the last moment, so that it can still be closed.
     */
    suspend fun load(uri: Uri, progress: (Float) -> Unit, opened: (OpenVideo) -> Unit): OpenVideo = withContext(Dispatchers.IO) {
        val scope = this
        val lasting = keepPermission(uri)
        val name = displayName(uri)
        context.contentResolver.openFileDescriptor(uri, "r")?.use { file ->
            val source = VideoSource.open(file) { value ->
                progress(value.toFloat())
                scope.isActive
            }
            OpenVideo(name, uri, file.statSize, !lasting, source).also(opened)
        } ?: throw EngineException("The file could not be opened.")
    }

    /** Only files the user picked can be opened again after a restart; shared ones usually cannot. */
    fun keepPermission(uri: Uri): Boolean = try {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        true
    } catch (_: SecurityException) {
        false
    }

    fun displayName(uri: Uri): String =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() ?: uri.lastPathSegment ?: "video"
}

/** What went wrong, written for the user. Anything unexpected is thrown again. */
fun explain(e: Exception): String = when (e) {
    is EngineException -> e.message!!
    is SecurityException -> "Android did not allow access to this file. Open it again."
    is IOException -> "The file could not be read: ${e.message}"
    else -> throw e
}
