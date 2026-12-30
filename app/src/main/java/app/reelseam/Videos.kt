// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import app.reelseam.engine.EngineException
import app.reelseam.engine.FrameRate
import app.reelseam.engine.ImageFiles
import app.reelseam.engine.Progress
import app.reelseam.engine.SoundSource
import app.reelseam.engine.VideoSource
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** [temporary] means Android will forget the permission to read the file, so it cannot be opened again later. */
class Opened<T>(val name: String, val uri: Uri, val size: Long, val temporary: Boolean, val source: T)
typealias OpenVideo = Opened<VideoSource>
typealias OpenSound = Opened<SoundSource>

/** With [claims], what is opened stays readable for good, as far as Android allows, even if the queue chose it first. */
class VideoLoader(private val context: Context, private val claims: Boolean = true) {
    private val library = MediaLibrary(context)
    private val folders = ImageFolders(context)

    /**
     * Opens and indexes a file, or the pictures of an [ImageSeries]. [progress] gets 0..1 on a background thread. [opened] gets the result even if
     * the caller was cancelled at the last moment, so that it can still be closed.
     */
    suspend fun load(uri: Uri, progress: (Float) -> Unit, opened: (OpenVideo) -> Unit): OpenVideo {
        Photo.of(uri)?.let { return loadPhoto(uri, it, opened) }
        val series = ImageSeries.of(uri) ?: return load(uri, progress, opened, VideoSource::open)
        return withContext(Dispatchers.IO) {
            val lasting = keepPermission(series.folder)
            val (name, images) = folders.open(series)
            Opened(name, uri, images.sizes.sum(), !lasting, VideoSource.open(images)).also(opened)
        }
    }

    private suspend fun loadPhoto(address: Uri, photo: Photo, opened: (OpenVideo) -> Unit): OpenVideo = withContext(Dispatchers.IO) {
        val lasting = keepPermission(photo.uri) || library.shows(photo.uri)
        val name = displayName(photo.uri)
        val resolver = context.contentResolver
        val size = resolver.openFileDescriptor(photo.uri, "r")?.use { it.statSize } ?: throw EngineException("The file could not be opened.")
        val images = ImageFiles(List(photo.frames) { name }, List(photo.frames) { size }, FrameRate(Photo.PER_SECOND, 1)) { resolver.openFileDescriptor(photo.uri, "r") }
        Opened(name, address, size, !lasting, VideoSource.open(images)).also(opened)
    }

    /** The same for the sound of an audio file or a video. */
    suspend fun loadSound(uri: Uri, progress: (Float) -> Unit, opened: (OpenSound) -> Unit): OpenSound =
        load(uri, progress, opened, SoundSource::open)

    private suspend fun <T> load(
        uri: Uri, progress: (Float) -> Unit, opened: (Opened<T>) -> Unit, open: (ParcelFileDescriptor, Progress) -> T,
    ): Opened<T> = withContext(Dispatchers.IO) {
        val scope = this
        // Files of the app itself, such as voice recordings, stay.
        val lasting = uri.scheme == "file" || keepPermission(uri) || library.shows(uri)
        val name = displayName(uri)
        context.contentResolver.openFileDescriptor(uri, "r")?.use { file ->
            val source = open(file) { value ->
                progress(value.toFloat())
                scope.isActive
            }
            Opened(name, uri, file.statSize, !lasting, source).also(opened)
        } ?: throw EngineException("The file could not be opened.")
    }

    /** Name and content of a file that is not to be larger than [most] bytes. */
    suspend fun read(uri: Uri, most: Int): Pair<String, ByteArray> = withContext(Dispatchers.IO) {
        val content = ByteArrayOutputStream()
        val part = ByteArray(1 shl 16)
        context.contentResolver.openInputStream(uri)?.use { input ->
            while (true) {
                val count = input.read(part)
                if (count < 0) break
                content.write(part, 0, count)
                if (content.size() > most) throw EngineException("It is too large.")
            }
        } ?: throw EngineException("The file could not be opened.")
        displayName(uri) to content.toByteArray()
    }

    /** Only files the user picked can be opened again after a restart; shared ones usually cannot. */
    fun keepPermission(uri: Uri): Boolean = try {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (claims) (context.applicationContext as App).grants.claim(uri)
        true
    } catch (_: SecurityException) {
        // A file in a folder that was given to the app for good is there for good, too.
        context.contentResolver.persistedUriPermissions.any {
            it.isReadPermission && DocumentsContract.isTreeUri(it.uri) && uri.toString().startsWith("${it.uri}/")
        }
    }

    fun displayName(uri: Uri): String =
        Photo.of(uri)?.let { displayName(it.uri) } ?: ImageSeries.of(uri)?.pattern ?: runCatching {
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
