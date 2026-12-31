// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.content.ContentResolver
import android.content.Context
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.system.ErrnoException
import android.system.Os
import android.system.StructStatVfs
import app.reelseam.engine.EffectFile
import app.reelseam.engine.EngineException
import app.reelseam.engine.Project
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

const val PROJECT_ENDING = ".reelseam"
private const val ANY_FILE = "application/octet-stream"

/** A file or folder in a folder that the user chose. */
private class Item(val uri: Uri, val name: String, val isFolder: Boolean, val size: Long) {
    val isProject get() = !isFolder && name.endsWith(PROJECT_ENDING)
}

/** A collection: the project, with its files where they are now, and the file of the project. */
class Collected(val project: Project, val file: Uri, val name: String)

/**
 * A project with everything that it needs in one folder: videos, sounds, pictures and the app's own files that the edit
 * uses. Such a folder can be copied to another phone and opened there.
 */
class Collector(private val context: Context) {
    private val resolver: ContentResolver get() = context.contentResolver
    private val folders = ImageFolders(context)

    /**
     * Copies what [project] needs into [tree], with the project as [name]. Nothing stays behind if it does not work.
     * Returns how many files were copied. A folder holds one collection only, as their files could not be told apart.
     */
    suspend fun collect(project: Project, tree: Uri, name: String, progress: (Float) -> Unit): Int {
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        list(root).find { it.isProject }?.let {
            throw EngineException("There is already a project in this folder: ${it.name}. Choose an empty folder, or delete that file first if you do not need it.")
        }
        val made = mutableListOf<Uri>()
        try {
            val needed = (project.sources.map { it.uri to it.size } + project.sounds.map { it.uri to it.size }).distinctBy { it.first }
            val effects = effectFiles(project).map { EffectFile(it, it).file }
            effects.find { !it.exists() }?.let { throw EngineException("A file of an effect is gone, so the project cannot be collected.") }
            val total = needed.sumOf { it.second } + effects.sumOf { it.length() }

            // First, so that the room can be asked for. It is written last, so that a half collection does not open.
            val file = create(root, ANY_FILE, fileName(name) + PROJECT_ENDING).also(made::add)
            val free = freeAt(file)
            if (free != null && free < total + ALWAYS_FREE) throw EngineException("There is not enough room there: about ${megabytes(total + ALWAYS_FREE)} are needed.")

            var done = 0L
            suspend fun copy(input: () -> InputStream?, parent: Uri, called: String): Uri {
                val to = create(parent, ANY_FILE, called)
                made.add(to)
                input().use { from ->
                    if (from == null) throw IOException("no stream")
                    write(to) { out ->
                        val buffer = ByteArray(1 shl 18)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = from.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            done += n
                            progress((done.toDouble() / total.coerceAtLeast(1)).coerceAtMost(1.0).toFloat())
                        }
                    }
                }
                return to
            }

            /** Where each file is now, and what it is called there. */
            val moved = mutableMapOf<String, Pair<String, String?>>()
            var files = 0
            needed.forEachIndexed { i, (address, _) ->
                val uri = Uri.parse(address)
                val series = ImageSeries.of(uri)
                val photo = Photo.of(uri)
                if (series != null) {
                    val folder = create(root, Document.MIME_TYPE_DIR, "pictures${i + 1}").also(made::add)
                    val found = folders.seriesIn(series.folder).find { it.before == series.before && it.after == series.after }
                        ?: throw EngineException("Pictures of a series are gone.")
                    for (image in found.images) {
                        copy({ resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(series.folder, image.id)) }, folder, image.name)
                        files++
                    }
                    moved[address] = series.copy(folder = folder).uri.toString() to null
                } else {
                    val from = photo?.uri ?: uri
                    val to = copy({ resolver.openInputStream(from) }, root, VideoLoader(context).displayName(from))
                    files++
                    moved[address] = (photo?.let { Photo(to, it.frames).address } ?: to).toString() to VideoLoader(context).displayName(to)
                }
            }
            for (effect in effects) {
                copy({ effect.inputStream() }, root, effect.name)
                files++
            }
            val collected = project.copy(
                sources = project.sources.map { s -> moved.getValue(s.uri).let { (to, called) -> s.copy(uri = to, name = called ?: s.name) } },
                sounds = project.sounds.map { s -> moved.getValue(s.uri).let { (to, called) -> s.copy(uri = to, name = called ?: s.name) } },
            )
            write(file) { it.write(collected.toJson().toByteArray()) }
            return files
        } catch (e: Exception) {
            // The newest first, so that files go before their folder.
            made.asReversed().forEach { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
            if (e is IOException) throw EngineException("The files could not be copied there. Is there enough room?")
            throw e
        }
    }

    /** The collection in [tree]. Each file is looked for by its name and size; what is not there stays as it was, to be asked for. */
    fun open(tree: Uri): Collected {
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val items = list(root)
        val projects = items.filter { it.isProject }.sortedBy { it.name }
        if (projects.size > 1) throw EngineException(
            "There are ${projects.size} projects in this folder: ${projects.joinToString { it.name }}. Move all but the one that you want to another place, then open the folder again.",
        )
        val file = projects.firstOrNull() ?: throw EngineException("There is no project in this folder.")
        val bytes = resolver.openInputStream(file.uri)?.use { it.readNBytesAtMost(MOST_PROJECT) }
            ?: throw EngineException("The project could not be read.")
        if (bytes.isEmpty()) throw EngineException("This collection is not complete. Collect the project again.")
        val project = Project.fromJson(bytes.decodeToString())

        for (name in effectFiles(project)) {
            val kept = EffectFile(name, name).file
            if (kept.exists()) continue
            val found = items.find { it.name == name } ?: throw EngineException("A file of an effect is missing in this folder.")
            EffectFile.folder.mkdirs()
            val aside = File(EffectFile.folder, "$name.new")
            resolver.openInputStream(found.uri)?.use { input -> aside.outputStream().use(input::copyTo) }
            if (!aside.renameTo(kept)) throw EngineException("A file of an effect could not be kept.")
        }

        fun find(address: String, called: String, size: Long): String {
            val uri = Uri.parse(address)
            val series = ImageSeries.of(uri)
            if (series != null) {
                val folder = items.filter { it.isFolder }.find { folder ->
                    list(folder.uri).filter { it.name.startsWith(series.before) && it.name.endsWith(series.after) }.sumOf { it.size } == size
                } ?: return address
                return series.copy(folder = folder.uri).uri.toString()
            }
            val found = items.find { !it.isFolder && it.name == called && it.size == size } ?: return address
            return (Photo.of(uri)?.let { Photo(found.uri, it.frames).address } ?: found.uri).toString()
        }
        return Collected(
            project.copy(
                sources = project.sources.map { it.copy(uri = find(it.uri, it.name, it.size)) },
                sounds = project.sounds.map { it.copy(uri = find(it.uri, it.name, it.size)) },
            ),
            file.uri, file.name,
        )
    }

    private fun create(parent: Uri, type: String, name: String): Uri =
        DocumentsContract.createDocument(resolver, parent, type, name) ?: throw IOException("could not create $name")

    private inline fun write(uri: Uri, content: (OutputStream) -> Unit) =
        (resolver.openOutputStream(uri, "wt") ?: throw IOException("no stream")).use(content)

    private fun list(folder: Uri): List<Item> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, DocumentsContract.getDocumentId(folder))
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE)
        return resolver.query(children, columns, null, null, null)?.use { rows ->
            buildList {
                while (rows.moveToNext()) add(
                    Item(
                        DocumentsContract.buildDocumentUriUsingTree(folder, rows.getString(0)), rows.getString(1).orEmpty(),
                        rows.getString(2) == Document.MIME_TYPE_DIR, rows.getLong(3),
                    ),
                )
            }
        } ?: throw EngineException("The folder could not be read.")
    }

    /** Null if that cannot be found out. */
    private fun freeAt(file: Uri): Long? {
        val told = File(context.filesDir, "free_bytes")
        if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 && told.exists()) return told.readText().trim().toLongOrNull()
        return try {
            resolver.openFileDescriptor(file, "rw")?.use {
                // Desktop tests have no such thing.
                val there: StructStatVfs? = Os.fstatvfs(it.fileDescriptor)
                there?.run { f_bavail * f_frsize }
            }
        } catch (_: ErrnoException) {
            null
        } catch (_: IOException) {
            null
        }?.takeIf { it > 0 }
    }

    private fun InputStream.readNBytesAtMost(most: Int): ByteArray {
        val bytes = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = read(buffer)
            if (n < 0) return bytes.toByteArray()
            bytes.write(buffer, 0, n)
            if (bytes.size() > most) throw EngineException("This file is too large to be opened as a project.")
        }
    }

    private companion object {
        const val ALWAYS_FREE = 50_000_000L
        const val MOST_PROJECT = 10_000_000

        /** The names of the app's own files that the project uses, wherever in it they are. */
        fun effectFiles(project: Project): Set<String> {
            val names = mutableSetOf<String>()
            val pattern = Regex("[0-9a-f]{16,64}\\.[a-z0-9]{1,5}")
            fun look(value: Any?) {
                when (value) {
                    is JSONObject -> {
                        if (value.has("label") && value.optString("name").matches(pattern)) names += value.getString("name")
                        value.keys().forEach { look(value.opt(it)) }
                    }
                    is JSONArray -> for (i in 0..<value.length()) look(value.opt(i))
                }
            }
            look(JSONObject(project.toJson()))
            return names
        }
    }
}
