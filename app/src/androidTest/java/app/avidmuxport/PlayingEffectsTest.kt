// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.TextureView
import android.widget.FrameLayout
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.avidmuxport.engine.Crop
import app.avidmuxport.engine.Effects
import app.avidmuxport.engine.Fade
import app.avidmuxport.engine.Fill
import app.avidmuxport.engine.Footage
import app.avidmuxport.engine.OutputPicture
import app.avidmuxport.engine.PictureSize
import app.avidmuxport.engine.Segment
import app.avidmuxport.engine.StillDecoder
import app.avidmuxport.engine.Timeline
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
        var sum = 0.0
        for (y in 0..<a.height) for (x in 0..<a.width) {
            val p = a.getPixel(x, y)
            val q = b.getPixel(x, y)
            for (shift in listOf(0, 8, 16)) {
                val d = (p shr shift and 0xFF) - (q shr shift and 0xFF)
                sum += d * d
            }
        }
        val mean = sum / (a.width * a.height * 3)
        return if (mean == 0.0) 99.0 else 10 * log10(255.0 * 255.0 / mean)
    }

    /** Plays [segments] from [from] for a while, pauses, and compares. Returns what it found, for the message. */
    private fun compare(name: String, video: VideoSource, file: File, segments: List<Segment>, size: PictureSize, from: Int = 0): String {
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
                override fun uriOf(source: Footage): Uri = Uri.fromFile(file)
                override fun onEnded() = Unit
                override fun onUnplayable(source: Footage) = Unit
                override fun onSoundProblem(problem: String?) = Unit
            })
            player.player.setVideoTextureView(view)
            player.show(timeline, video, null, output)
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
        val (best, still) = StillDecoder(video).use { decoder ->
            (frame - 2..frame + 2).filter { it in timeline.all }.map { f ->
                val source = timeline.sourceFrame(f, output)
                decoder.render(source.frame, finish = source.finish).let { psnr(played, it) to it }
            }.maxBy { it.first }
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
            listOf(
                compare("turned, mirrored and cropped", video, file, one(Effects(turn = 90, mirrored = true, crop = Crop(40, 100, 280, 400))), PictureSize(280, 400)),
                compare("cut to a square", video, file, one(Effects(fill = Fill.Cut)), PictureSize(360, 360)),
                compare("with borders", video, file, one(Effects()), PictureSize(400, 400)),
                compare("zoomed", video, file, one(Effects(zoom = Zoom(ZoomPart.middle(1.5), ZoomPart.middle(3.0), 0, 6_000_000))), PictureSize(640, 360)),
                compare("straightened", video, file, one(Effects(tilt = 300, crop = Crop(120, 80, 400, 200))), PictureSize(400, 200)),
                compare("fading to white", video, file, one(Effects(fadeOut = Fade(0, 6_000_000, Fade.WHITE))), PictureSize(640, 360)),
                // Two segments with their own effects, played from the middle of the first: the effects count from there.
                compare(
                    "two segments, from the middle", video, file,
                    listOf(Segment(video, 0..49, Effects(flipped = true)), Segment(video, 100..149, Effects(crop = Crop(0, 0, 320, 180)))),
                    PictureSize(640, 360), from = 30,
                ),
            )
        }
        File(app.getExternalFilesDir("results"), "playing_effects.txt").writeText(results.joinToString("\n", postfix = "\n"))
        assertTrue(failed.joinToString("; "), failed.isEmpty())
    }

    private val failed = mutableListOf<String>()

    private companion object {
        /** Clearly the same picture, put elsewhere or in other colors it would be far below. */
        const val MIN_DB = 25.0
    }
}
