// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.captions

import java.io.Closeable
import java.io.File

/** A file with a descriptor that the desktop build of the engine can read. */
class HostFile(file: File) : Closeable {
    val length = file.length()
    val fd: Int

    init {
        System.loadLibrary("reelseam_captions")
        fd = open(file.path)
    }

    private external fun open(path: String): Int
    private external fun close(fd: Int)
    override fun close() = close(fd)
}
