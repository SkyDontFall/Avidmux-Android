// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Layers with the libraries of the phone. What each sample has to be is tested on the desktop, by layer_test and LayersExportTest. */
class LayersPhoneTest {
    private fun stored(name: String) = Clips.file("golden/$name").inputStream().use { EffectFile.store(it, name) }

    /** The files that only FFmpeg on the phone's side can read wrongly, a text and a part of a video: still pictures and the export are the same. */
    @Test
    fun animationsAreReadAndExported() {
        TextFont.from(InstrumentationRegistry.getInstrumentation().targetContext)
        Clips.open("golden/bars.mp4").use { bars ->
            val webp = File.createTempFile("moving", ".webp", EffectFile.folder.apply { mkdirs() })
            ParcelFileDescriptor.open(webp, ParcelFileDescriptor.MODE_READ_WRITE).use { Animation(AnimationType.WebP, 160, 90, quality = Animation.LOSSLESS).write(listOf(Segment(bars, 0..24)), it) }
            val files = listOf(stored("transparent.gif"), stored("transparent.apng"), webp.inputStream().use { EffectFile.store(it, "moving.webp") })
            val main = listOf(Segment(bars, 0..49))
            for (file in files) {
                val layers = listOf(
                    LayerTrack(listOf(Layer(LayerContent.Animation(file, true, 2_000_000), 0, LayerStyle(Placing(Moving(0.7), Moving(0.4), Moving(0.5)))))),
                    LayerTrack(listOf(Layer(LayerContent.Video(Segment(bars, 50..74, motion = Motion(silent = true))), 500_000, LayerStyle(Placing(Moving(0.2), Moving(0.2), Moving(0.3)))))),
                    LayerTrack(listOf(Layer(LayerContent.Text("Text", 2_000_000), 0))),
                )
                val draft = Draft(Timeline.of(main), layers = layers)
                val output = draft.output(bars)!!
                EditStills().use { stills ->
                    val shown = List(50) { stills.render(draft.timeline.sourceFrame(it, output, layers), 640) }
                    val without = stills.render(draft.timeline.sourceFrame(20, output, layers.drop(1)), 640)
                    assertTrue("${file.label} is seen", difference(shown[20], without) > 0.2)
                    val edit = Edit(bars, main, ExportMode.Reencode, output = output, video = VideoSettings(VideoEncoder.X264, kbps = 20_000), layers = draft.exportLayers)
                    Clips.export(edit, Container.Mp4).use { result ->
                        assertEquals(50, result.index.count)
                        StillDecoder(result).use { new -> for (n in listOf(0, 12, 13, 20, 37, 38, 49)) difference(shown[n], new.render(n, 640)).let { assertTrue("${file.label}, frame $n: $it", it < 3) } }
                    }
                }
            }
        }
    }

    /** Prints how long an export takes without layers, with three of usual sizes, and with one that covers and blends all of the picture. */
    @Test
    fun speedOfAnExport() {
        TextFont.from(InstrumentationRegistry.getInstrumentation().targetContext)
        Clips.open("size_1920x1080.mp4").use { video ->
            val part = 0..minOf(119, video.index.lastFrame)
            val length = video.index.endUs(part.last)
            fun text() = Layer(LayerContent.Text("Layers", length), 0, LayerStyle(Placing(Moving(listOf(MovePoint(0, 0.2), MovePoint(length, 0.8))), Moving(listOf(MovePoint(0, 0.8), MovePoint(length, 0.8))))))
            fun video(style: LayerStyle) = Layer(LayerContent.Video(Segment(video, part)), 0, style)
            val small = LayerStyle(Placing(Moving(0.75), Moving(0.25), Moving(0.4)), mask = Mask(MaskShape.Circle, softness = 20))
            val image = Layer(LayerContent.Animation(stored("transparent.gif"), true, length), 0, LayerStyle(Placing(Moving(0.2), Moving(0.2), Moving(0.3))))
            val cases = mapOf(
                "without" to emptyList(), "video, GIF and text" to listOf(video(small), image, text()), "all of the picture, key and blend" to listOf(video(LayerStyle(key = KeyColor(), blend = Blend.Screen))),
            )
            for ((name, layers) in cases) {
                val draft = Draft(Timeline.of(listOf(Segment(video, part))), canvas = PictureSize(1920, 1080), layers = layers.map { LayerTrack(listOf(it)) })
                val edit = Edit(video, draft.exportSegments, ExportMode.Reencode, tracks = emptyList(), output = draft.output(video), video = VideoSettings(VideoEncoder.X264, effort = Effort.Fast), layers = draft.exportLayers)
                val start = System.nanoTime()
                Clips.export(edit, Container.Mp4).use { assertEquals(part.count(), it.index.count) }
                println("$name: ${((System.nanoTime() - start) / 1e6 / part.count()).toInt()} ms for each frame")
            }
        }
    }

    private fun difference(a: Bitmap, b: Bitmap): Double {
        var sum = 0L
        for (y in 0 until 360 step 7) for (x in 0 until 640 step 7) {
            val (p, q) = a.getPixel(x, y) to b.getPixel(x, y)
            for (shift in listOf(0, 8, 16)) sum += abs((p shr shift and 255) - (q shr shift and 255))
        }
        return sum / (52.0 * 92 * 3)
    }
}
