// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaItem.ClippingConfiguration
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioOutput
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.FilteringMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.video.VideoRendererEventListener
import app.reelseam.engine.Effects
import app.reelseam.engine.Edit
import app.reelseam.engine.ExportMode
import app.reelseam.engine.Footage
import app.reelseam.engine.LayerTrack
import app.reelseam.engine.LayersOver
import app.reelseam.engine.OutputPicture
import app.reelseam.engine.Segment
import app.reelseam.engine.SoundTrack
import app.reelseam.engine.Timeline
import app.reelseam.engine.VideoSource
import app.reelseam.engine.seen
import app.reelseam.engine.videos

/**
 * Plays a timeline with ExoPlayer: one playlist item per segment. Its picture comes from the video file, its sound
 * from the engine, as exports have it. Close to the edit, but not exact at the cuts; still frames are the reference.
 * An edit with transitions, photos or layers is one item instead, whose pictures [EditPictures] draws.
 */
@OptIn(UnstableApi::class)
class EditPlayer(context: Context, private val listener: Listener) {
    interface Listener {
        fun uriOf(source: Footage): Uri
        fun onEnded()
        fun onUnplayable(source: Footage)
        /** Why playing has no sound although the edit has, or null. */
        fun onSoundProblem(problem: String?)
        /** Playing leaves this out, as the phone cannot do it. */
        fun onNotShown(what: String)
    }

    private var timeline: Timeline? = null
    private var sound: PlayedSound? = null
    private var effects: PlayingEffects? = null
    /** Whether the player was ever given effects. Until then it plays as it always did. */
    private var hadEffects = false
    private val files = DefaultMediaSourceFactory(context)
    private val main = Handler(Looper.getMainLooper())
    /** What [pictures] draws of this edit, or null if the player shows it itself. */
    private var scene: EditPictures.Scene? = null
    private val isDrawn get() = scene != null
    /** Whether [pictures] gave [scene] up, as it could not be played. */
    private var gaveUp = false
    private val pictures = EditPictures(context, object : EditPictures.Listener {
        override fun onUnplayable(source: Footage) { main.post { gaveUp = true; listener.onUnplayable(source) } }
        override fun onNotShown(what: String) { main.post { listener.onNotShown(what) } }
    })
    private val renderers = OwnRenderers(context, pictures)

    val player: ExoPlayer = ExoPlayer.Builder(context, renderers).build().apply {
        setSeekParameters(SeekParameters.EXACT)
        addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                val problem = generateSequence<Throwable>(error) { it.cause }.firstOrNull { it is SoundException }
                if (problem != null) goOnWithoutSound(problem.message!!) else reportUnplayable()
            }

            override fun onTracksChanged(tracks: Tracks) {
                requirePicture()
                if (tracks.containsType(C.TRACK_TYPE_AUDIO) && !tracks.isTypeSelected(C.TRACK_TYPE_AUDIO))
                    listener.onSoundProblem("This phone cannot play sound with these channels or this sample rate.")
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                requirePicture()
                if (playbackState == Player.STATE_ENDED && playWhenReady) listener.onEnded()
            }
        })
    }

    /** Without a decoder for the picture, ExoPlayer would play the sound alone. It does not even list a picture in a format it does not know. */
    private fun requirePicture() {
        if (player.playbackState == Player.STATE_READY && !player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) reportUnplayable()
    }

    private fun reportUnplayable() {
        val segments = timeline?.segments ?: return
        listener.onUnplayable(segments[player.currentMediaItemIndex.coerceIn(segments.indices)].source)
    }

    /** The picture still helps when the sound cannot be made. */
    private fun goOnWithoutSound(problem: String) {
        val at = frame()
        val playing = player.playWhenReady
        sound = null
        load()
        listener.onSoundProblem(problem)
        if (playing) playFrom(at)
    }

    /**
     * Gets ready to play this with the effects for [output], if any, and these [layers]. Of its sound [tracks], [heard] is played, with all others if it is mixed.
     * Finds out early whether the phone can.
     */
    fun show(timeline: Timeline, main: VideoSource, tracks: List<SoundTrack>, output: OutputPicture? = null, layers: List<LayerTrack> = emptyList(), heard: SoundTrack? = tracks.firstOrNull()) {
        // The player knows only videos, so photos are drawn too.
        val drawn = timeline.segments.any { it.source.info.isImages } || output != null && (timeline.transitionCount > 0 || layers.seen.isNotEmpty())
        val videos = (timeline.segments + layers.filter { !it.hidden }.videos).map { it.source }.filter { !it.info.isImages }
        val wasDrawn = isDrawn
        scene = if (drawn) EditPictures.Scene(timeline, output ?: OutputPicture(main, Effects.NONE.sizeOf(main.info)), videos.associateWith(listener::uriOf), layers.seen) else null
        gaveUp = false
        pictures.show(scene)
        if (drawn != wasDrawn) player.createMessage(renderers.switch).setType(SurfaceSwitch.USE_EDIT).setPayload(drawn).send()
        // The current sound may have failed; then only another edit is worth a try.
        val edit = Edit(main, timeline.segments, ExportMode.Reencode, tracks = tracks, output = output, layers = LayersOver(layers, timeline, timeline.all))
        // Layers can be all that is heard.
        val wanted = (heard ?: edit.soundTracks.firstOrNull())?.let { PlayedSound(edit, it) }
        this.timeline = timeline
        sound = wanted
        effects = output?.takeIf { !drawn }?.let { PlayingEffects(timeline, it) }
        if (!drawn && (effects != null || hadEffects)) player.setVideoEffects(effects?.list.orEmpty())
        hadEffects = hadEffects || effects != null
        listener.onSoundProblem(null)
        load()
    }

    private fun load() {
        val t = timeline ?: return
        player.setMediaSources(if (isDrawn) listOf(drawnSource(t)) else t.segments.indices.map { source(t, it) })
        player.prepare()
    }

    /** What the player shows of the file. It cannot go backwards, so then the first picture stays. */
    private fun Segment.played(): IntRange = if (motion.isForward) frames else shownAt(0).let { it..it }
    private fun Segment.isWhole() = played() == 0..source.index.lastFrame

    /** How the times of the file become those of the edited video, or null if they are the same. */
    private fun Segment.clockChange(): ClockChange? {
        val offset = source.info.playerOffsetUs
        if (!motion.isForward) {
            val (from, until) = played().first.let { source.index.startUs(it) to source.index.endUs(it) }
            val times = durationUs.toDouble() / (until - from)
            return ClockChange({ it * times }, { it / times }, 1 / times)
        }
        if (speed.isNormal) return null
        val zero = speed.timeOf(-offset.toDouble())
        val length = source.index.run { endUs(frames.last) - startUs(frames.first) }
        return ClockChange({ speed.timeOf(it - offset) - zero }, { speed.placeOf(it + zero) + offset }, length.toDouble() / durationUs)
    }

    private fun ClockChange?.toPlayer(us: Long) = this?.toPlayer(us) ?: us

    /** When the first frame of this segment is due by the clock of its file, as the player counts. */
    private fun Segment.firstFrameUs() = source.info.playerOffsetUs + source.index.startUs(played().first)

    /** Where the player's clock for this segment starts by the clock of its file. */
    private fun Segment.clockUs() = if (isWhole()) 0 else firstFrameUs().coerceAtLeast(0)

    private fun drawnSource(t: Timeline): MediaSource {
        val picture = EditRenderer.source(t.durationUs)
        return sound?.let { MergingMediaSource(picture, it.part(0, t.durationUs, delayUs = 0)) } ?: picture
    }

    private fun source(t: Timeline, i: Int): MediaSource {
        val s = t.segments[i]
        val clock = s.clockChange()
        val item = MediaItem.Builder().setUri(listener.uriOf(s.source))
        // A whole file needs no clipping, which not every file type supports.
        if (!s.isWhole()) {
            val clip = ClippingConfiguration.Builder().setStartPositionUs(s.clockUs())
            val last = s.played().last
            if (last < s.source.index.lastFrame) clip.setEndPositionUs(s.source.info.playerOffsetUs + s.source.index.endUs(last))
            item.setClippingConfiguration(clip.build())
        }
        val picture = FilteringMediaSource(files.createMediaSource(item.build()), C.TRACK_TYPE_VIDEO)
            .let { if (clock == null) it else ScaledSource(it, clock) }
        val sound = sound ?: return picture
        return MergingMediaSource(
            /* adjustPeriodTimeOffsets = */ true, /* clipDurations = */ false,
            picture, sound.part(t.startUsOf(i), s.durationUs, delayUs = clock.toPlayer(s.firstFrameUs()) - clock.toPlayer(s.clockUs())),
        )
    }

    fun playFrom(frame: Int) {
        val t = timeline ?: return
        if (isDrawn) {
            if (gaveUp) {
                pictures.show(scene)
                // The player leaves out a seek to the place where it is.
                pictures.seekTo(t.startUs(frame))
                gaveUp = false
            }
            player.seekTo(t.startUs(frame) / 1000)
            player.prepare()
            return player.play()
        }
        val i = t.segmentAt(frame)
        val at = startOf(t.segments[i]) + t.startUs(frame) - t.startUsOf(i)
        // Rounded down, as the player leaves out every frame that is due before this time.
        player.seekTo(i, at / 1000)
        // The effects count from this place, in the time of the edit.
        effects?.startUs = t.startUsOf(i) + at / 1000 * 1000 - startOf(t.segments[i])
        // Needed again after an error.
        player.prepare()
        player.play()
    }

    /** What the player calls the start of this segment. */
    private fun startOf(s: Segment): Long = if (s.isWhole()) s.clockChange().toPlayer(s.source.info.playerOffsetUs) else 0

    fun pause() = player.pause()

    /** Whether the last frame has been played. */
    val ended: Boolean get() = timeline != null && player.playbackState == Player.STATE_ENDED

    /** Whether time goes on: not while it waits for data. */
    val running: Boolean get() = player.isPlaying

    /** The time of the edit that is heard and seen now. */
    fun positionUs(): Long {
        val t = timeline ?: return 0
        if (isDrawn) return player.currentPosition * 1000
        val i = player.currentMediaItemIndex.coerceIn(t.segments.indices)
        return t.startUsOf(i) + player.currentPosition * 1000 - startOf(t.segments[i])
    }

    /** The frame on screen. While seeking, the one asked for. The player counts only whole milliseconds, so it may be up to one later. */
    fun frame(): Int {
        val t = timeline ?: return 0
        if (player.playbackState == Player.STATE_ENDED) return t.lastFrame
        if (isDrawn) return t.frameAt(player.currentPosition * 1000 + 999)
        val i = player.currentMediaItemIndex.coerceIn(t.segments.indices)
        val at = t.startUsOf(i) + player.currentPosition * 1000 + 999 - startOf(t.segments[i])
        return t.frameAt(at).coerceIn(t.framesOf(i))
    }

    fun release() {
        player.release()
        pictures.release()
    }
}

/** ExoPlayer's usual parts, with [StopAfterPlay] around the sound output, and an [EditRenderer] beside the one for videos. */
@OptIn(UnstableApi::class)
private class OwnRenderers(context: Context, private val pictures: EditPictures) : DefaultRenderersFactory(context) {
    lateinit var switch: SurfaceSwitch
        private set

    override fun buildVideoRenderers(
        context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector, enableDecoderFallback: Boolean, eventHandler: Handler,
        eventListener: VideoRendererEventListener, allowedVideoJoiningTimeMs: Long, out: ArrayList<Renderer>,
    ) {
        val usual = ArrayList<Renderer>()
        super.buildVideoRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback, eventHandler, eventListener, allowedVideoJoiningTimeMs, usual)
        switch = SurfaceSwitch(usual.single(), pictures)
        out += switch
        out += EditRenderer(pictures)
    }

    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean) =
        DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
            .setAudioOutputProvider(object : ForwardingAudioOutputProvider(AudioTrackAudioOutputProvider.Builder(context).build()) {
                override fun getAudioOutput(config: AudioOutputProvider.OutputConfig) = StopAfterPlay(super.getAudioOutput(config))
            })
            .build()
}

/**
 * Before it starts, ExoPlayer fills the buffer of the sound output, which holds half a second. If that is all there is, it calls [stop],
 * "play the rest and stop", before [play]. Media3 1.11.2 then never starts the output, and nothing is heard. So this stop waits for the start.
 */
@OptIn(UnstableApi::class)
class StopAfterPlay(output: AudioOutput) : ForwardingAudioOutput(output) {
    private var playing = false
    private var stopWaits = false

    override fun play() {
        super.play()
        playing = true
        if (stopWaits) super.stop()
        stopWaits = false
    }

    override fun pause() {
        super.pause()
        playing = false
    }

    override fun stop() = if (playing) super.stop() else stopWaits = true
}
