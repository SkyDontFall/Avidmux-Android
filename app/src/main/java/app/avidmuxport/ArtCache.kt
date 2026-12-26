// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Small files that can be made again at any time, at most [limit] bytes together. What was not used for the longest time
 * goes first. Android may delete them too.
 */
class ArtCache(private val folder: File, private val limit: Long = 64L shl 20) {
    /** The size of each file, beginning with the one that was not used for the longest time. */
    private val sizes = LinkedHashMap<String, Long>(64, 0.75f, true)
    var bytes = 0L
        private set

    init {
        folder.mkdirs()
        // One that was being written when the app ended.
        File(folder, NEW).delete()
        for (file in folder.listFiles().orEmpty().sortedBy { it.lastModified() }) note(file.name, file.length())
    }

    @Synchronized
    fun read(name: String): ByteArray? {
        if (sizes[name] == null) return null
        val file = File(folder, name)
        return try {
            file.setLastModified(System.currentTimeMillis())
            file.readBytes()
        } catch (_: IOException) {
            forget(name)
            null
        }
    }

    /** Does nothing if the storage is full: the caller has the content anyway. */
    @Synchronized
    fun write(name: String, content: ByteArray) {
        val new = File(folder, NEW)
        try {
            folder.mkdirs()
            new.writeBytes(content)
            Files.move(new.toPath(), File(folder, name).toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (_: IOException) {
            new.delete()
            return
        }
        forget(name)
        note(name, content.size.toLong())
        while (bytes > limit) sizes.keys.first().let { oldest ->
            File(folder, oldest).delete()
            forget(oldest)
        }
    }

    private fun note(name: String, size: Long) {
        sizes[name] = size
        bytes += size
    }

    private fun forget(name: String) {
        bytes -= sizes.remove(name) ?: 0
    }

    companion object {
        private const val NEW = "new"

        /** A name that says nothing about what it stands for. */
        fun nameFor(what: String): String =
            MessageDigest.getInstance("SHA-256").digest(what.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
    }
}
