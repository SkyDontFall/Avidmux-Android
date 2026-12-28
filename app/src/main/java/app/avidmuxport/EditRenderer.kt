// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.BaseRenderer
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.PlayerMessage
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.source.ExternallyLoadedMediaSource
import androidx.media3.exoplayer.source.MediaSource
import com.google.common.util.concurrent.Futures

/** The place of ExoPlayer's usual video renderer for a whole edit: the player gives the time and the surface, [pictures] draws. */
@OptIn(UnstableApi::class)
class EditRenderer(private val pictures: EditPictures) : BaseRenderer(C.TRACK_TYPE_VIDEO) {
    override fun getName() = "EditRenderer"
    override fun supportsFormat(format: Format) =
        RendererCapabilities.create(if (format.sampleMimeType == TYPE) C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_TYPE)

    override fun onPositionReset(positionUs: Long, joining: Boolean, sampleStreamIsResetToKeyFrame: Boolean) = pictures.seekTo(positionUs - streamOffsetUs)

    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        pictures.setClock(positionUs - streamOffsetUs, elapsedRealtimeUs, state == STATE_STARTED)
    }

    override fun onStopped() = pictures.stopClock()
    override fun isReady() = pictures.isReady
    override fun isEnded() = pictures.hasEnded

    companion object {
        private const val TYPE = "video/x-avidmux-edit"

        /** A picture track of this length, which only an [EditRenderer] can play. */
        fun source(durationUs: Long): MediaSource =
            ExternallyLoadedMediaSource.Factory(durationUs) { Futures.immediateVoidFuture() }
                .createMediaSource(MediaItem.Builder().setUri("edit://pictures").setMimeType(TYPE).build())
    }
}

/** Gives the player's surface only to the one of both renderers that is in use, as only one of them can draw on it. */
@OptIn(UnstableApi::class)
class SurfaceSwitch(private val usual: Renderer, private val pictures: EditPictures) : ForwardingRenderer(usual), PlayerMessage.Target {
    private var surface: Any? = null
    private var isEdit = false

    override fun handleMessage(type: Int, message: Any?) {
        when (type) {
            Renderer.MSG_SET_VIDEO_OUTPUT -> {
                surface = message
                give()
            }
            USE_EDIT -> if (isEdit != message as Boolean) {
                // First one lets go, then the other one takes it.
                if (message) usual.handleMessage(Renderer.MSG_SET_VIDEO_OUTPUT, null) else pictures.drawOn(null)
                isEdit = message
                give()
            }
            else -> super.handleMessage(type, message)
        }
    }

    private fun give() = if (isEdit) pictures.drawOn(surface as Surface?) else usual.handleMessage(Renderer.MSG_SET_VIDEO_OUTPUT, surface)

    companion object {
        const val USE_EDIT = Renderer.MSG_CUSTOM_BASE
    }
}
