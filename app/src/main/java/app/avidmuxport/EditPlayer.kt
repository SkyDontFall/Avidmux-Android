// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaItem.ClippingConfiguration
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import app.avidmuxport.engine.Footage
import app.avidmuxport.engine.Segment
import app.avidmuxport.engine.Timeline

/**
 * Plays a timeline with ExoPlayer: one playlist item per segment. Close to the edit, but not exact at the
 * cuts; still frames are the reference.
 */
@OptIn(UnstableApi::class)
class EditPlayer(context: Context, private val listener: Listener) {
    interface Listener {
        fun uriOf(source: Footage): Uri
        fun onEnded()
        fun onUnplayable(source: Footage)
        /** The phone cannot decode the sound of what is playing. */
        fun onSilent(silent: Boolean)
    }

    private var timeline: Timeline? = null

    val player: ExoPlayer = ExoPlayer.Builder(context).build().apply {
        setSeekParameters(SeekParameters.EXACT)
        addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) = reportUnplayable()

            override fun onTracksChanged(tracks: Tracks) {
                // Without a decoder for the picture, ExoPlayer would play the sound alone.
                fun missing(type: Int) = tracks.containsType(type) && !tracks.isTypeSelected(type)
                if (missing(C.TRACK_TYPE_VIDEO)) reportUnplayable()
                listener.onSilent(missing(C.TRACK_TYPE_AUDIO))
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && playWhenReady) listener.onEnded()
            }
        })
    }

    private fun reportUnplayable() {
        val segments = timeline?.segments ?: return
        listener.onUnplayable(segments[player.currentMediaItemIndex.coerceIn(segments.indices)].source)
    }

    /** Gets ready to play this. Finds out early whether the phone can. */
    fun show(timeline: Timeline) {
        if (timeline == this.timeline) return
        this.timeline = timeline
        player.setMediaItems(timeline.segments.map(::item))
        player.prepare()
    }

    private fun Segment.isWhole() = frames.first == 0 && frames.last == source.index.lastFrame

    private fun item(s: Segment): MediaItem {
        val item = MediaItem.Builder().setUri(listener.uriOf(s.source))
        // A whole file needs no clipping, which not every file type supports.
        if (!s.isWhole()) {
            val zero = s.source.info.playerOffsetUs
            val clip = ClippingConfiguration.Builder()
                .setStartPositionUs((zero + s.source.index.startUs(s.frames.first)).coerceAtLeast(0))
            if (s.frames.last < s.source.index.lastFrame) clip.setEndPositionUs(zero + s.source.index.endUs(s.frames.last))
            item.setClippingConfiguration(clip.build())
        }
        return item.build()
    }

    /** What the player calls the start of this segment. */
    private fun startOf(s: Segment): Long = if (s.isWhole()) s.source.info.playerOffsetUs else 0

    fun playFrom(frame: Int) {
        val t = timeline ?: return
        val i = t.segmentAt(frame)
        val at = startOf(t.segments[i]) + t.startUs(frame) - t.startUsOf(i)
        player.seekTo(i, (at + 999) / 1000)
        // Needed again after an error.
        player.prepare()
        player.play()
    }

    fun pause() = player.pause()

    /** The frame on screen. While seeking, the one asked for. */
    fun frame(): Int {
        val t = timeline ?: return 0
        if (player.playbackState == Player.STATE_ENDED) return t.lastFrame
        val i = player.currentMediaItemIndex.coerceIn(t.segments.indices)
        val at = t.startUsOf(i) + player.currentPosition * 1000 - startOf(t.segments[i])
        return t.frameAt(at).coerceIn(t.framesOf(i))
    }

    fun release() = player.release()
}
