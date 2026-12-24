// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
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
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowParcelFileDescriptor
import org.robolectric.util.ReflectionHelpers

private val onWindows = System.getProperty("os.name")!!.startsWith("Windows")
val clips = File(System.getProperty("clips")!!)

/** Native helpers in the desktop build of the engine. */
object HostFiles {
    init {
        System.loadLibrary("avidmux_engine")
    }

    external fun descriptor(handle: Long): Int
    external fun close(fd: Int)
}

/** On Windows, Java's files have no descriptor that the engine could use. */
@Implements(ParcelFileDescriptor::class)
class HostParcelFileDescriptor : ShadowParcelFileDescriptor() {
    private var fd = -1

    @Implementation
    public override fun getFd(): Int {
        if (!onWindows) return super.getFd()
        if (fd < 0) fd = HostFiles.descriptor(ReflectionHelpers.getField(getFileDescriptor() as FileDescriptor, "handle"))
        return fd
    }

    @Implementation
    public override fun close() {
        if (fd >= 0) HostFiles.close(fd)
        fd = -1
        super.close()
    }
}

/** The files of a folder, as another app would offer them: content://authority/name. */
class FolderProvider(private val folder: File) : ContentProvider() {
    /** Files are not given out until this is open: a slow storage. */
    @Volatile var gate = CountDownLatch(0)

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
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
    }
}

/** The part of Android's shared storage that exports use. */
class MediaProvider : ContentProvider() {
    class Entry(val file: File, val values: ContentValues)

    val entries = sortedMapOf<Long, Entry>()
    /** New files are not made until this is open: an export that takes long. */
    @Volatile var gate = CountDownLatch(0)

    override fun onCreate() = true
    override fun getType(uri: Uri) = entries[ContentUris.parseId(uri)]?.values?.getAsString(MediaStore.MediaColumns.MIME_TYPE)

    override fun insert(uri: Uri, values: ContentValues?): Uri = gate.await().run { create(uri, values) }

    private fun create(uri: Uri, values: ContentValues?): Uri = synchronized(entries) {
        val id = (entries.keys.lastOrNull() ?: 0) + 1
        entries[id] = Entry(File.createTempFile("media", null).apply { deleteOnExit() }, ContentValues(values))
        ContentUris.withAppendedId(uri, id)
    }

    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?): Int = synchronized(entries) {
        entries.getValue(ContentUris.parseId(uri)).values.putAll(values)
        1
    }

    override fun delete(uri: Uri, where: String?, args: Array<String>?): Int = synchronized(entries) {
        entries.remove(ContentUris.parseId(uri))?.file?.delete()
        1
    }

    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, order: String?): Cursor {
        val id = uri.lastPathSegment?.toLongOrNull()
        return MatrixCursor(columns!!).apply {
            if (id != null) entries[id]?.let { e -> addRow(columns.map { e.values.get(it) }) }
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(entries.getValue(ContentUris.parseId(uri)).file, ParcelFileDescriptor.MODE_READ_WRITE)
}

/** With -PrequireHostTests, tests fail instead of being skipped if the desktop engine or the clips are missing or old. */
private val required = System.getProperty("requireHostTests").toBoolean()
private val library = File(System.getProperty("host")!!).listFiles().orEmpty().firstOrNull { "avidmux_engine" in it.name }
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

/** Skips or fails the test unless the desktop engine and the clips were built. Offers both content providers. */
class HostEngine : ExternalResource() {
    val media = MediaProvider()
    /** Files that tests may change. */
    val documents: File = Files.createTempDirectory("documents").toFile()
    private val slow = FolderProvider(documents)

    override fun before() {
        val missing = if (library == null) BUILD_LIBRARY else MAKE_CLIPS.takeIf { !File(clips, "h264_bf.mp4").exists() }
        if (required) (missing ?: outdated)?.let { throw AssertionError(it) }
        assumeTrue(missing, missing == null)
        // AndroidX keeps the first application it sees, but every test has an application and storage of its own.
        ReflectionHelpers.setStaticField(ViewModelProvider.AndroidViewModelFactory::class.java, "_instance", null)
        HostFiles // fails right away if the library cannot be loaded
        register("clips", FolderProvider(clips))
        register("documents", slow)
        register(MediaStore.AUTHORITY, media)
    }

    override fun after() {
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
