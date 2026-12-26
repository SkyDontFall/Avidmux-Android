// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.BatteryManager
import android.os.ParcelFileDescriptor
import android.view.Surface
import android.view.TextureView
import android.widget.LinearLayout
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Crop as CropEffect
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.avidmuxport.engine.Crop
import app.avidmuxport.engine.Effects
import app.avidmuxport.engine.Fade
import app.avidmuxport.engine.Finish
import app.avidmuxport.engine.OutputPicture
import app.avidmuxport.engine.PictureSize
import app.avidmuxport.engine.StillDecoder
import app.avidmuxport.engine.VideoSource
import java.io.File
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * How well a phone plays with effects: ExoPlayer with its own effects against the engine, to choose one of them (A3 in
 * BUILD_PROMPT.md). A person reads the numbers in files/results/playing.txt; the test itself only fails if nothing is shown.
 * The phone must not be charging, or the current means nothing.
 */
@OptIn(UnstableApi::class)
class PlayingSpeedTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
    private val lines = mutableListOf<String>()
    private lateinit var scenario: ActivityScenario<MainActivity>

    /** Counts the pictures that reach the screen. */
    private class Screen(val view: TextureView) : TextureView.SurfaceTextureListener {
        val shown = AtomicInteger()
        val firstAt = AtomicLong()
        val ready = CountDownLatch(1)

        init { view.surfaceTextureListener = this }

        fun restart() { shown.set(0); firstAt.set(0) }
        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) = ready.countDown()
        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture) = true
        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
            if (shown.getAndIncrement() == 0) firstAt.set(System.nanoTime())
        }
    }

    @Before
    fun start() { scenario = ActivityScenario.launch(MainActivity::class.java) }

    @After
    fun writeDown() {
        scenario.close()
        File(app.getExternalFilesDir("results"), "playing.txt").appendText(lines.joinToString("\n", postfix = "\n"))
    }

    private fun screens(count: Int): List<Screen> {
        lateinit var made: List<Screen>
        scenario.onActivity { activity ->
            val all = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            made = List(count) { Screen(TextureView(activity)).also { all.addView(it.view, LinearLayout.LayoutParams(-1, 0, 1f)) } }
            activity.setContentView(all)
        }
        for (s in made) assertTrue("no surface", s.ready.await(5, TimeUnit.SECONDS))
        return made
    }

    /** The mean current in mA while [work] runs, and what it returned. */
    private fun <T> withCurrent(work: () -> T): Pair<T, Long> {
        val battery = app.getSystemService(BatteryManager::class.java)
        val seen = mutableListOf<Int>()
        var done = false
        val watch = thread { while (!done) { seen += battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW); Thread.sleep(100) } }
        try { return work() to seen.average().toLong() / 1000 } finally { done = true; watch.join() }
    }

    private fun note(what: String, frames: Int, seconds: Double, started: Long, on: List<Screen>, current: Long, more: String = "") {
        for (s in on) {
            val shown = s.shown.get()
            lines += "%s: %d of %d pictures, %.1f per second, %.1f %% left out, first after %d ms, %d mA%s".format(
                Locale.ROOT, what, shown, frames, shown / seconds, 100.0 * (frames - shown).coerceAtLeast(0) / frames, (s.firstAt.get() - started) / 1_000_000, current, more)
            println(lines.last())
            assertTrue("nothing was shown: $what", shown > 0)
        }
    }

    /** Plays the file [times] times in a row with ExoPlayer's effects. */
    private fun player(what: String, file: File, frames: Int, seconds: Double, times: Int, on: List<Screen>, effects: List<Effect>) {
        val ended = CountDownLatch(on.size)
        var problem: PlaybackException? = null
        val players = mutableListOf<ExoPlayer>()
        on.forEach(Screen::restart)
        val started = System.nanoTime()
        val (_, current) = withCurrent {
            scenario.onActivity { activity ->
                // media3-effect is only in this test APK, so its shaders are among the resources of the test, not of the app. Media3
                // asks for the application context, so that has to have them too.
                val test = InstrumentationRegistry.getInstrumentation().context
                val withShaders = object : ContextWrapper(activity) {
                    override fun getResources(): Resources = test.resources
                    override fun getAssets(): AssetManager = test.assets
                    override fun getApplicationContext(): Context = this
                }
                for (s in on) players += ExoPlayer.Builder(withShaders).build().apply {
                    if (effects.isNotEmpty()) setVideoEffects(effects)
                    trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
                    setVideoTextureView(s.view)
                    // The player takes the place of the listener that counts.
                    val inner = s.view.surfaceTextureListener!!
                    s.view.surfaceTextureListener = object : TextureView.SurfaceTextureListener by inner {
                        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) { inner.onSurfaceTextureUpdated(texture); s.onSurfaceTextureUpdated(texture) }
                    }
                    setMediaItems(List(times) { MediaItem.fromUri(Uri.fromFile(file)) })
                    addListener(object : Player.Listener {
                        override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) ended.countDown() }
                        override fun onPlayerError(error: PlaybackException) { problem = error; ended.countDown() }
                    })
                    prepare()
                    play()
                }
            }
            ended.await((seconds * times * 3 + 10).toLong(), TimeUnit.SECONDS)
        }
        var dropped = 0
        scenario.onActivity { for (p in players) { dropped += p.videoDecoderCounters?.droppedBufferCount ?: 0; p.release() } }
        for (s in on) s.view.surfaceTextureListener = s
        problem?.let { lines += "$what: does not work: ${it.errorCodeName}"; return }
        note(what, frames * times, seconds * times, started, on, current, ", the player says $dropped left out")
    }

    /** Plays with the engine: one thread makes the pictures, this one shows each when it is time, or not at all if it is late. */
    private fun engine(what: String, source: VideoSource, finish: Finish, phones: Boolean, times: Int, on: List<Screen>) {
        val index = source.index
        val count = index.lastFrame + 1
        val length = index.startUs(index.lastFrame) + index.startUs(1) - index.startUs(0)
        fun due(n: Int) = n / count * length + index.startUs(n % count)
        val spent = AtomicLong()
        val made = AtomicInteger()
        on.forEach(Screen::restart)
        val started = System.nanoTime()
        val (_, current) = withCurrent {
            on.map { s ->
                thread {
                    val free = ArrayBlockingQueue<Bitmap>(4)
                    val ready = ArrayBlockingQueue<Pair<Int, Bitmap>>(8)
                    repeat(4) { free += finish.output.size.run { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) } }
                    val clock = AtomicLong()  // when the first picture was due
                    val maker = thread {
                        StillDecoder(source, phones = phones).use { decoder ->
                            for (n in 0..<count * times) {
                                if (clock.get() != 0L && due(n) * 1000 + clock.get() < System.nanoTime()) continue
                                val bitmap = free.take()
                                val before = System.nanoTime()
                                decoder.renderInto(bitmap, n % count, finish)
                                spent.addAndGet(System.nanoTime() - before)
                                made.incrementAndGet()
                                ready.put(n to bitmap)
                            }
                            ready.put(-1 to free.take())
                        }
                    }
                    Surface(s.view.surfaceTexture).run {
                        while (true) {
                            val (n, bitmap) = ready.take()
                            if (n < 0) break
                            if (n == 0) clock.set(System.nanoTime())
                            val wait = due(n) * 1000 + clock.get() - System.nanoTime()
                            if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt())
                            val canvas = lockHardwareCanvas()
                            canvas.drawColor(android.graphics.Color.BLACK)
                            val scale = minOf(canvas.width.toFloat() / bitmap.width, canvas.height.toFloat() / bitmap.height)
                            canvas.drawBitmap(bitmap, null, RectF(0f, 0f, bitmap.width * scale, bitmap.height * scale), null)
                            unlockCanvasAndPost(canvas)
                            free.put(bitmap)
                        }
                        release()
                    }
                    maker.join()
                }
            }.forEach(Thread::join)
        }
        Thread.sleep(100)
        note(what, count * times, length * times / 1e6, started, on, current, ", %.1f ms for each picture".format(Locale.ROOT, spent.get() / 1e6 / made.get()))
    }

    private fun measure(clip: String, times: Int, atOnce: Int = 1) {
        val file = File(app.getExternalFilesDir("clips"), clip)
        assertTrue("$file is missing. Run testclips/make.py and testclips/push.sh", file.exists())
        val on = screens(atOnce)
        val name = if (atOnce == 1) clip else "$atOnce × $clip"
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { VideoSource.open(it) }.use { source ->
            val index = source.index
            val frames = index.lastFrame + 1
            val seconds = (index.startUs(index.lastFrame) + index.startUs(1) - index.startUs(0)) / 1e6
            val (width, height) = source.info.run { width to height }
            val end = index.startUs(index.lastFrame)

            // Half of the width, turned, faded, and in the size of a screen that is 1080 pixels wide.
            val target = PictureSize(1080, 1920)
            val whole = PictureSize(height / 2 * 2, width / 2 * 2)
            val crop = Crop(0, whole.height / 8 * 2, whole.width, whole.height / 4 * 2)
            val ours = Finish(Effects(turn = 90, crop = crop, fadeIn = Fade(0, end / 2), fadeOut = Fade(end / 2, end)), OutputPicture(source, target))
            val theirs = listOf<Effect>(
                ScaleAndRotateTransformation.Builder().setRotationDegrees(-90f).build(),
                CropEffect(-1f, 1f, -0.5f, 0.5f),
                MatrixTransformation { us -> Matrix().apply { val s = 1 + 0.2f * us / end; setScale(s, s) } },
                RgbMatrix { us, _ ->
                    val part = (if (us < end / 2) us else end - us).coerceIn(0, end / 2) / (end / 2f)
                    FloatArray(16).also { for (i in 0..2) it[i * 5] = part; it[15] = 1f }
                },
                Presentation.createForWidthAndHeight(target.width, target.height, Presentation.LAYOUT_SCALE_TO_FIT),
            )
            player("$name, ExoPlayer without effects", file, frames, seconds, times, on, listOf())
            player("$name, ExoPlayer with effects", file, frames, seconds, times, on, theirs)
            engine("$name, engine, software decoder", source, ours, false, times, on)
            engine("$name, engine, phone's decoder", source, ours, true, times, on)
        }
    }

    @Test fun fullHd() = measure("moving.mp4", 1)
    @Test fun fullHdTenBits() = measure("size_hlg_1920x1080.mp4", 5)
    @Test fun ultraHd() = measure("size_3840x2160.mp4", 5)
    @Test fun twoAtOnce() = measure("moving.mp4", 1, 2)
}
