// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.avidmuxport.engine.Container
import app.avidmuxport.engine.Draft
import app.avidmuxport.engine.Edit
import app.avidmuxport.engine.EditStills
import app.avidmuxport.engine.Encoding
import app.avidmuxport.engine.ExportMode
import app.avidmuxport.engine.Exporter
import app.avidmuxport.engine.Level
import app.avidmuxport.engine.Markers
import app.avidmuxport.engine.Segment
import app.avidmuxport.engine.SoundCodec
import app.avidmuxport.engine.SoundFrom
import app.avidmuxport.engine.SoundReader
import app.avidmuxport.engine.SoundTrack
import app.avidmuxport.engine.StillDecoder
import app.avidmuxport.engine.Timeline
import app.avidmuxport.engine.Transition
import app.avidmuxport.engine.TransitionKind
import app.avidmuxport.engine.VideoEncoder
import app.avidmuxport.engine.VideoSettings
import app.avidmuxport.engine.VideoSource
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Transitions and mixed sound through the whole app, but without screens of their own, which come later. */
class TransitionExportTest : ScreenTest() {
    private fun saved(): ExportState.Saved {
        waitFor("saved") { model.exportState.value.let { it !is ExportState.Running && it != ExportState.Idle } }
        return model.exportState.value.also { assertTrue("$it", it is ExportState.Saved) } as ExportState.Saved
    }

    @Test
    fun everythingShowsTheSameFramesOfATransition() {
        open("golden/bars.mp4", "golden/cam_a.mp4")
        val (bars, cam) = draft.timeline.segments.map { it.source }
        val main = state.main!!.source
        for (kind in listOf(TransitionKind.Crossfade, TransitionKind.Zoom)) {
            // Frames 40 to 49 show both. The marked part begins in the middle of them.
            val edited = Draft(Timeline.of(listOf(Segment(bars, 0..49), Segment(cam, 50..99)))).withTransition(1, Transition(kind, 400_000))!!.copy(markers = Markers(45, 80))
            val output = edited.output(main)!!
            val timeline = edited.timeline
            EditStills().use { stills ->
                val here = timeline.sourceFrame(47, output)
                val still = stills.render(here, 4096)
                assertTrue("both are seen", listOf(here.copy(mix = null), here.mix!!.other).all { difference(still, stills.render(it, 4096)) > 5 })

                model.save(ExportJob.Pictures(listOf(here), 47, "one", PictureFormat.Png))
                val png = screen.activity.contentResolver.openInputStream(saved().uri)!!.use(BitmapFactory::decodeStream)
                assertTrue("PNG: ${difference(still, png)}", difference(still, png) < 1)

                val sheet = ContactSheet(1, 1, 640, times = false)
                val cell = sheet.Layout(output.size.aspect, 1)
                val cut = sheet.draw(timeline, 47..47, output.size.aspect, { true }, output).let { Bitmap.createBitmap(it, cell.left(0), cell.top(0), cell.cellWidth, cell.cellHeight) }
                val small = Bitmap.createScaledBitmap(still, cell.cellWidth, cell.cellHeight, true)
                assertTrue("contact sheet: ${difference(small, cut)}", difference(small, cut) < 4)

                model.export(
                    Edit(main, edited.exportSegments, ExportMode.Reencode, startUs = edited.exportStartUs, output = output, video = VideoSettings(VideoEncoder.X264, kbps = 20_000)),
                    Container.Mp4,
                )
                val export = saved()
                screen.activity.contentResolver.openFileDescriptor(export.uri, "r")!!.use { VideoSource.open(it) }.use { result ->
                    assertEquals(35, result.index.count)
                    assertEquals(1_400_000.0, result.index.durationUs.toDouble(), 1000.0)
                    StillDecoder(result).use { new ->
                        for (n in listOf(0, 1, 4, 5, 6, 34)) {
                            val off = difference(stills.render(timeline.sourceFrame(45 + n, output), 4096), new.render(n))
                            assertTrue("$kind, frame $n: $off", off < 4)
                        }
                    }
                }
                screen.onNodeWithText("Compare").performClick()
                waitFor("comparison") { state.comparison != null && state.opening == null }
                for (n in listOf(0, 2, 10)) runBlocking { model.compared(state.comparison!!, n, false) }.let { assertTrue("compared frame $n", difference(it.original, it.new) < 4) }
                model.endComparison()
                screen.waitForIdle()
            }
        }
    }

    @Test
    fun aLoudMixIsTurnedDownAndSaysSo() {
        open("golden/bars.mp4")
        val own = SoundTrack(SoundFrom.Videos(0), "eng", mixed = true)
        val tracks = listOf(own.copy(level = Level.Normalized()), SoundTrack(SoundFrom.Videos(0)), own.copy(level = Level.Gain(20.0), language = "deu"))
        val edit = Edit(state.main!!.source, draft.exportSegments, ExportMode.Copy, tracks = tracks)
        val plan = Exporter.planSound(edit, Container.Mkv)
        assertEquals("the mix is where its first track was", listOf(2, 0), plan.map { it.mixed.size })
        assertEquals(listOf("It is mixed from several tracks.", null), plan.map { it.reason })
        assertEquals("the same alone", plan[0].mixed, Exporter.planSoundFile(edit, 2).first.mixed)
        model.export(edit, Container.Mkv)
        val export = saved()
        assertTrue("${export.note}", Regex("Track 1 had changed and was measured again.*\nThe mixed sound was turned down by up to .*dB, so that it does not clip\\.").matches(export.note!!))
        screen.activity.contentResolver.openFileDescriptor(export.uri, "r")!!.use { VideoSource.open(it) }.use { result ->
            assertEquals("the second one has no language", listOf("eng", ""), result.info.audio.map { it.language })
            val loudest = Exporter.measure(Edit(result, listOf(Segment(result, 0..99)), ExportMode.Reencode), SoundTrack(SoundFrom.Videos(0))).db!!
            assertEquals("AAC changes it a little", -1.0, loudest, 0.7)
        }
    }

    /** What is heard for a mixed track is what the export of the mix has, whichever of its tracks is chosen. */
    @Test
    fun playingAMixGivesTheSamplesOfTheExport() {
        open("golden/bars.mp4")
        val own = SoundTrack(SoundFrom.Videos(0), "eng", mixed = true, encoding = Encoding(SoundCodec.Pcm))
        val tracks = listOf(own.copy(level = Level.Gain(12.0)), SoundTrack(SoundFrom.Videos(0)), own.copy(level = Level.Gain(20.0), shiftMs = 50))
        model.changeSound { tracks }
        assertEquals(listOf(tracks[0], tracks[2]), state.heardTracks)
        model.hear(1)
        assertEquals("not mixed, so alone", listOf(tracks[1]), state.heardTracks)
        val edit = Edit(state.main!!.source, draft.exportSegments, ExportMode.Reencode, tracks = tracks)
        fun samples(edit: Edit, track: SoundTrack) = SoundReader(edit, track).use { r -> ShortArray(COUNT * r.channels).also { r.read(0, it, COUNT) } }
        val played = samples(edit, tracks[2])
        assertArrayEquals(played, samples(edit, tracks[0]))
        assertFalse("more than one track is heard", played.contentEquals(samples(edit.copy(tracks = listOf(tracks[0].copy(mixed = false))), tracks[0].copy(mixed = false))))
        model.export(edit, Container.Mkv)
        screen.activity.contentResolver.openFileDescriptor(saved().uri, "r")!!.use { VideoSource.open(it) }.use { result ->
            val exported = samples(Edit(result, listOf(Segment(result, 0..99)), ExportMode.Reencode), SoundTrack(SoundFrom.Videos(0)))
            val off = played.indices.maxOf { abs(played[it] - exported[it]) }
            assertTrue("at most $off off", off <= 1)
        }
    }

    private companion object {
        const val COUNT = 96_000
    }
}
