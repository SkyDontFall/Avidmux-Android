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
import java.io.File
import java.io.FileDescriptor
import java.io.FileNotFoundException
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

/** The test clips, as another app would offer them: content://clips/name. */
class ClipProvider : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri) = "video/*"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
    override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0

    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, order: String?): Cursor =
        MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf(uri.lastPathSegment)) }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = File(clips, uri.lastPathSegment!!)
        if (!file.exists()) throw FileNotFoundException("missing")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }
}

/** The part of Android's shared storage that exports use. */
class MediaProvider : ContentProvider() {
    class Entry(val file: File, val values: ContentValues)

    val entries = sortedMapOf<Long, Entry>()

    override fun onCreate() = true
    override fun getType(uri: Uri) = entries[ContentUris.parseId(uri)]?.values?.getAsString(MediaStore.MediaColumns.MIME_TYPE)

    override fun insert(uri: Uri, values: ContentValues?): Uri = synchronized(entries) {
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

/** Skips the test unless the desktop engine and the clips were built. Offers both content providers. */
class HostEngine : ExternalResource() {
    val media = MediaProvider()

    override fun before() {
        val library = File(System.getProperty("host")!!).listFiles().orEmpty().any { "avidmux_engine" in it.name }
        assumeTrue("Run engine/src/hostTest/run.sh library first", library)
        assumeTrue("Run testclips/make.py first", File(clips, "h264_bf.mp4").exists())
        HostFiles // fails right away if the library cannot be loaded
        register("clips", ClipProvider())
        register(MediaStore.AUTHORITY, media)
    }

    private fun register(authority: String, provider: ContentProvider) {
        provider.attachInfo(RuntimeEnvironment.getApplication(), ProviderInfo().also { it.authority = authority })
        ShadowContentResolver.registerProviderInternal(authority, provider)
    }

    fun clip(name: String): Uri = Uri.parse("content://clips/$name")
}
