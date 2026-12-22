// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.annotation.OptIn
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import app.avidmuxport.engine.Container
import app.avidmuxport.engine.Edit
import app.avidmuxport.engine.EngineException
import app.avidmuxport.engine.StillDecoder
import app.avidmuxport.engine.VideoSource
import app.avidmuxport.engine.withEnd
import app.avidmuxport.engine.withStart
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class OpenVideo(val name: String, val uri: Uri, val source: VideoSource)

data class EditorState(
    val video: OpenVideo? = null,
    /** 0..1 while a file is being read, else null. */
    val opening: Float? = null,
    val frame: Int = 0,
    val picture: Bitmap? = null,
    /** The frame [picture] shows; it trails [frame] while decoding. */
    val pictureFrame: Int = -1,
    val range: IntRange = 0..0,
    val playing: Boolean = false,
    val playbackProblem: Boolean = false,
    /** The phone cannot decode the sound, so playing is silent. */
    val silentPlayback: Boolean = false,
    val message: String? = null,
    /** A second video waiting to be inserted before [frame]. */
    val clip: OpenVideo? = null,
    /** Videos another app sent, not opened yet because that would replace the current edit. */
    val received: List<Uri> = emptyList(),
)

@OptIn(UnstableApi::class)
class EditorViewModel(app: Application) : AndroidViewModel(app) {
    private val _state = MutableStateFlow(EditorState())
    val state: StateFlow<EditorState> = _state.asStateFlow()

    /** All preview decoding happens on this one thread. */
    private val decodeThread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private var decoder: StillDecoder? = null
    private val wantedFrame = Channel<Int>(Channel.CONFLATED)
    private var openJob: Job? = null

    private val exports = (app as App).exports
    val exportState: StateFlow<ExportState> = exports.state

    val player: ExoPlayer = ExoPlayer.Builder(app).build().apply {
        setSeekParameters(SeekParameters.EXACT)
        addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                _state.update { it.copy(playbackProblem = true, playing = false) }
            }

            override fun onTracksChanged(tracks: Tracks) {
                // Without a decoder for the picture, ExoPlayer would play the sound alone.
                fun missing(type: Int) = tracks.containsType(type) && !tracks.isTypeSelected(type)
                if (missing(C.TRACK_TYPE_VIDEO)) {
                    pause()
                    _state.update { it.copy(playbackProblem = true) }
                }
                _state.update { it.copy(silentPlayback = missing(C.TRACK_TYPE_AUDIO)) }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && state.value.playing) pause()
            }
        })
    }

    init {
        viewModelScope.launch {
            for (frame in wantedFrame) showFrame(frame)
        }
    }

    fun open(uri: Uri) = read(uri) { replaceVideo(it) }

    /** Videos from "Open with" or Share. They wait for the user's word while there is an edit to lose. */
    fun receive(uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (hasEdits) _state.update { it.copy(received = uris) } else open(uris.first())
    }

    fun answerReceived(accept: Boolean) {
        val uris = state.value.received
        _state.update { it.copy(received = emptyList()) }
        if (accept) open(uris.first())
    }

    private val hasEdits: Boolean
        get() = state.value.run { video != null && range != 0..video.source.index.lastFrame }

    fun openClip(uri: Uri) = read(uri) { clip -> _state.update { it.copy(opening = null, clip = clip) } }

    private fun read(uri: Uri, onOpened: suspend (OpenVideo) -> Unit) {
        pause()
        if (exports.isRunning) {
            _state.update { it.copy(message = "Wait for the export to finish, or cancel it, before opening another video.") }
            return
        }
        openJob?.cancel()
        openJob = viewModelScope.launch {
            exports.dismiss()
            _state.update { it.copy(opening = 0f, message = null) }
            try {
                val app = getApplication<Application>()
                val opened = withContext(Dispatchers.IO) {
                    val context = this
                    val source = app.contentResolver.openFileDescriptor(uri, "r")?.use { file ->
                        VideoSource.open(file) { value ->
                            _state.update { it.copy(opening = value.toFloat()) }
                            context.isActive
                        }
                    } ?: throw EngineException("The file could not be opened.")
                    OpenVideo(displayName(uri), uri, source)
                }
                onOpened(opened)
            } catch (e: CancellationException) {
                _state.update { it.copy(opening = null) }
                throw e
            } catch (e: Exception) {
                val text = when (e) {
                    is EngineException -> e.message
                    is SecurityException -> "Android did not allow access to this file. Open it again."
                    is IOException -> "The file could not be read: ${e.message}"
                    else -> throw e
                }
                _state.update { it.copy(opening = null, message = text) }
            }
        }
    }

    fun cancelOpening() {
        openJob?.cancel()
    }

    private suspend fun replaceVideo(opened: OpenVideo) {
        val old = state.value.video
        withContext(decodeThread) {
            decoder?.close()
            decoder = null
            old?.source?.let(exports::closeWhenIdle)
            decoder = StillDecoder(opened.source)
        }
        _state.value = EditorState(video = opened, range = 0..opened.source.index.lastFrame)
        player.setMediaItem(MediaItem.fromUri(opened.uri))
        player.prepare()
        wantedFrame.trySend(0)
    }

    private fun displayName(uri: Uri): String =
        runCatching {
            getApplication<Application>().contentResolver
                .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() ?: uri.lastPathSegment ?: "video"

    fun goTo(frame: Int) {
        val video = state.value.video ?: return
        pause(showFrame = false)
        val target = frame.coerceIn(0, video.source.index.lastFrame)
        _state.update { it.copy(frame = target) }
        wantedFrame.trySend(target)
    }

    fun step(frames: Int) = goTo(state.value.frame + frames)

    fun previousKeyframe() = state.value.run { video?.source?.index?.keyframeBefore(frame) }?.let(::goTo)
    fun nextKeyframe() = state.value.run { video?.source?.index?.keyframeAfter(frame) }?.let(::goTo)

    fun setStart() = _state.update { it.copy(range = it.range.withStart(it.frame)) }
    fun setEnd() = _state.update { it.copy(range = it.range.withEnd(it.frame)) }

    private suspend fun showFrame(frame: Int) {
        try {
            val picture = withContext(decodeThread) { decoder?.render(frame, PREVIEW_SIDE) } ?: return
            _state.update { it.copy(picture = picture, pictureFrame = frame) }
        } catch (e: EngineException) {
            _state.update { it.copy(message = e.message) }
        }
    }

    fun togglePlay() {
        val s = state.value
        val video = s.video ?: return
        if (s.playing) return pause()
        val index = video.source.index
        val from = if (s.frame >= index.lastFrame) 0 else s.frame
        player.seekTo((index.startUs(from) + video.source.info.playerOffsetUs) / 1000)
        player.play()
        _state.update { it.copy(playing = true, frame = from) }
        viewModelScope.launch {
            while (state.value.playing && state.value.video === video) {
                // While seeking, the player reports the position it was asked to go to.
                _state.update { if (it.playing) it.copy(frame = playerFrame(video)) else it }
                delay(33)
            }
        }
    }

    private fun playerFrame(video: OpenVideo): Int =
        video.source.index.frameAt(player.currentPosition * 1000 - video.source.info.playerOffsetUs)

    fun pause(showFrame: Boolean = true) {
        val video = state.value.video
        if (!state.value.playing || video == null) return
        player.pause()
        val frame = if (player.playbackState == Player.STATE_ENDED) video.source.index.lastFrame else playerFrame(video)
        _state.update { it.copy(playing = false, frame = frame) }
        if (showFrame) wantedFrame.trySend(frame)
    }

    fun export(edit: Edit, container: Container) {
        exports.start(ExportJob.Video(edit, container, "${baseName() ?: return}_trim"))
    }

    fun exportInsert(edit: Edit, container: Container) {
        exports.start(ExportJob.Video(edit, container, "${baseName() ?: return}_insert"))
        dismissClip()
    }

    fun dismissClip() {
        state.value.clip?.let { exports.closeWhenIdle(it.source) }
        _state.update { it.copy(clip = null) }
    }

    fun savePictures(frames: IntRange, format: PictureFormat) {
        val video = state.value.video ?: return
        exports.start(ExportJob.Pictures(video.source, frames, baseName() ?: return, format))
    }

    private fun baseName(): String? = state.value.video?.name?.substringBeforeLast('.')

    fun cancelExport() = exports.cancel()
    fun dismissExport() = exports.dismiss()

    fun dismissMessage() = _state.update { it.copy(message = null) }

    override fun onCleared() {
        player.release()
        dismissClip()
        val source = state.value.video?.source
        decodeThread.executor.execute {
            decoder?.close()
            source?.let(exports::closeWhenIdle)
        }
        decodeThread.close()
    }

    private companion object {
        const val PREVIEW_SIDE = 1920
    }
}
