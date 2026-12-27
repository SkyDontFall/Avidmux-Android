// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.graphics.Bitmap
import app.avidmuxport.engine.EditStills
import app.avidmuxport.engine.SourceFrame
import app.avidmuxport.engine.VideoSource
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/** Exact preview pictures. All decoding happens on one thread. */
class Stills {
    private val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

    private val stills = EditStills(MAX_DECODERS)

    /** With [detail], as large as a picture on screen can be, which takes longer for videos larger than 1920 pixels. */
    suspend fun render(frame: SourceFrame, detail: Boolean): Bitmap = withContext(thread) {
        stills.render(frame, if (detail) DETAIL_SIDE else PREVIEW_SIDE)
    }

    /** Runs [then] once this video is no longer in use here. */
    fun release(source: VideoSource, then: () -> Unit) = thread.executor.execute {
        stills.release(source)
        then()
    }

    /** Lets go of all videos and their pictures after what is still waiting, then runs [then]. */
    fun clear(then: () -> Unit = {}) = thread.executor.execute {
        stills.close()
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
