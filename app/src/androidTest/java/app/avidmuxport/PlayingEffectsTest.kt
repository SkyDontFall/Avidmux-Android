// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.TextureView
import android.widget.FrameLayout
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.avidmuxport.engine.Crop
import app.avidmuxport.engine.EditStills
import app.avidmuxport.engine.Effects
import app.avidmuxport.engine.Fade
import app.avidmuxport.engine.Fill
import app.avidmuxport.engine.Footage
import app.avidmuxport.engine.FrameRate
import app.avidmuxport.engine.ImageFiles
import app.avidmuxport.engine.Motion
import app.avidmuxport.engine.OutputPicture
import app.avidmuxport.engine.PictureSize
import app.avidmuxport.engine.Segment
import app.avidmuxport.engine.Timeline
import app.avidmuxport.engine.Transition
import app.avidmuxport.engine.TransitionKind
import app.avidmuxport.engine.VideoSource
import app.avidmuxport.engine.Zoom
import app.avidmuxport.engine.ZoomPart
import java.io.File
import kotlin.math.log10
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Playing an edit with effects shows what the still picture shows (A3 in BUILD_PROMPT.md): ExoPlayer's effects against the engine.
 * The player is paused, and its last picture is compared with the engine's of that frame and the frames beside it, as the player
 * may show one of those. The GPU scales and converts colors in its own way, so they are only alike, not the same.
 */
@OptIn(UnstableApi::class)
class PlayingEffectsTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun start() { scenario = ActivityScenario.launch(MainActivity::class.java) }

    @After
    fun stop() = scenario.close()

    /** In dB over all three colors. */
    private fun psnr(a: Bitmap, b: Bitmap): Double {
        fun Bitmap.pixels() = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
        val one = a.pixels()
        val two = b.pixels()
        var sum = 0.0
        for (i in one.indices) for (shift in intArrayOf(0, 8, 16)) {
            val d = (one[i] shr shift and 0xFF) - (two[i] shr shift and 0xFF)
            sum += d * d
        }
        val mean = sum / (a.width * a.height * 3)
        return if (mean == 0.0) 99.0 else 10 * log10(255.0 * 255.0 / mean)
    }

    /** Plays [segments] from [from] for a while, pauses, and compares. Returns what it found, for the message. */
    private fun compare(name: String, video: VideoSource, segments: List<Segment>, size: PictureSize, from: Int = 0, uriOf: (Footage) -> Uri): String {
        val timeline = Timeline.of(segments)
        val output = OutputPicture(video, size)
        lateinit var player: EditPlayer
        lateinit var view: TextureView
        scenario.onActivity { activity ->
            // The view has the size of the output: media3 fits the picture into the surface, so
            // a view of another shape would get borders that the still picture does not have.
            view = TextureView(activity)
            activity.setContentView(FrameLayout(activity).apply {
                addView(view, FrameLayout.LayoutParams(size.width, size.height))
            })
            player = EditPlayer(activity, object : EditPlayer.Listener {
                override fun uriOf(source: Footage): Uri = uriOf(source)
                override fun onEnded() = Unit
                override fun onUnplayable(source: Footage) { failed += "$name: unplayable" }
                override fun onSoundProblem(problem: String?) = Unit
                override fun onOnlyOne() { failed += "$name: only one at once" }
            })
            player.player.setVideoTextureView(view)
            player.show(timeline, video, emptyList(), output)
            player.playFrom(from)
        }
        Thread.sleep(1500)
        scenario.onActivity { player.pause() }
        Thread.sleep(500)
        var shown: Bitmap? = null
        var frame = 0
        scenario.onActivity {
            shown = view.getBitmap(size.width, size.height)
            frame = player.frame()
            player.release()
        }
        val played = shown!!
        val (best, still) = EditStills().use { stills ->
            (frame - 2..frame + 2).filter { it in timeline.all }.map { f -> stills.render(timeline.sourceFrame(f, output), 4096).let { psnr(played, it) to it } }.maxBy { it.first }
        }
        // For a person who wants to see why.
        val folder = app.getExternalFilesDir("results")
        for ((suffix, picture) in listOf("played" to played, "still" to still))
            File(folder, "${name.replace(' ', '_').replace(",", "")}_$suffix.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return "%s: %.1f dB near frame %d".format(name, best, frame).also(::println).also { if (best <= MIN_DB) failed += it }
    }

    @Test
    fun playingShowsTheEffects() {
        val file = File(app.getExternalFilesDir("clips"), "h264_bf.mp4")
        assertTrue("$file is missing. Run testclips/make.py and testclips/push.sh", file.exists())
        val results = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { VideoSource.open(it) }.use { video ->
            val all = 0..video.index.lastFrame
            fun one(effects: Effects) = listOf(Segment(video, all, effects))
            fun compare(name: String, segments: List<Segment>, size: PictureSize, from: Int = 0) = compare(name, video, segments, size, from) { Uri.fromFile(file) }
            listOf(
                compare("turned, mirrored and cropped", one(Effects(turn = 90, mirrored = true, crop = Crop(40, 100, 280, 400))), PictureSize(280, 400)),
                compare("cut to a square", one(Effects(fill = Fill.Cut)), PictureSize(360, 360)),
                compare("with borders", one(Effects()), PictureSize(400, 400)),
                compare("zoomed", one(Effects(zoom = Zoom(ZoomPart.middle(1.5), ZoomPart.middle(3.0), 0, 6_000_000))), PictureSize(640, 360)),
                compare("straightened", one(Effects(tilt = 300, crop = Crop(120, 80, 400, 200))), PictureSize(400, 200)),
                compare("fading to white", one(Effects(fadeOut = Fade(0, 6_000_000, Fade.WHITE))), PictureSize(640, 360)),
                // Two segments with their own effects, played from the middle of the first: the effects count from there.
                compare(
                    "two segments, from the middle",
                    listOf(Segment(video, 0..49, Effects(flipped = true)), Segment(video, 100..149, Effects(crop = Crop(0, 0, 320, 180)))),
                    PictureSize(640, 360), from = 30,
                ),
            )
        }
        File(app.getExternalFilesDir("results"), "playing_effects.txt").writeText(results.joinToString("\n", postfix = "\n"))
        assertTrue(failed.joinToString("; "), failed.isEmpty())
    }

    private fun clip(name: String) = File(app.getExternalFilesDir("clips"), name).also { assertTrue("$it is missing. Run testclips/make.py and testclips/push.sh", it.exists()) }
    private fun open(file: File) = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { VideoSource.open(it) }

    /** Paused in the middle of each kind of transition, between two videos with effects of their own, one of them turned by its file, and between two photos. */
    @Test
    fun playingShowsTransitions() {
        val files = listOf(clip("h264_bf.mp4"), clip("rot90.mp4"))
        val photos = List(2) { n ->
            File(app.cacheDir, "photo_$n.jpg").also { file ->
                val picture = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888)
                Canvas(picture).run {
                    drawColor(if (n == 0) Color.rgb(200, 120, 40) else Color.rgb(30, 90, 160))
                    drawCircle(300f + 500 * n, 300f, 200f, Paint().apply { color = Color.WHITE })
                }
                file.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            }
        }
        val images = VideoSource.open(ImageFiles(photos.map { it.name }, photos.map(File::length), FrameRate(1, 1)) { ParcelFileDescriptor.open(photos[it], ParcelFileDescriptor.MODE_READ_ONLY) })
        val results = images.use { open(files[0]).use { one -> open(files[1]).use { two ->
            val uris = mapOf<Footage, Uri>(one to Uri.fromFile(files[0]), two to Uri.fromFile(files[1]))
            fun into(kind: TransitionKind, us: Long = 3_000_000) = Transition(kind, us)
            // Playing for 1.5 s from where the transition begins ends in its middle.
            TransitionKind.entries.map { kind ->
                compare(kind.label, one, listOf(Segment(one, 0..99, Effects(mirrored = true)), Segment(two, 20..149, transition = into(kind))), PictureSize(640, 360), 25, uris::getValue)
            } + compare("after a transition", one, listOf(Segment(one, 0..49), Segment(two, 20..149, Effects(fill = Fill.Cut), transition = into(TransitionKind.Crossfade, 500_000))), PictureSize(640, 360), 37, uris::getValue) +
                compare("photos", images, listOf(Segment(images, 0..0, motion = Motion(holdUs = 4_000_000)), Segment(images, 1..1, Effects(zoom = Zoom(ZoomPart.ALL, ZoomPart.middle(2.0), 1_000_000, 2_000_000)), Motion(holdUs = 4_000_000), into(TransitionKind.Crossfade))),
                    PictureSize(640, 480), 1, uris::getValue)
        } } }
        photos.forEach { it.delete() }
        File(app.getExternalFilesDir("results"), "playing_transitions.txt").writeText(results.joinToString("\n", postfix = "\n"))
        assertTrue(failed.joinToString("; "), failed.isEmpty())
    }

    private val failed = mutableListOf<String>()

    private companion object {
        /** Clearly the same picture, put elsewhere or in other colors it would be far below. */
        const val MIN_DB = 25.0
    }
}
