// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.graphics.Bitmap

/** Raw JNI entry points. App code uses the typed wrappers in this package instead. */
internal object Native {
    init {
        System.loadLibrary("avidmux_engine")
    }

    external fun version(): String

    external fun openSource(fd: Int, progress: Progress?): Long
    external fun closeSource(source: Long)
    external fun describeSource(source: Long): String
    external fun frameTimes(source: Long): LongArray
    external fun keyframes(source: Long): IntArray
    external fun copyStarts(source: Long): IntArray
    external fun copyEnds(source: Long): IntArray

    external fun openDecoder(source: Long): Long
    external fun closeDecoder(decoder: Long)
    external fun renderFrame(decoder: Long, frame: Int, bitmap: Bitmap)
}

object Engine {
    /** FFmpeg version, license and the encoders this build relies on. */
    fun version(): String = Native.version()
}

/** A problem with a file or an export. The message is written for the user. */
class EngineException(message: String) : Exception(message)

/** Receives 0..1 on the calling thread. Return false to cancel. */
fun interface Progress {
    fun onProgress(value: Double): Boolean
}
