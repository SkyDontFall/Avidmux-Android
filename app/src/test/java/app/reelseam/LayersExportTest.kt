// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.ParcelFileDescriptor
import app.reelseam.engine.*
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Layers and ducking through the whole app, but without screens of their own, which come later. */
class LayersExportTest : ScreenTest() {
    private fun saved(): ExportState.Saved {
        waitFor("saved") { model.exportState.value.let { it !is ExportState.Running && it != ExportState.Idle } }
        return model.exportState.value.also { assertTrue("$it", it is ExportState.Saved) } as ExportState.Saved
    }

    private fun <T> ExportState.Saved.opened(use: (VideoSource) -> T): T =
        screen.activity.contentResolver.openFileDescriptor(uri, "r")!!.use { VideoSource.open(it) }.use(use)

    private fun stored(clip: String) = screen.activity.contentResolver.openInputStream(host.clip(clip))!!.use { EffectFile.store(it, clip.substringAfterLast('/')) }

    private fun samples(edit: Edit, track: SoundTrack, count: Int) = SoundReader(edit, track).use { r -> ShortArray(count * r.channels).also { r.read(0, it, count) } }

    /** One of each kind over two videos: a moving part of a video, an image, a GIF and a text. */
    private fun layered(): Draft {
        val (bars, cam) = draft.timeline.segments.map { it.source }
        fun moving(from: Double, to: Double) = Moving(listOf(MovePoint(0, from, Easing.Both), MovePoint(1_500_000, to)))
        val video = Layer(
            LayerContent.Video(Segment(cam, 100..149)), 1_000_000,
            LayerStyle(Placing(moving(0.2, 0.8), moving(0.3, 0.6), Moving(0.5), moving(0.0, 30.0), Moving(80.0)), Box(0.1, 0.0, 0.8, 1.0), null, Mask(MaskShape.Circle, softness = 20), volumeDb = -6.0),
        )
        val image = Layer(LayerContent.Image(stored("images/png/img_001.png"), 600_000), 0, LayerStyle(Placing(Moving(0.8), Moving(0.8), Moving(0.3)), blend = Blend.Multiply))
        val gif = Layer(LayerContent.Animation(stored("golden/transparent.gif"), true, 2_000_000), 700_000, LayerStyle(Placing(Moving(0.2), Moving(0.8), Moving(0.3))))
        val text = Layer(LayerContent.Text("Layers", 3_000_000), 0)
        // Frames 40 to 49 show both videos below the layers.
        return Draft(Timeline.of(listOf(Segment(bars, 0..49), Segment(bars, 60..99)))).withTransition(1, Transition(TransitionKind.Crossfade, 400_000))!!
            .copy(layers = listOf(LayerTrack(listOf(video)), LayerTrack(listOf(image, gif)), LayerTrack(listOf(text)), LayerTrack(listOf(text.copy(startUs = 100)), hidden = true)), markers = Markers(10, 80))
    }

    /** For playing and for screens, the engine gives the picture of a layer alone. Laid over the frame, it is what the still picture shows. */
    @Test
    fun picturesOfLayers() {
        open("golden/bars.mp4")
        val main = state.main!!.source
        val timeline = Timeline.of(listOf(Segment(main, 0..49)))
        val canvas = PictureSize(640, 360)
        val text = LayerContent.Text("Layers", 2_000_000)
        val large = LayerPicture(text, canvas, 2.0).use { it.width to it.height }
        for (content in listOf(text, LayerContent.Image(stored("images/png/img_001.png"), 2_000_000), LayerContent.Animation(stored("golden/transparent.gif"), true, 2_000_000))) LayerPicture(content, canvas).use { p ->
            val name = content.javaClass.simpleName
            assertEquals("$name is an animation", content is LayerContent.Animation, p.lengthUs > 0)
            if (content is LayerContent.Animation) assertEquals("repeats", p.numberAt(300_000), p.numberAt(300_000 + p.lengthUs))
            if (content is LayerContent.Text) assertTrue("$large is twice ${p.width}", abs(large.first - 2 * p.width) < 12 && abs(large.second - 2 * p.height) < 12)
            val half = p.render(0, 0.5)
            assertEquals((p.width * 0.5).roundToInt() to (p.height * 0.5).roundToInt(), half.width to half.height)
            val draft = Draft(timeline, canvas = canvas, layers = listOf(LayerTrack(listOf(Layer(content)))))
            EditStills().use { stills ->
                val shown = stills.render(timeline.sourceFrame(0, draft.output(main), draft.layers), 4096)
                val drawn = stills.render(timeline.sourceFrame(0, draft.output(main)), 4096).copy(Bitmap.Config.ARGB_8888, true)
                val fit = if (content is LayerContent.Text) 1.0 else minOf(640.0 / p.width, 360.0 / p.height)
                val before = difference(shown, drawn)
                val (w, h) = (p.width * fit / 2).toFloat() to (p.height * fit / 2).toFloat()
                Canvas(drawn).drawBitmap(p.render(p.numberAt(0)), null, RectF(320 - w, 180 - h, 320 + w, 180 + h), Paint(Paint.FILTER_BITMAP_FLAG))
                val after = difference(shown, drawn)
                assertTrue("$name: $before without it, $after with it", after < 3 && after < before / 3)
            }
        }
    }

    @Test
    fun everythingShowsTheSameLayers() {
        open("golden/bars.mp4", "golden/cam_a.mp4")
        val main = state.main!!.source
        val edited = layered()
        val output = edited.output(main)!!
        val timeline = edited.timeline
        fun shown(frame: Int) = timeline.sourceFrame(frame, output, edited.layers)
        EditStills().use { stills ->
            val here = shown(40)
            val still = stills.render(here, 4096)
            val seen = (0 until 3).map { i -> stills.render(here.copy(layers = here.layers!!.copy(tracks = edited.layers.filterIndexed { k, _ -> k != i })), 4096) }
            assertTrue("each of them is seen: ${seen.map { difference(still, it) }}", seen.all { difference(still, it) > 0.1 })

            model.save(ExportJob.Pictures(listOf(here), 40, "one", PictureFormat.Png))
            val png = screen.activity.contentResolver.openInputStream(saved().uri)!!.use(BitmapFactory::decodeStream)
            assertTrue("PNG: ${difference(still, png)}", difference(still, png) < 1)

            val sheet = ContactSheet(1, 1, 640, times = false)
            val cell = sheet.Layout(output.size.aspect, 1)
            val cut = sheet.draw(timeline, 40..40, output.size.aspect, { true }, output, edited.layers).let { Bitmap.createBitmap(it, cell.left(0), cell.top(0), cell.cellWidth, cell.cellHeight) }
            val small = Bitmap.createScaledBitmap(still, cell.cellWidth, cell.cellHeight, true)
            assertTrue("contact sheet: ${difference(small, cut)}", difference(small, cut) < 4)

            val webp = Animation(AnimationType.WebP, output.size.width, output.size.height, quality = Animation.LOSSLESS)
            model.save(ExportJob.Moving(edited.exportSegments, webp, "moving", output, edited.exportLayers))
            val first = screen.activity.contentResolver.openInputStream(saved().uri)!!.use(BitmapFactory::decodeStream)
            assertTrue("WebP: ${difference(stills.render(shown(10), 4096), first)}", difference(stills.render(shown(10), 4096), first) < 1)

            // One that begins within the transition.
            val short = edited.copy(markers = Markers(45, 70))
            model.export(Edit(main, short.exportSegments, ExportMode.Reencode, startUs = short.exportStartUs, output = output, video = VideoSettings(VideoEncoder.X264, kbps = 20_000), layers = short.exportLayers), Container.Mp4, short)
            saved().opened { result ->
                assertEquals(25, result.index.count)
                StillDecoder(result).use { new -> for (n in listOf(0, 4, 5, 24)) difference(stills.render(shown(45 + n), 4096), new.render(n)).let { assertTrue("short, frame $n: $it", it < 3) } }
            }

            val edit = Edit(main, edited.exportSegments, ExportMode.Reencode, startUs = edited.exportStartUs, output = output, video = VideoSettings(VideoEncoder.X264, kbps = 20_000), layers = edited.exportLayers)
            assertEquals(emptyList<String>(), Exporter.reencodeWarnings(edit, Container.Mp4))
            model.export(edit, Container.Mp4, edited)
            saved().opened { result ->
                assertEquals(70, result.index.count)
                StillDecoder(result).use { new ->
                    for (n in listOf(0, 4, 5, 8, 14, 15, 30, 39, 40, 56, 57, 69)) {
                        val off = difference(stills.render(shown(10 + n), 4096), new.render(n))
                        assertTrue("frame $n: $off", off < 3)
                    }
                }
            }
            waitFor("done") { state.opening == null }
            model.compare(model.exportState.value as ExportState.Saved)
            waitFor("comparison") { state.comparison != null && state.opening == null }
            for (n in listOf(0, 30)) runBlocking { model.compared(state.comparison!!, n, false) }.let { assertTrue("compared frame $n", difference(it.original, it.new) < 4) }
            model.endComparison()
            screen.waitForIdle()

            // The still picture lets go of a video of a layer.
            stills.release(edited.layers.videos.single().source as VideoSource)
            assertTrue(difference(still, stills.render(here, 4096)) == 0.0)
        }
    }

    @Test
    fun theSoundOfALayerIsInTheMixAtItsTime() {
        open("golden/bars.mp4", "golden/cam_a.mp4")
        val main = state.main!!.source
        val edited = layered()
        val own = SoundTrack(SoundFrom.Videos(0), "eng", encoding = Encoding(SoundCodec.Pcm))
        val edit = Edit(main, edited.exportSegments, ExportMode.Reencode, tracks = listOf(own), startUs = edited.exportStartUs, output = edited.output(main), layers = edited.exportLayers)
        val plan = Exporter.planSound(edit, Container.Mkv).single()
        assertEquals("both", 2, plan.mixed.size)
        val count = 70 * 1920
        val mixed = samples(edit, own, count)
        val alone = samples(edit.copy(layers = null), own, count)
        val cam = edited.layers.videos.single()
        val layer = samples(Edit(cam.source as VideoSource, listOf(cam), ExportMode.Reencode), own, 50 * 1920)
        // It starts at 1 s of the edit, and the export begins at 0.4 s.
        val from = 2 * 28_800
        val gain = Math.pow(10.0, -6.0 / 20)
        val off = mixed.indices.maxOf { abs(mixed[it] - alone[it] - gain * (layer.getOrNull(it - from) ?: 0)) }
        assertTrue("at most $off off", off <= 2)
        assertTrue("there is something to hear", layer.maxOf { abs(it.toInt()) } > 500)
        model.export(edit, Container.Mkv, edited)
        saved().opened { result ->
            assertEquals(listOf("eng"), result.info.audio.map { it.language })
            val exported = samples(Edit(result, listOf(result.whole()), ExportMode.Reencode), SoundTrack(SoundFrom.Videos(0)), count)
            val wrong = mixed.indices.maxOf { abs(mixed[it] - exported[it]) }
            assertTrue("at most $wrong off in the file", wrong <= 1)
        }
        // A copy has no picture of a layer. That of a hidden one is no loss, and it is still heard.
        val hidden = edited.copy(layers = listOf(edited.layers[0].copy(hidden = true)))
        assertEquals(listOf("transitions"), hidden.mixes)
        assertArrayEquals(mixed, samples(edit.copy(output = null, layers = hidden.exportLayers), own, count))
    }

    @Test
    fun musicGetsQuieterWhileSomeoneSpeaks() {
        open("golden/bars.mp4")
        // Someone speaks from 1 to 2 s, and the music is one tone.
        val voice = wav("voice", 4.0) { t -> if (t < 1 || t >= 2) 0.0 else 0.2 * (0.55 + 0.45 * sin(2 * PI * 4 * t)) * (1..6).sumOf { sin(2 * PI * 140 * it * t) / it } }
        val music = wav("music", 4.0) { t -> 0.2 * sin(2 * PI * 880 * t) }
        val main = state.main!!.source
        SoundSource.open(voice).use { v ->
            SoundSource.open(music).use { m ->
                val pcm = Encoding(SoundCodec.Pcm)
                val tracks = listOf(SoundTrack(SoundFrom.Added(v), encoding = pcm, mixed = true), SoundTrack(SoundFrom.Added(m), mixed = true, ducking = Ducking(12, 200, 500)))
                val edit = Edit(main, listOf(main.whole()), ExportMode.Reencode, tracks = tracks)
                val count = 4 * 48_000
                val channels = 1
                val mix = samples(edit, tracks[1], count)
                val speech = samples(edit.copy(tracks = listOf(tracks[0].copy(mixed = false))), tracks[0].copy(mixed = false), count)
                /** How loud the music is around this time, in dB below what it is alone. */
                fun level(at: Double): Double {
                    val n = (at * 48_000).roundToInt() * channels
                    return 20 * Math.log10((n until n + 4800).maxOf { abs(mix[it] - speech[it]) } / (0.2 * 32768))
                }
                val levels = listOf(0.3, 1.4, 1.7, 3.0, 3.7).map(::level)
                for ((is_, want) in levels.zip(listOf(0.0, -12.0, -12.0, 0.0, 0.0))) assertEquals("$levels", want, is_, 0.3)
                // Its sounds are not open in the editor, so it cannot wait in the queue.
                model.save(ExportJob.Video(edit, Container.Mkv, "ducked"))
                saved().opened { result ->
                    val exported = samples(Edit(result, listOf(result.whole()), ExportMode.Reencode), SoundTrack(SoundFrom.Videos(0)), count)
                    val wrong = mix.indices.maxOf { abs(mix[it] - exported[it]) }
                    assertTrue("at most $wrong off in the file", wrong <= 1)
                }
            }
        }
    }

    private fun wav(name: String, seconds: Double, at: (Double) -> Double): ParcelFileDescriptor {
        val count = (seconds * 48_000).toInt()
        val bytes = ByteBuffer.allocate(44 + 2 * count).order(ByteOrder.LITTLE_ENDIAN)
        bytes.put("RIFF".toByteArray()).putInt(36 + 2 * count).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(48_000).putInt(96_000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(2 * count)
        repeat(count) { bytes.putShort((32767 * at(it / 48_000.0)).roundToInt().toShort()) }
        val file = File(host.documents, "$name.wav").apply { writeBytes(bytes.array()) }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }
}
