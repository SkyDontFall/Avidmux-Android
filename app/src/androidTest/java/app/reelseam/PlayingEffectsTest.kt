// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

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
import app.reelseam.engine.Blend
import app.reelseam.engine.Box
import app.reelseam.engine.Crop
import app.reelseam.engine.Easing
import app.reelseam.engine.EditStills
import app.reelseam.engine.EffectFile
import app.reelseam.engine.Effects
import app.reelseam.engine.Fade
import app.reelseam.engine.Fill
import app.reelseam.engine.Footage
import app.reelseam.engine.FrameRate
import app.reelseam.engine.ImageFiles
import app.reelseam.engine.KeyColor
import app.reelseam.engine.KeyMatrix
import app.reelseam.engine.Layer
import app.reelseam.engine.LayerContent
import app.reelseam.engine.LayerStyle
import app.reelseam.engine.LayerTrack
import app.reelseam.engine.LayersAt
import app.reelseam.engine.Mask
import app.reelseam.engine.MaskShape
import app.reelseam.engine.Motion
import app.reelseam.engine.MovePoint
import app.reelseam.engine.Moving
import app.reelseam.engine.OutputPicture
import app.reelseam.engine.PictureSize
import app.reelseam.engine.Placing
import app.reelseam.engine.Segment
import app.reelseam.engine.TextFont
import app.reelseam.engine.Timeline
import app.reelseam.engine.Transition
import app.reelseam.engine.TransitionKind
import app.reelseam.engine.VideoSource
import app.reelseam.engine.Zoom
import app.reelseam.engine.ZoomPart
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

    /**
     * Plays [segments] from [from] for a while, pauses, and compares. Returns what it found, for the message.
     * The picture has to be clearly less like the one with any of [others] in place of [layers].
     */
    private fun compare(name: String, video: VideoSource, segments: List<Segment>, size: PictureSize, from: Int = 0, layers: List<Layer> = emptyList(), others: List<Layer> = emptyList(), uriOf: (Footage) -> Uri): String {
        val tracks = layers.map { LayerTrack(listOf(it)) }
        var next = 0.0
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
                override fun onNotShown(what: String) { failed += "$name: no $what" }
            })
            player.player.setVideoTextureView(view)
            player.show(timeline, video, emptyList(), output, tracks)
            player.playFrom(from)
        }
        Thread.sleep(1500)
        scenario.onActivity { player.pause() }
        Thread.sleep(500)
        var shown: Bitmap? = null
        var frame = 0
        var position = 0L
        scenario.onActivity {
            shown = view.getBitmap(size.width, size.height)
            frame = player.frame()
            position = player.player.currentPosition * 1000
            player.release()
        }
        val played = shown!!
        val (best, still) = EditStills().use { stills ->
            if (timeline.frameCount == 1 && layers.isNotEmpty()) {
                // Layers go on over a frame that stays. The picture on the screen may be some steps older than the place where the player stopped.
                (-6..2).map { step -> position + step * 33_333L }.map { us ->
                    stills.render(timeline.sourceFrame(0, output, tracks).copy(layers = LayersAt(tracks, us)), 4096).let { psnr(played, it) to it }
                }
            } else {
                fun near(tracks: List<LayerTrack>) = (frame - 2..frame + 2).filter { it in timeline.all }.map { f -> stills.render(timeline.sourceFrame(f, output, tracks), 4096).let { psnr(played, it) to it } }
                next = others.flatMap { near(listOf(LayerTrack(listOf(it)))) }.maxOfOrNull { it.first } ?: 0.0
                near(tracks)
            }
        }.maxBy { it.first }
        // For a person who wants to see why.
        val folder = app.getExternalFilesDir("results")
        for ((suffix, picture) in listOf("played" to played, "still" to still))
            File(folder, "${name.replace(' ', '_').replace(",", "")}_$suffix.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val also = if (others.isEmpty()) "" else ", %.1f dB for the others".format(next)
        return "%s: %.1f dB near frame %d$also".format(name, best, frame).also(::println).also { if (best <= MIN_DB || best < next + 3) failed += it }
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
                compare(kind.label, one, listOf(Segment(one, 0..99, Effects(mirrored = true)), Segment(two, 20..149, transition = into(kind))), PictureSize(640, 360), 25, uriOf = uris::getValue)
            } + compare("after a transition", one, listOf(Segment(one, 0..49), Segment(two, 20..149, Effects(fill = Fill.Cut), transition = into(TransitionKind.Crossfade, 500_000))), PictureSize(640, 360), 37, uriOf = uris::getValue) +
                compare("photos", images, listOf(Segment(images, 0..0, motion = Motion(holdUs = 4_000_000)), Segment(images, 1..1, Effects(zoom = Zoom(ZoomPart.ALL, ZoomPart.middle(2.0), 1_000_000, 2_000_000)), Motion(holdUs = 4_000_000), into(TransitionKind.Crossfade))),
                    PictureSize(640, 480), 1, uriOf = uris::getValue)
        } } }
        photos.forEach { it.delete() }
        File(app.getExternalFilesDir("results"), "playing_transitions.txt").writeText(results.joinToString("\n", postfix = "\n"))
        assertTrue(failed.joinToString("; "), failed.isEmpty())
    }

    /** One layer over a video, with each thing that can be done to it, and each kind of layer. */
    @Test
    fun playingShowsLayers() {
        TextFont.from(app)
        val names = listOf("h264_bf.mp4", "rot90.mp4", "green.mp4")
        val results = open(clip(names[0])).use { main -> open(clip(names[1])).use { turned -> open(clip(names[2])).use { green ->
            val uris = listOf(main, turned, green).zip(names.map { Uri.fromFile(clip(it)) }).toMap<Footage, Uri>()
            val gif = clip("transparent.gif").inputStream().use { EffectFile.store(it, "transparent.gif") }
            val long = 6_000_000L
            fun video(source: VideoSource, effects: Effects = Effects()) = LayerContent.Video(Segment(source, 0..source.index.lastFrame, effects))
            val stays = Moving(0.6)
            // What is moving is slow: the picture on the screen may be a frame beside the one that is compared.
            fun slowly(from: Double, to: Double) = Moving(listOf(MovePoint(0, from, Easing.Both), MovePoint(long, to)))
            fun one(name: String, content: LayerContent, style: LayerStyle, segment: Segment = Segment(main, 0..main.index.lastFrame)) =
                compare("layer, $name", main, listOf(segment), PictureSize(640, 360), 0, listOf(Layer(content, 0, style)), uriOf = uris::getValue)
            listOf(
                one("moving and turning", video(green), LayerStyle(Placing(slowly(0.3, 0.7), slowly(0.4, 0.6), stays, slowly(0.0, 60.0), Moving(70.0)))),
                one("turned by its file, with effects", video(turned, Effects(mirrored = true, turn = 90)), LayerStyle(Placing(scale = stays), Box(0.1, 0.2, 0.7, 0.6))),
                one("key", video(green), LayerStyle(Placing(scale = stays), key = KeyColor())),
                one("circle", video(green), LayerStyle(Placing(scale = stays), mask = Mask(MaskShape.Circle, softness = 30))),
                one("rectangle", video(green), LayerStyle(Placing(turn = Moving(20.0)), mask = Mask(MaskShape.Rectangle, Box(0.2, 0.1, 0.5, 0.6), 0))),
                one("vignette", video(green), LayerStyle(Placing(scale = stays), mask = Mask(MaskShape.Vignette, softness = 50))),
                one("GIF", LayerContent.Animation(gif, true, long), LayerStyle(Placing(Moving(0.3), Moving(0.7), Moving(0.5)))),
                one("text", LayerContent.Text("Layers", long, 150, 0xFFCC00), LayerStyle(Placing(slowly(0.4, 0.6), slowly(0.5, 0.5)))),
                one("over a frame that stays", video(green), LayerStyle(Placing(slowly(0.4, 0.6), slowly(0.5, 0.5), stays)), Segment(main, 40..40, motion = Motion(holdUs = long))),
            ) + Blend.entries.drop(1).map { one(it.label, video(green), LayerStyle(Placing(scale = Moving(0.8)), blend = it)) }
        } } }
        File(app.getExternalFilesDir("results"), "playing_layers.txt").writeText(results.joinToString("\n", postfix = "\n"))
        assertTrue(failed.joinToString("; "), failed.isEmpty())
    }

    /** The key measures distances with the chosen matrix. In these two colors, each matrix leaves clearly another part of the layer: about 78, 15 and 59 percent. */
    @Test
    fun playingShowsTheKeyOfEachMatrix() {
        val picture = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(0, 191, 64)) }
        val stored = File(app.cacheDir, "key.png").run {
            outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
            inputStream().use { EffectFile.store(it, name) }.also { delete() }
        }
        val file = clip("h264_bf.mp4")
        val results = open(file).use { main ->
            val layers = KeyMatrix.entries.map { Layer(LayerContent.Image(stored, 6_000_000), 0, LayerStyle(key = KeyColor(0x404040, 80, 24, it))) }
            layers.map { layer ->
                compare("key, ${layer.style.key!!.matrix!!.label}", main, listOf(Segment(main, 0..main.index.lastFrame)), PictureSize(640, 360), 0, listOf(layer), layers - layer) { Uri.fromFile(file) }
            }
        }
        File(app.getExternalFilesDir("results"), "playing_keys.txt").writeText(results.joinToString("\n", postfix = "\n"))
        assertTrue(failed.joinToString("; "), failed.isEmpty())
    }

    private val failed = mutableListOf<String>()

    private companion object {
        /** Clearly the same picture, put elsewhere or in other colors it would be far below. */
        const val MIN_DB = 25.0
    }
}
