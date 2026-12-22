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
    external fun joinStarts(source: Long): IntArray

    external fun openDecoder(source: Long): Long
    external fun closeDecoder(decoder: Long)
    external fun renderFrame(decoder: Long, frame: Int, bitmap: Bitmap)

    external fun findBlack(source: Long, first: Int, last: Int, backward: Boolean, progress: Progress?): Int

    external fun grabFrame(decoder: Long, frame: Int, fd: Int)

    external fun joinProblem(first: Long, other: Long): String
    external fun needsSetsInStream(first: Long, other: Long): Boolean
    external fun copyProblem(source: Long, container: Int): String
    external fun exportCopy(sources: LongArray, ranges: IntArray, container: Int, fd: Int, progress: Progress?)
    external fun outputCodec(source: Long): String
    external fun reencodeWarnings(main: Long, sources: LongArray, ranges: IntArray): String
    external fun soundProblem(source: Long, container: Int): String
    external fun exportReencode(
        main: Long, sources: LongArray, ranges: IntArray, keepSound: Boolean, container: Int, fd: Int,
        progress: Progress?,
    )
    external fun readAudio(source: Long, track: Int, rate: Int): FloatArray
    external fun audioPacketHashes(source: Long, track: Int): LongArray
    external fun videoPacketHashes(source: Long, first: Int, last: Int): LongArray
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
