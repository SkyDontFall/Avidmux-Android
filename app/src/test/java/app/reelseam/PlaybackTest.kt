// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.annotation.OptIn
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.test.core.app.ApplicationProvider
import java.lang.reflect.Proxy
import app.reelseam.engine.Draft
import app.reelseam.engine.Footage
import app.reelseam.engine.Segment
import app.reelseam.engine.Timeline
import app.reelseam.engine.EffectFile
import app.reelseam.engine.Layer
import app.reelseam.engine.LayerContent
import app.reelseam.engine.LayerStyle
import app.reelseam.engine.LayerTrack
import app.reelseam.engine.Motion
import app.reelseam.engine.Moving
import app.reelseam.engine.OutputPicture
import app.reelseam.engine.PictureSize
import app.reelseam.engine.Placing
import app.reelseam.engine.VideoSource
import app.reelseam.engine.seen
import app.reelseam.engine.Transition
import app.reelseam.engine.TransitionKind
import java.time.Duration
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowNativeSurface
import org.robolectric.shadows.ShadowSurfaceTexture

/** The real player with stand-ins for the phone's decoders: they take their time, but produce no picture. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [HostParcelFileDescriptor::class])
class PlaybackTest {
    @get:Rule(order = 0) val host = HostEngine()
    @get:Rule(order = 1) val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    /** An earlier test in this process may have found no decoders, which the player remembers. */
    @Before
    fun forgetDecoders() = MediaCodecUtil.clearDecoderInfoCache()

    private val store = ViewModelStore()

    /** Else the player would go on during the tests that follow. */
    @After
    fun stop() = store.clear()

    private val model by lazy {
        val factory = viewModelFactory { initializer { EditorViewModel(ApplicationProvider.getApplicationContext<App>()) } }
        ViewModelProvider(store, factory)[EditorViewModel::class.java].also {
            it.player.setVideoSurface(Surface(SurfaceTexture(1)))
        }
    }
    private val state get() = model.state.value
    private val draft get() = state.draft!!

    /** The limit is generous, as Windows may sleep three times as long as asked. */
    private fun waitFor(what: String, each: () -> Unit = {}, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 30_000
        while (!condition()) {
            assertTrue("Timed out: $what at ${state.draft?.frame}, ${state.message}, ${state.unplayable.size}", System.currentTimeMillis() < end)
            // No faster than real time, or the decoders fall behind and skip frames.
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(5))
            Thread.sleep(5)
            each()
        }
    }

    private fun open(vararg names: String) {
        model.open(names.map(host::clip))
        waitFor("opened") { state.opening == null && state.draft != null }
    }

    /** Plays to the end and returns every frame that was current meanwhile. */
    private fun play(): List<Int> {
        val seen = mutableListOf(draft.frame)
        model.togglePlay()
        waitFor("end", { if (draft.frame != seen.last()) seen += draft.frame }) { !state.playing }
        assertEquals(emptySet<Any>(), state.unplayable)
        return seen
    }

    @Test
    fun playsAcrossCutsAndFiles() {
        open("h264_bf.mp4", "insert.mp4")
        model.goTo(20); model.setStart(); model.goTo(110); model.setEnd(); model.deleteMarked()
        assertEquals(listOf(20, 60), draft.timeline.cuts)
        model.goTo(5)
        val seen = play()
        assertEquals("never goes back", seen.sorted(), seen)
        assertEquals(5, seen.first())
        assertEquals(draft.timeline.lastFrame, seen.last())
        assertEquals("the last frame was played to its end", draft.timeline.durationUs, draft.positionUs)
        // The clock of the test runs in steps of 10 ms and the display follows every 33 ms.
        assertTrue("$seen", seen.zipWithNext().all { (a, b) -> b - a <= 3 })
    }

    /** The player itself always goes at its usual speed, so its clock and its sound are those of the edited video. */
    @Test
    fun playsPartsAtAnotherSpeed() {
        val wrong = mutableListOf<String>()
        for (name in listOf("h264_nobf.mp4", "mpeg2_offset.ts", "h264_nobf.mkv")) for (percent in listOf(50, 200)) {
            open(name)
            val isCut = name.endsWith("mkv")
            if (isCut) { model.goTo(0); model.setStart(); model.goTo(10); model.setEnd(); model.deleteMarked() }
            model.changeSpeed(draft.timeline.all, null, percent)
            val start = if ("nobf" in name) 40 else draft.timeline.keyframeAfter(30)!!
            model.goTo(start)
            waitFor("$name ready") { model.player.playbackState == Player.STATE_READY || state.unplayable.isNotEmpty() }
            assertTrue("$name lasts ${model.player.duration} ms", abs(model.player.duration - draft.timeline.durationUs / 1000) < 100)
            val shown = AtomicLong(-1)
            (model.player as ExoPlayer).setVideoFrameMetadataListener { us, _, _, _ -> shown.compareAndSet(-1, us) }
            model.togglePlay()
            waitFor("$name playing") { shown.get() >= 0 || state.unplayable.isNotEmpty() }
            val (source, frame) = draft.timeline.sourceFrame(start)
            val wanted = (source.info.playerOffsetUs + source.index.startUs(frame)) * 100 / percent
            if (abs(shown.get() - wanted) > 2000) wrong += "$name $percent%: ${shown.get()} instead of $wanted"
            model.pause()
        }
        assertEquals(emptyList<String>(), wrong)
        // Slow, fast and as it is, up to the end.
        open("h264_nobf.mp4")
        model.goTo(0); model.setStart(); model.goTo(100); model.setEnd(); model.deleteMarked()
        model.changeSpeed(10..19, null, 50); model.changeSpeed(20..39, null, 200, keepsPitch = false)
        model.goTo(5)
        val seen = play()
        assertEquals("never goes back", seen.sorted(), seen)
        assertEquals(5 to draft.timeline.lastFrame, seen.first() to seen.last())
        // A new part may begin a moment late, as in the test above.
        assertEquals("slow enough to see each frame", (11..19).toList(), seen.filter { it in 11..19 })
    }

    /** The speed changes on the way. A picture that stays, or goes backwards, stays in the player, and the position goes on. */
    @Test
    fun playsRampsAndFrozenFrames() {
        val wrong = mutableListOf<String>()
        for (name in listOf("h264_nobf.mp4", "mpeg2_offset.ts", "h264_nobf.mkv")) for ((from, to) in listOf(50 to 200, 200 to 50)) {
            open(name)
            model.changeSpeed(draft.timeline.all, null, from, to)
            val start = if ("nobf" in name) 60 else draft.timeline.keyframeAfter(50)!!
            model.goTo(start)
            waitFor("$name ready") { model.player.playbackState == Player.STATE_READY || state.unplayable.isNotEmpty() }
            assertTrue("$name lasts ${model.player.duration} ms", abs(model.player.duration - draft.timeline.durationUs / 1000) < 100)
            val shown = AtomicLong(-1)
            (model.player as ExoPlayer).setVideoFrameMetadataListener { us, _, _, _ -> shown.compareAndSet(-1, us) }
            model.togglePlay()
            waitFor("$name playing") { shown.get() >= 0 || state.unplayable.isNotEmpty() }
            val (source, frame) = draft.timeline.sourceFrame(start)
            val wanted = draft.timeline.segments[0].speed.run { timeOf(source.index.startUs(frame).toDouble()) - timeOf(-source.info.playerOffsetUs.toDouble()) }
            if (abs(shown.get() - wanted) > 2000) wrong += "$name $from to $to: ${shown.get()} instead of $wanted"
            model.pause()
        }
        assertEquals(emptyList<String>(), wrong)
        open("h264_nobf.mp4")
        model.goTo(0); model.setStart(); model.goTo(110); model.setEnd(); model.deleteMarked()
        val changes = listOf<Pair<String, () -> Unit>>(
            "a ramp" to { model.changeSpeed(draft.timeline.all, null, 50, 200) },
            "backwards" to { model.changeMotion(10..29, null) { it.copy(reversed = true) } },
            "a pause" to { model.goTo(10); model.freeze(700_000, soundGoesOn = false) },
            "the sound goes on" to { model.goTo(10); model.freeze(700_000, soundGoesOn = true) },
        )
        for ((what, change) in changes) {
            change()
            model.goTo(5)
            val seen = play()
            assertEquals("$what never goes back", seen.sorted(), seen)
            assertEquals(what, 5 to draft.timeline.lastFrame, seen.first() to seen.last())
            model.undo()
        }
    }

    /** Else sound that fits into the player's buffer would never start (bug 18). */
    @Test
    fun aStopWaitsUntilTheSoundPlays() {
        val calls = mutableListOf<String>()
        val output = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(AudioOutput::class.java)) { _, method, _ -> calls += method.name; null }
        fun callsOf(use: StopAfterPlay.() -> Unit) = calls.apply { clear(); StopAfterPlay(output as AudioOutput).use() }.toList()
        assertEquals("short", listOf("play", "stop"), callsOf { stop(); play() })
        assertEquals("long", listOf("play", "stop", "pause"), callsOf { play(); stop(); pause() })
        assertEquals("paused near the end", listOf("play", "pause", "play", "stop"), callsOf { play(); pause(); stop(); play() })
        assertEquals("not stopped again", listOf("play", "stop", "pause", "play"), callsOf { stop(); play(); pause(); play() })
    }

    /** A tap on the current position stops playing too, and then the still has to be the frame it stopped at. */
    @Test
    fun goingToTheCurrentFrameWhilePlayingShowsThatFrame() {
        open("h264_nobf.mp4")
        waitFor("still") { state.pictureFrame?.frame == 0 }
        model.togglePlay()
        waitFor("playing") { draft.frame >= 20 }
        // Where the player will be found; the clock of the test stands still between steps.
        model.pause(showFrame = false)
        model.togglePlay()
        model.goTo(draft.frame)
        val stopped = draft.frame
        assertFalse(state.playing)
        waitFor("still of frame $stopped, shown is ${state.pictureFrame?.frame}") { state.pictureFrame?.frame == draft.frame }
    }

    /** Compares the first picture the player shows with the frame it was asked for, by the file's own clock. */
    @Test
    fun startsAtTheFrameOnScreenInEveryKindOfFile() {
        val wrong = mutableListOf<String>()
        val names = listOf(
            "h264_nobf.mp4", "h264_nobf.mkv", "hevc_nobf.ts", "h264_bf.mp4", "h264_bf.ts", "mpeg2_offset.ts", "editlist.mp4", "hevc_bf.mov",
        )
        for (name in names) {
            open(name)
            for (cut in listOf(false, true)) {
                if (cut) { model.goTo(0); model.setStart(); model.goTo(10); model.setEnd(); model.deleteMarked() }
                // The stand-in decoder does not sort B-frames, but nothing comes before a keyframe.
                val start = if ("nobf" in name) 40 else draft.timeline.keyframeAfter(30)!!
                model.goTo(start)
                // Else the picture it gets ready with, before it is asked for this one, may still come.
                waitFor("$name ready") { model.player.playbackState == Player.STATE_READY || state.unplayable.isNotEmpty() }
                val shown = AtomicLong(-1)
                (model.player as ExoPlayer).setVideoFrameMetadataListener { us, _, _, _ -> shown.compareAndSet(-1, us) }
                model.togglePlay()
                waitFor("$name playing") { shown.get() >= 0 || state.unplayable.isNotEmpty() }
                val (source, frame) = draft.timeline.sourceFrame(start)
                val wanted = source.info.playerOffsetUs + source.index.startUs(frame)
                if (abs(shown.get() - wanted) > 2000) wrong += "$name cut=$cut: ${shown.get()} instead of $wanted"
                model.pause()
            }
            model.undo()
        }
        assertEquals(emptyList<String>(), wrong)
    }

    /** The desktop draws nothing, but the player's clock, the files, and which frames are due are as on a phone. */
    @Config(shadows = [HostSurfaceTexture::class])
    @Test
    fun playsTransitionsAsOneItem() {
        open("h264_bf.mp4", "insert.mp4")
        val (one, two) = draft.timeline.segments.map { it.source }
        val problems = mutableListOf<String>()
        var ended = false
        val player = EditPlayer(ApplicationProvider.getApplicationContext(), object : EditPlayer.Listener {
            override fun uriOf(source: Footage) = state.videos.getValue(source).uri
            override fun onEnded() { ended = true }
            override fun onUnplayable(source: Footage) { problems += "unplayable" }
            override fun onSoundProblem(problem: String?) { problem?.let { problems += it } }
            override fun onNotShown(what: String) { problems += "no $what" }
        })
        try {
            player.player.setVideoSurface(Surface(SurfaceTexture(1)))
            val mixed = Timeline.of(listOf(Segment(one, 0..49), Segment(two, 0..39, transition = Transition(TransitionKind.Crossfade, 400_000))))
            val cut = Timeline.of(listOf(Segment(one, 0..19)))
            // From one way of playing to the other and back.
            for ((timeline, from) in listOf(cut to 0, mixed to 0, cut to 0, mixed to 45)) {
                ended = false
                player.show(timeline, state.main!!.source, state.soundTracks.take(1), Draft(timeline).output(one))
                player.playFrom(from)
                val seen = mutableListOf(player.frame())
                waitFor("end", { if (player.frame() != seen.last()) seen += player.frame() }) { ended || problems.isNotEmpty() }
                assertEquals(emptyList<String>(), problems)
                assertEquals("never goes back", seen.sorted(), seen)
                assertEquals(from to timeline.lastFrame, seen.first() to seen.last())
                player.pause()
            }
            // The app leaves the screen: the sound goes on and ends.
            ended = false
            player.playFrom(0)
            waitFor("some frames") { player.frame() > 10 }
            player.player.clearVideoSurface()
            waitFor("end without pictures") { ended || problems.isNotEmpty() }
            assertEquals(mixed.lastFrame, player.frame())
            assertEquals(emptyList<String>(), problems)
        } finally {
            player.release()
        }
    }

    /** A failure can pass, such as a decoder that another app used. */
    @Test
    fun playTriesAgainAfterAnError() {
        open("h264_bf.mp4")
        val player = model.player as ExoPlayer
        fun fail() {
            player.createMessage { _, _ -> throw ExoPlaybackException.createForUnexpected(RuntimeException("test")) }.setLooper(player.playbackLooper).send()
            waitFor("reported") { state.unplayable.isNotEmpty() }
            assertFalse(state.playing)
            assertEquals(Player.STATE_IDLE, player.playbackState)
        }
        fail()
        model.togglePlay()
        assertEquals(null, state.playbackProblem)
        waitFor("some frames") { draft.frame > 5 || state.unplayable.isNotEmpty() }
        assertEquals(emptySet<Any>(), state.unplayable)
        fail()
        model.goTo(0)
        play()
    }

    /** The same for an edit whose pictures the app draws itself. */
    @Config(shadows = [HostSurfaceTexture::class])
    @Test
    fun playTriesToDrawAgain() {
        open("h264_bf.mp4", "insert.mp4")
        val (one, two) = draft.timeline.segments.map { it.source }
        var failures = 0
        var ended = false
        val player = EditPlayer(ApplicationProvider.getApplicationContext(), object : EditPlayer.Listener {
            override fun uriOf(source: Footage) = if (source == one) host.document("later.mp4") else state.videos.getValue(source).uri
            override fun onEnded() { ended = true }
            override fun onUnplayable(source: Footage) { failures++ }
            override fun onSoundProblem(problem: String?) = Unit
            override fun onNotShown(what: String) = Unit
        })
        try {
            player.player.setVideoSurface(Surface(SurfaceTexture(1)))
            val timeline = Timeline.of(listOf(Segment(one, 0..29), Segment(two, 0..29, transition = Transition(TransitionKind.Crossfade, 400_000))))
            player.show(timeline, state.main!!.source, emptyList(), Draft(timeline).output(one))
            waitFor("reported") { failures == 1 }
            player.pause()
            player.playFrom(0)
            waitFor("reported again") { failures == 2 }
            player.pause()
            host.document("later.mp4", "h264_bf.mp4")
            ended = false
            player.playFrom(0)
            waitFor("end") { ended || failures > 2 }
            assertEquals(2, failures)
        } finally {
            player.release()
        }
    }

    private fun stored(clip: String) =
        ApplicationProvider.getApplicationContext<App>().contentResolver.openInputStream(host.clip(clip))!!.use { EffectFile.store(it, clip.substringAfterLast('/')) }

    /** One layer of each kind, over all of an edit of this length. */
    private fun layersOf(video: Footage, lengthUs: Long) = listOf(
        LayerContent.Video(Segment(video, 0..24)), LayerContent.Animation(stored("golden/transparent.gif"), true, lengthUs),
        LayerContent.Image(stored("images/png/img_001.png"), lengthUs), LayerContent.Text("Layers", lengthUs),
    ).map { LayerTrack(listOf(Layer(it, 0, LayerStyle(Placing(scale = Moving(0.4)))))) }

    @Config(shadows = [HostSurfaceTexture::class, HostSurface::class])
    @Test
    fun playsLayers() {
        // The main video has no sound, so all that is heard is that of a layer.
        open("noaudio.mp4", "insert.mp4")
        val (one, two) = draft.timeline.segments.map { it.source }
        val problems = mutableListOf<String>()
        var ended = false
        val player = EditPlayer(ApplicationProvider.getApplicationContext(), object : EditPlayer.Listener {
            override fun uriOf(source: Footage) = state.videos.getValue(source).uri
            override fun onEnded() { ended = true }
            override fun onUnplayable(source: Footage) { problems += "unplayable" }
            override fun onSoundProblem(problem: String?) { problem?.let { problems += it } }
            override fun onNotShown(what: String) { problems += "no $what" }
        })
        try {
            player.player.setVideoSurface(Surface(SurfaceTexture(1)))
            val timeline = Timeline.of(listOf(Segment(one, 0..24)))
            val layers = layersOf(two, timeline.durationUs)
            for (hidden in listOf(false, true)) {
                ended = false
                val seen = if (hidden) layers.map { it.copy(hidden = true) } else layers
                player.show(timeline, state.main!!.source, emptyList(), Draft(timeline, layers = seen).output(one), seen)
                player.playFrom(0)
                waitFor("sound") { player.player.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO) || problems.isNotEmpty() }
                waitFor("end") { ended || problems.isNotEmpty() }
                assertEquals(emptyList<String>(), problems)
                assertEquals(timeline.lastFrame, player.frame())
            }
        } finally {
            player.release()
        }
    }

    /** As fast as they come, so that nothing is ever late. */
    @Config(shadows = [HostSurfaceTexture::class, HostSurface::class])
    @Test
    fun layersMoveOverAFrameThatStays() {
        open("h264_bf.mp4", "insert.mp4")
        val (one, two) = draft.timeline.segments.map { it.source }
        val usual = Timeline.of(listOf(Segment(one, 0..9), Segment(one, 10..10, motion = Motion(holdUs = 1_000_000)), Segment(one, 11..20)))
        val problems = mutableListOf<String>()
        fun shown(layers: List<Layer>, timeline: Timeline = usual, lateUs: Long = 0): Int {
            val pictures = object : EditPictures(ApplicationProvider.getApplicationContext(), object : Listener {
                override fun onUnplayable(source: Footage) { problems += "unplayable" }
                override fun onNotShown(what: String) { problems += what }
            }) {
                override fun nowUs(next: Long) = next + lateUs
            }
            try {
                pictures.show(EditPictures.Scene(timeline, Draft(timeline).output(one) ?: OutputPicture(one as VideoSource, PictureSize(640, 360)), state.videos.mapValues { it.value.uri }, layers))
                pictures.drawOn(Surface(SurfaceTexture(1)))
                pictures.setClock(0, 0, true)
                waitFor("end") { pictures.hasEnded }
                assertEquals(lateUs > 0, pictures.leftOut > 0)
                return pictures.shown
            } finally {
                pictures.release()
            }
        }
        assertEquals("without layers", 21, shown(emptyList()))
        // 30 pictures for the second that stays, instead of one.
        assertEquals("with layers", 50, shown(layersOf(two, usual.durationUs).seen))
        assertEquals("a layer that is over before it", 21, shown(listOf(Layer(LayerContent.Text("Text", 300_000)))))
        assertEquals(emptyList<String>(), problems)
        // More than the phone may have to play at once: the others stand still, and the app says so.
        shown(List(EditPictures.AT_ONCE) { Layer(LayerContent.Video(Segment(two, 0..24))) })
        assertEquals(setOf(EditPictures.ALL_MOVING), problems.toSet())
        // Always 50 ms late, so at least every second picture is left out. Then the videos of layers need not keep up, but it goes on to the end.
        problems.clear()
        val whole = Segment(one, 0..one.index.lastFrame)
        shown(listOf(Layer(LayerContent.Video(whole))), Timeline.of(listOf(whole, whole)), 50_000)
        assertEquals(listOf(EditPictures.EACH_PICTURE), problems)
    }
}

/** Without a GPU, nobody says that a picture has arrived in the texture. So all of them have. */
@Implements(SurfaceTexture::class)
class HostSurfaceTexture : ShadowSurfaceTexture() {
    @Implementation
    protected fun setOnFrameAvailableListener(listener: SurfaceTexture.OnFrameAvailableListener, @Suppress("unused") handler: Handler?) =
        repeat(10_000) { listener.onFrameAvailable(null) }
}

/** Without a GPU, a surface has no memory to draw to. It extends the native one, as threads release surfaces when the next test may run already. */
@Implements(Surface::class)
class HostSurface : ShadowNativeSurface() {
    @Implementation
    @Suppress("unused")
    fun lockCanvas(inOutDirty: Rect?): Canvas = Canvas(Bitmap.createBitmap(4096, 4096, Bitmap.Config.ALPHA_8))

    @Implementation
    override fun unlockCanvasAndPost(canvas: Canvas) = Unit

    /** As the export does it: `edge` in transition.cpp. */
    @Test
    fun aWipeAndASlideMoveByTwoPixels() {
        for (kind in listOf(TransitionKind.Wipe, TransitionKind.Slide)) {
            assertEquals(124 / 640.0, EditPictures.shownShare(kind, 0.1953, 640), 1e-12) // 62.496 pairs
            assertEquals(126 / 640.0, EditPictures.shownShare(kind, 0.1954, 640), 1e-12) // 62.528 pairs
        }
        assertEquals(0.1953, EditPictures.shownShare(TransitionKind.Crossfade, 0.1953, 640), 0.0)
        assertEquals(0.1953, EditPictures.shownShare(TransitionKind.Zoom, 0.1953, 640), 0.0)
    }
}
