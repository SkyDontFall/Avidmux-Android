// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.Manifest.permission.READ_EXTERNAL_STORAGE
import android.Manifest.permission.READ_MEDIA_VIDEO
import android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
import android.content.ContentProvider
import android.content.ContentResolver.QUERY_ARG_SQL_SELECTION
import android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS
import android.content.ContentResolver.QUERY_ARG_SQL_SORT_ORDER
import android.content.ContentUris
import android.content.ContentValues
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModelProvider
import java.io.File
import java.io.FileDescriptor
import java.io.FileNotFoundException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import org.junit.Assume.assumeTrue
import org.junit.rules.ExternalResource
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowParcelFileDescriptor
import org.robolectric.util.ReflectionHelpers

private val onWindows = System.getProperty("os.name")!!.startsWith("Windows")
val clips = File(System.getProperty("clips")!!)

/** Native helpers in the desktop build of the engine. */
object HostFiles {
    init {
        System.loadLibrary("reelseam_engine")
    }

    /** A new descriptor for this file of Java's: a handle on Windows, else a descriptor. */
    external fun descriptor(file: Long): Int
    external fun close(fd: Int)

    /** Both ends of a pipe, as Java's files hold them. */
    external fun pipe(): LongArray
    external fun copyEnd(end: Long): Long
    external fun closeEnd(end: Long)
}

/** On Windows, Java's files have no descriptor that the engine could use. */
@Implements(ParcelFileDescriptor::class)
class HostParcelFileDescriptor : ShadowParcelFileDescriptor() {
    private var fd = -1
    /** One end of a pipe. */
    private var end: FileDescriptor? = null

    companion object {
        private val field = if (onWindows) "handle" else "fd"

        private fun of(end: Long): ParcelFileDescriptor {
            // Robolectric needs a file for each, which nothing reads.
            val made = ParcelFileDescriptor.open(File.createTempFile("pipe", null).also { it.deleteOnExit() }, ParcelFileDescriptor.MODE_READ_WRITE)
            Shadow.extract<HostParcelFileDescriptor>(made).end = FileDescriptor().also {
                if (onWindows) ReflectionHelpers.setField(it, field, end) else ReflectionHelpers.setField(it, field, end.toInt())
            }
            return made
        }

        @JvmStatic @Implementation(methodName = "createPipe")
        fun hostPipe(): Array<ParcelFileDescriptor> = HostFiles.pipe().map(::of).toTypedArray()
    }

    private fun numberOf(end: FileDescriptor): Long = ReflectionHelpers.getField<Number>(end, field).toLong()

    @Implementation
    public override fun getFileDescriptor(): FileDescriptor = end ?: super.getFileDescriptor()

    @Implementation
    public override fun dup(): ParcelFileDescriptor = end?.let { of(HostFiles.copyEnd(numberOf(it))) } ?: super.dup()

    @Implementation
    public override fun getFd(): Int {
        if (!onWindows) return super.getFd()
        if (fd < 0) fd = HostFiles.descriptor(ReflectionHelpers.getField(getFileDescriptor() as FileDescriptor, "handle"))
        return fd
    }

    /** The engine closes this one itself. */
    @Implementation
    fun detachFd(): Int {
        val given = if (onWindows) getFd() else HostFiles.descriptor(super.getFd().toLong())
        fd = -1
        super.close()
        return given
    }

    @Implementation
    public override fun close() {
        end?.let {
            synchronized(it) {
                val number = numberOf(it)
                if (onWindows) ReflectionHelpers.setField(it, field, -1L) else ReflectionHelpers.setField(it, field, -1)
                if (number >= 0) HostFiles.closeEnd(number)
            }
        }
        if (fd >= 0) HostFiles.close(fd)
        fd = -1
        super.close()
    }
}

/** The files of a folder, as another app would offer them: content://authority/name. */
class FolderProvider(private val folder: File) : ContentProvider() {
    /** Files are not given out until this is open: a slow storage. */
    @Volatile var gate = CountDownLatch(0)
    /** So many more times, a file is emptied for writing and then cannot be written: the storage is full. */
    @Volatile var full = 0

    override fun onCreate() = true
    override fun getType(uri: Uri) = "video/*"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
    override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0

    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, order: String?): Cursor =
        MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf(uri.lastPathSegment)) }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        gate.await()
        val file = File(folder, uri.path!!)
        if (!file.exists() && mode == "r") throw FileNotFoundException("missing")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode)).also { if (mode != "r" && full-- > 0) it.close() }
    }
}

/** A folder and what is in it, as Android's file browser gives it to an app: content://authority/tree/folder/document/file. */
class TreeProvider(private val root: File) : ContentProvider() {
    /** Some storages do not say how large files are. */
    var hidesSizes = false
    /** This file can be opened, but not read. */
    var broken: String? = null

    fun tree(folder: String): Uri = DocumentsContract.buildTreeDocumentUri("folders", folder)

    override fun onCreate() = true
    override fun getType(uri: Uri) = "image/*"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
    override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0

    /** What DocumentsContract asks for to make and to delete files. */
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        @Suppress("DEPRECATION") val uri = extras?.getParcelable<Uri>("uri") ?: return null
        val id = DocumentsContract.getDocumentId(uri)
        if (method == "android:deleteDocument") File(root, id).delete()
        if (method != "android:createDocument") return Bundle()
        val wanted = extras.getString(Document.COLUMN_DISPLAY_NAME)!!
        // As Android does, a name that is taken gets a number.
        var name = wanted
        var n = 1
        while (File(root, "$id/$name").exists()) name = "${wanted.substringBeforeLast('.')} (${n++}).${wanted.substringAfterLast('.')}"
        if (extras.getString(Document.COLUMN_MIME_TYPE) == Document.MIME_TYPE_DIR) File(root, "$id/$name").mkdirs() else File(root, "$id/$name").createNewFile()
        return Bundle().apply { putParcelable("uri", DocumentsContract.buildDocumentUriUsingTree(uri, "$id/$name")) }
    }

    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, order: String?): Cursor {
        // One file, to be told its name, or a folder, to be told what is in it.
        val id = DocumentsContract.getDocumentId(uri)
        if (uri.lastPathSegment != "children") return MatrixCursor(columns ?: arrayOf(OpenableColumns.DISPLAY_NAME)).apply {
            addRow(columnNames.map { if (it == OpenableColumns.DISPLAY_NAME) File(root, id).name else if (it == OpenableColumns.SIZE) File(root, id).length() else null })
        }
        val folder = id
        // No order, as Android promises none.
        val files = File(root, folder).listFiles()?.sortedBy { it.name.reversed() } ?: throw IllegalArgumentException("Missing file for $folder")
        return MatrixCursor(columns!!).apply {
            for (file in files) addRow(columns.map {
                when (it) {
                    Document.COLUMN_DOCUMENT_ID -> "$folder/${file.name}"
                    Document.COLUMN_DISPLAY_NAME -> file.name
                    Document.COLUMN_SIZE -> if (hidesSizes) null else file.length()
                    Document.COLUMN_MIME_TYPE -> if (file.isDirectory) Document.MIME_TYPE_DIR else "application/octet-stream"
                    else -> error("no $it")
                }
            })
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val id = DocumentsContract.getDocumentId(uri)
        if (!id.startsWith(DocumentsContract.getTreeDocumentId(uri) + "/")) throw SecurityException("$uri is outside of the folder")
        return ParcelFileDescriptor.open(File(root, id), ParcelFileDescriptor.parseMode(mode)).also { if (File(id).name == broken) it.close() }
    }
}

/** Android's shared storage, as far as the app uses it. Without permission, an app sees only its own files there. */
class MediaProvider : ContentProvider() {
    class Entry(val file: File, val kind: String, val values: ContentValues)

    val entries = sortedMapOf<Long, Entry>()
    /** New files are not made until this is open: an export that takes long. */
    @Volatile var gate = CountDownLatch(0)
    /** What the user has chosen for this app, if they do not let it see everything. */
    val chosen = mutableSetOf<Long>()
    /** What another app lets this one read for now. */
    val shared = mutableSetOf<Long>()

    override fun onCreate() = true
    override fun getType(uri: Uri) = entries[ContentUris.parseId(uri)]?.values?.getAsString(MediaStore.MediaColumns.MIME_TYPE)

    /** A video of another app, or a file that this one is still writing. */
    fun addForeign(name: String, clip: String, added: Long, pending: Boolean = false, kind: String = "video", owner: String = "some.other.app"): Uri {
        val copy = File.createTempFile("media", null).apply { deleteOnExit() }
        File(clips, clip).copyTo(copy, overwrite = true)
        val id = (entries.keys.lastOrNull() ?: 0) + 1
        entries[id] = Entry(copy, kind, ContentValues().apply {
            put("_display_name", name); put("mime_type", "video/mp4"); put("duration", 12_300); put("date_added", added)
            put("is_pending", if (pending) 1 else 0); put("owner_package_name", owner)
        })
        return Uri.parse("content://media/external/$kind/media/$id")
    }

    private fun granted(permission: String) = context!!.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** Whether this file is in the lists that the app gets. */
    private fun lists(id: Long): Boolean {
        if (entries[id]?.values?.getAsString("owner_package_name") == context!!.packageName) return true
        val all = granted(if (Build.VERSION.SDK_INT >= 33) READ_MEDIA_VIDEO else READ_EXTERNAL_STORAGE)
        return all || id in chosen && Build.VERSION.SDK_INT >= 34 && granted(READ_MEDIA_VISUAL_USER_SELECTED)
    }

    private fun readable(uri: Uri): Entry {
        val id = ContentUris.parseId(uri)
        if (!lists(id) && id !in shared) throw SecurityException("$uri is not for this app")
        return entries[id] ?: throw FileNotFoundException("$uri is gone")
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri = gate.await().run { create(uri, values) }

    private fun create(uri: Uri, values: ContentValues?): Uri = synchronized(entries) {
        val id = (entries.keys.lastOrNull() ?: 0) + 1
        val all = ContentValues(values).apply { put("owner_package_name", context!!.packageName) }
        entries[id] = Entry(File.createTempFile("media", null).apply { deleteOnExit() }, uri.pathSegments[1], all)
        ContentUris.withAppendedId(uri, id)
    }

    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?): Int = synchronized(entries) {
        entries.getValue(ContentUris.parseId(uri)).values.putAll(values)
        1
    }

    override fun delete(uri: Uri, where: String?, args: Array<String>?): Int = synchronized(entries) {
        val own = entries[ContentUris.parseId(uri)]?.values?.getAsString("owner_package_name") == context!!.packageName
        if (!own) throw SecurityException("$uri belongs to another app")
        entries.remove(ContentUris.parseId(uri))?.file?.delete()
        1
    }

    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, order: String?): Cursor {
        val id = uri.lastPathSegment?.toLongOrNull() ?: return query(uri, columns, Bundle().apply {
            putString(QUERY_ARG_SQL_SELECTION, where)
            putStringArray(QUERY_ARG_SQL_SELECTION_ARGS, args)
            putString(QUERY_ARG_SQL_SORT_ORDER, order)
        }, null)
        return MatrixCursor(columns!!).apply {
            if (lists(id) || id in shared) entries[id]?.let { e -> addRow(columns.map { e.values.get(it) }) }
        }
    }

    /** Lists come from a real table, so that conditions and order are tested too. */
    override fun query(uri: Uri, columns: Array<String>?, how: Bundle?, signal: CancellationSignal?): Cursor = synchronized(entries) {
        if (uri.lastPathSegment?.toLongOrNull() != null) return query(uri, columns, null, null, null)
        val table = SQLiteDatabase.create(null)
        table.execSQL("CREATE TABLE files (_id INTEGER, _display_name TEXT, duration INTEGER, date_added INTEGER, is_pending INTEGER, owner_package_name TEXT)")
        for ((id, entry) in entries) if (entry.kind == uri.pathSegments[1] && lists(id)) table.insertOrThrow("files", null, ContentValues().apply {
            put("_id", id)
            for (name in listOf("_display_name", "duration", "date_added", "is_pending", "owner_package_name")) put(name, entry.values.getAsString(name))
        })
        val pending = if (how?.getInt(MediaStore.QUERY_ARG_MATCH_PENDING) == MediaStore.MATCH_ONLY) "is_pending = 1" else "ifnull(is_pending, 0) = 0"
        val where = how?.getString(QUERY_ARG_SQL_SELECTION)
        table.query("files", columns, pending + if (where == null) "" else " AND ($where)", how?.getStringArray(QUERY_ARG_SQL_SELECTION_ARGS), null, null, how?.getString(QUERY_ARG_SQL_SORT_ORDER))
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(readable(uri).file, ParcelFileDescriptor.parseMode(mode))
}

/** With -PrequireHostTests, tests fail instead of being skipped if the desktop engine or the clips are missing or old. */
private val required = System.getProperty("requireHostTests").toBoolean()
private val library = File(System.getProperty("host")!!).listFiles().orEmpty().firstOrNull { "reelseam_engine" in it.name }
private const val BUILD_LIBRARY = "Run engine/src/hostTest/run.sh library first"
private const val MAKE_CLIPS = "Run testclips/make.py first"

/**
 * What is older than its source and could hide a new bug, or null. Whether every clip is there is not checked here, but by
 * testclips/make.py --check. A test whose clip is missing fails by itself.
 */
private val outdated: String? by lazy {
    val project = clips.parentFile!!.parentFile!!
    val changed = listOf("main/cpp", "hostTest/jni").flatMap { File(project, "engine/src/$it").walk() }
        .filter { it.extension == "cpp" || it.extension == "h" }.plus(File(project, "engine/src/hostTest/run.sh"))
        .maxOf { it.lastModified() }
    val made = File(project, "testclips/make.py").lastModified()
    val old = clips.walk().filter { it.isFile && it.lastModified() < made }.map { it.name }.toList()
    when {
        library!!.lastModified() < changed -> "$BUILD_LIBRARY: it is older than the C++ code or run.sh"
        old.isNotEmpty() -> "$MAKE_CLIPS: ${old.size} clips are older than it, such as ${old[0]}"
        else -> null
    }
}

/** Skips or fails the test unless the desktop engine and the clips were built. Offers the content providers. */
class HostEngine : ExternalResource() {
    val media = MediaProvider()
    /** Files that tests may change. */
    val documents: File = Files.createTempDirectory("documents").toFile()
    val slow = FolderProvider(documents)
    /** The folders in [documents]. */
    val folders = TreeProvider(documents)

    override fun before() {
        val missing = if (library == null) BUILD_LIBRARY else MAKE_CLIPS.takeIf { !File(clips, "h264_bf.mp4").exists() }
        if (required) (missing ?: outdated)?.let { throw AssertionError(it) }
        assumeTrue(missing, missing == null)
        // AndroidX keeps the first application it sees, but every test has an application and storage of its own.
        ReflectionHelpers.setStaticField(ViewModelProvider.AndroidViewModelFactory::class.java, "_instance", null)
        // Fails right away if the library cannot be loaded. Windows loads it only once, so tests for another version of Android have none.
        if (Build.VERSION.SDK_INT == 36) HostFiles
        register("clips", FolderProvider(clips))
        register("documents", slow)
        register("folders", folders)
        register(MediaStore.AUTHORITY, media)
    }

    override fun after() {
        // The queue looks at the phone once more after its last job. If the phone is gone by then, a later test fails for it.
        val exports = ReflectionHelpers.getField<Lazy<ExportManager>>(RuntimeEnvironment.getApplication(), "exports\$delegate")
        val end = System.currentTimeMillis() + 1000
        while (exports.isInitialized() && exports.value.isRunning && System.currentTimeMillis() < end) Thread.sleep(5)
        documents.deleteRecursively()
    }

    /** Holds back the files of [document] while [block] runs. */
    fun <T> whileReading(block: () -> T): T {
        val gate = CountDownLatch(1)
        slow.gate = gate
        return try { block() } finally { gate.countDown() }
    }

    /** A copy of a clip that a test may move or change. */
    fun document(name: String, clip: String): Uri {
        File(clips, clip).copyTo(File(documents, name), overwrite = true)
        return document(name)
    }

    fun document(name: String): Uri = Uri.parse("content://documents/$name")

    private fun register(authority: String, provider: ContentProvider) {
        provider.attachInfo(RuntimeEnvironment.getApplication(), ProviderInfo().also { it.authority = authority })
        ShadowContentResolver.registerProviderInternal(authority, provider)
    }

    fun clip(name: String): Uri = Uri.parse("content://clips/$name")
}
