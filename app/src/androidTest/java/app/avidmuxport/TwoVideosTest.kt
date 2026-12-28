// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.net.Uri
import android.os.Debug
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.Surface
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.avidmuxport.engine.Blend
import app.avidmuxport.engine.Container
import app.avidmuxport.engine.Draft
import app.avidmuxport.engine.Easing
import app.avidmuxport.engine.Edit
import app.avidmuxport.engine.EditStills
import app.avidmuxport.engine.Effort
import app.avidmuxport.engine.ExportMode
import app.avidmuxport.engine.Exporter
import app.avidmuxport.engine.Footage
import app.avidmuxport.engine.Layer
import app.avidmuxport.engine.LayerContent
import app.avidmuxport.engine.LayerStyle
import app.avidmuxport.engine.LayerTrack
import app.avidmuxport.engine.Mask
import app.avidmuxport.engine.MaskShape
import app.avidmuxport.engine.MovePoint
import app.avidmuxport.engine.Moving
import app.avidmuxport.engine.OutputPicture
import app.avidmuxport.engine.Placing
import app.avidmuxport.engine.Segment
import app.avidmuxport.engine.TextFont
import app.avidmuxport.engine.Timeline
import app.avidmuxport.engine.Transition
import app.avidmuxport.engine.TransitionKind
import app.avidmuxport.engine.VideoEncoder
import app.avidmuxport.engine.VideoSettings
import app.avidmuxport.engine.VideoSource
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * How fast two videos are drawn together, for playing and export, by the CPU and by the GPU, and with which decoders (milestone 3 in
 * BUILD_PROMPT.md). A person reads the numbers in files/results/two.txt. The way that the app plays has to meet
 * its budget in docs/design-decisions.md: how many pictures of an edit with one transition may be left out.
 */
@OptIn(UnstableApi::class)
class TwoVideosTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
    private val lines = mutableListOf<String>()
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun start() { scenario = ActivityScenario.launch(MainActivity::class.java) }

    @After
    fun writeDown() {
        scenario.close()
        File(app.getExternalFilesDir("results"), "two.txt").appendText(lines.joinToString("\n", postfix = "\n"))
    }

    /** Nearly always two at once: each segment is [frames] long and crossfades into the next one. */
    private class Case(val source: VideoSource, val file: File, frames: Int, count: Int, lengthUs: Long, val layers: List<Layer> = emptyList()) {
        val timeline = Timeline.of(List(count) { Segment(source, 0..<frames, transition = if (it == 0) null else Transition(TransitionKind.Crossfade, lengthUs)) })
        val output: OutputPicture = Draft(timeline, layers = layers.map { LayerTrack(listOf(it)) }).output(source)!!
        val seconds = timeline.durationUs / 1e6
        val scene get() = EditPictures.Scene(timeline, output, mapOf<Footage, Uri>(source to Uri.fromFile(file)), layers)
    }

    /** Runs [work], which returns the frames shown and left out, and notes that with the most memory used meanwhile. */
    private fun note(what: String, work: () -> Pair<Int, Int>): Pair<Int, Int> {
        // What the one before left behind does not count.
        System.gc()
        Thread.sleep(500)
        var most = 0L
        var done = false
        val before = Debug.getPss()
        val watch = thread { while (!done) { most = maxOf(most, Debug.getPss()); Thread.sleep(200) } }
        val started = System.nanoTime()
        val result = try { runCatching(work) } finally { done = true; watch.join() }
        val seconds = (System.nanoTime() - started) / 1e9
        lines += result.fold(
            { (shown, out) -> "%s: %d shown, %d left out, %.1f s, %.1f per second, %d MB at most, %d MB before".format(Locale.ROOT, what, shown, out, seconds, shown / seconds, most / 1024, before / 1024) },
            { "$what: does not work: $it" },
        )
        println(lines.last())
        return result.getOrDefault(0 to Int.MAX_VALUE)
    }

    private fun screen(): TextureView {
        lateinit var view: TextureView
        val ready = CountDownLatch(1)
        scenario.onActivity { activity ->
            view = TextureView(activity)
            view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) = ready.countDown()
                override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
                override fun onSurfaceTextureDestroyed(texture: SurfaceTexture) = true
                override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
            }
            activity.setContentView(view)
        }
        assertTrue("no surface", ready.await(5, TimeUnit.SECONDS))
        return view
    }

    private class Problems : EditPictures.Listener {
        @Volatile var what: String? = null
        override fun onUnplayable(source: Footage) { what = "unplayable" }
        override fun onNotShown(what: String) { this.what = "no $what" }
    }

    private fun EditPictures.playToEnd(case: Case, surface: Surface, seconds: Double, problems: Problems): Pair<Int, Int> {
        fun waitUntil(end: Long, condition: () -> Boolean) {
            while (!condition()) {
                check(problems.what == null) { problems.what!! }
                check(System.nanoTime() < end) { "not finished, $shown shown, $leftOut left out" }
                Thread.sleep(5)
            }
        }
        try {
            show(case.scene)
            drawOn(surface)
            seekTo(0)
            val end = System.nanoTime() + (seconds * 1e9).toLong()
            waitUntil(end) { isReady }
            setClock(0, SystemClock.elapsedRealtimeNanos() / 1000, true)
            waitUntil(end) { hasEnded }
            return shown to leftOut
        } finally {
            drawOn(null)
            release()
        }
    }

    private fun gpu(case: Case, on: TextureView, decoders: MediaCodecSelector): Pair<Int, Int> {
        val problems = Problems()
        return Surface(on.surfaceTexture).let { EditPictures(app, problems, decoders).playToEnd(case, it, case.seconds * 2 + 10, problems) }
    }

    /** The engine makes each picture, which is shown when it is due, or not at all if it is late before that. */
    private fun cpu(case: Case, on: TextureView, phones: Boolean): Pair<Int, Int> = EditStills(2, phones).use { stills ->
        val surface = Surface(on.surfaceTexture)
        var shown = 0
        var out = 0
        var clock = 0L
        for (n in case.timeline.all) {
            val due = case.timeline.startUs(n) * 1000
            if (clock != 0L && due + clock < System.nanoTime()) { out++; continue }
            val picture = stills.render(case.timeline.sourceFrame(n, case.output), 1920)
            if (clock == 0L) clock = System.nanoTime() - due
            val wait = due + clock - System.nanoTime()
            if (wait > 0) Thread.sleep(wait / 1_000_000)
            val canvas = surface.lockHardwareCanvas()
            canvas.drawBitmap(picture, null, RectF(0f, 0f, canvas.width.toFloat(), canvas.width / picture.width.toFloat() * picture.height), null)
            surface.unlockCanvasAndPost(canvas)
            shown++
        }
        surface.release()
        shown to out
    }

    private fun exportByEngine(case: Case, encoder: VideoEncoder, phones: Boolean): Pair<Int, Int> {
        val file = File(app.cacheDir, "two.mp4")
        val edit = Edit(case.source, case.timeline.segments, ExportMode.Reencode, tracks = emptyList(), output = case.output, phoneDecoder = phones, video = VideoSettings(encoder, effort = Effort.Fast))
        try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE).use { Exporter.export(edit, Container.Mp4, it) }
        } finally {
            file.delete()
        }
        return case.timeline.frameCount to 0
    }

    /** As fast as they come, into the phone's encoder. Nothing is written: this only says how fast it could be. */
    private fun exportByGpu(case: Case): Pair<Int, Int> {
        val size = case.output.size
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        encoder.configure(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, size.width, size.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, size.width * size.height * 8)
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = encoder.createInputSurface()
        encoder.start()
        val problems = Problems()
        var done = false
        val drain = thread {
            val info = MediaCodec.BufferInfo()
            // The phone can take the encoder away when it has too much to do.
            try {
                while (!done) encoder.dequeueOutputBuffer(info, 10_000).let { if (it >= 0) encoder.releaseOutputBuffer(it, false) }
            } catch (e: IllegalStateException) {
                problems.what = "the encoder stopped: $e"
            }
        }
        try {
            return object : EditPictures(app, problems) {
                override fun nowUs(next: Long) = next
            }.playToEnd(case, surface, case.seconds * 10 + 10, problems)
        } finally {
            done = true
            drain.join()
            encoder.release()
            surface.release()
        }
    }

    private fun measure(clip: String, frames: Int, count: Int, lengthUs: Long, mostLeftOut: Double) {
        val file = File(app.getExternalFilesDir("clips"), clip)
        assertTrue("$file is missing. Run testclips/make.py and testclips/push.sh", file.exists())
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { VideoSource.open(it) }.use { source ->
            val case = Case(source, file, frames, count, lengthUs)
            val on = screen()
            val one = Case(source, file, frames, 2, lengthUs)
            val (shown, out) = note("$clip, playing one transition, GPU, phone's decoders") { gpu(one, on, MediaCodecSelector.DEFAULT) }
            assertTrue("$shown shown, $out left out", out <= one.timeline.frameCount * mostLeftOut)
            note("$clip, playing, GPU, phone's decoders") { gpu(case, on, MediaCodecSelector.DEFAULT) }
            note("$clip, playing, GPU, Android's software decoders") { gpu(case, on, MediaCodecSelector.PREFER_SOFTWARE) }
            note("$clip, playing, CPU, engine's software decoder") { cpu(case, on, false) }
            note("$clip, playing, CPU, phone's decoders") { cpu(case, on, true) }
            note("$clip, export, GPU, phone's decoders and encoder") { exportByGpu(case) }
            for (phones in listOf(false, true)) for (encoder in listOf(VideoEncoder.PhoneH264, VideoEncoder.X264))
                note("$clip, export, CPU, ${if (phones) "phone's" else "engine's"} decoder, ${encoder.label}") { exportByEngine(case, encoder, phones) }
        }
    }

    /** This many videos at once, all but the first one as layers that move, and a text that moves over them. */
    private fun layers(clip: String, frames: Int, videos: Int, mostLeftOut: Double?) {
        TextFont.from(app)
        val file = File(app.getExternalFilesDir("clips"), clip)
        assertTrue("$file is missing. Run testclips/make.py and testclips/push.sh", file.exists())
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { VideoSource.open(it) }.use { source ->
            val length = source.index.endUs(frames - 1)
            fun moving(from: Double, to: Double) = Moving(listOf(MovePoint(0, from, Easing.Both), MovePoint(length, to)))
            val over = List(videos - 1) { n ->
                Layer(LayerContent.Video(Segment(source, 0..<frames)), 0, LayerStyle(Placing(moving(0.2 + 0.2 * n, 0.8 - 0.2 * n), moving(0.3, 0.7), Moving(0.4), moving(0.0, 30.0)), mask = Mask(MaskShape.Circle, softness = 20), blend = if (n == 0) Blend.Normal else Blend.Overlay))
            } + Layer(LayerContent.Text("Layers", length), 0, LayerStyle(Placing(moving(0.3, 0.7), moving(0.8, 0.8))))
            val case = Case(source, file, frames, 1, 0, over)
            val on = screen()
            val (shown, out) = note("$clip, $videos videos at once as layers, GPU, phone's decoders") { gpu(case, on, MediaCodecSelector.DEFAULT) }
            if (mostLeftOut != null) assertTrue("$shown shown, $out left out", out <= frames * mostLeftOut)
        }
    }

    @Test fun twoLayered() = layers("moving.mp4", 150, 2, 0.02)
    @Test fun threeLayered() = layers("moving.mp4", 150, 3, null)
    @Test fun fourLayered() = layers("moving.mp4", 150, 4, null)
    @Test fun twoLayeredUltraHd() = layers("size_3840x2160.mp4", 50, 2, null)

    @Test fun fullHd() = measure("moving.mp4", 150, 2, 4_000_000, 0.02)
    /** Here, a new decoder has to open every second, which is harder than usual edits. */
    @Test fun ultraHd() = measure("size_3840x2160.mp4", 50, 5, 950_000, 0.05)
}
