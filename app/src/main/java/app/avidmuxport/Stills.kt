// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.graphics.Bitmap
import app.avidmuxport.engine.SourceFrame
import app.avidmuxport.engine.StillDecoder
import app.avidmuxport.engine.VideoSource
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/** Exact preview pictures. All decoding happens on one thread. */
class Stills {
    private val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

    /** Each decoder keeps many decoded frames, so only the ones used last stay open. */
    private val decoders = LinkedHashMap<VideoSource, StillDecoder>(4, 0.75f, true)

    /** With [detail], as large as a picture on screen can be, which takes longer for videos larger than 1920 pixels. */
    suspend fun render(frame: SourceFrame, detail: Boolean): Bitmap = withContext(thread) {
        val source = frame.source as VideoSource
        if (source !in decoders && decoders.size >= MAX_DECODERS) decoders.remove(decoders.keys.first())!!.close()
        decoders.getOrPut(source) { StillDecoder(source) }.render(frame.frame, if (detail) DETAIL_SIDE else PREVIEW_SIDE, frame.finish)
    }

    /** Runs [then] once this video is no longer in use here. */
    fun release(source: VideoSource, then: () -> Unit) = thread.executor.execute {
        decoders.remove(source)?.close()
        then()
    }

    /** Lets go of all videos and their pictures after what is still waiting, then runs [then]. */
    fun clear(then: () -> Unit = {}) = thread.executor.execute {
        decoders.values.forEach { it.close() }
        decoders.clear()
        then()
    }

    /** The same, for good. */
    fun close(then: () -> Unit = {}) {
        clear(then)
        thread.close()
    }

    private companion object {
        const val PREVIEW_SIDE = 1920
        const val DETAIL_SIDE = 4096
        const val MAX_DECODERS = 2
    }
}
