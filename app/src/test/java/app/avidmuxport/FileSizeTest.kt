// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.os.ParcelFileDescriptor
import app.avidmuxport.engine.Container
import app.avidmuxport.engine.Edit
import app.avidmuxport.engine.Effort
import app.avidmuxport.engine.EngineException
import app.avidmuxport.engine.ExportMode
import app.avidmuxport.engine.Exporter
import app.avidmuxport.engine.Segment
import app.avidmuxport.engine.Sound
import app.avidmuxport.engine.VideoEncoder
import app.avidmuxport.engine.VideoSettings
import app.avidmuxport.engine.VideoSource
import app.avidmuxport.engine.planSize
import app.avidmuxport.engine.whole
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Files that must not get larger than the user wants. x264 at its fastest stands in for the phone's encoder. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [HostParcelFileDescriptor::class])
class FileSizeTest {
    @get:Rule(order = 0) val host = HostEngine()
    @get:Rule(order = 1) val folder = TemporaryFolder()

    private fun <T> read(file: File, use: (VideoSource) -> T): T =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { VideoSource.open(it) }.use(use)

    /** Exports and says how large the file is and how many tries it took. */
    private fun export(edit: Edit, container: Container, frames: Int? = edit.segments.sumOf { it.frames.count() }): Pair<Long, Int> {
        val file = folder.newFile()
        val notes = folder.newFolder()
        var tries = 1
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE).use {
            Exporter.export(edit, container, it, null, notes) { n -> assertEquals(++tries, n) }
        }
        if (frames != null) read(file) { assertEquals(frames, it.index.count) }
        return file.length() to tries
    }

    private fun Edit.atMost(bytes: Long, encoder: VideoEncoder = VideoEncoder.PhoneH264, side: Int = 0) =
        copy(video = VideoSettings(encoder, effort = Effort.Fast, side = side, fileSize = bytes))

    private val problems = mutableListOf<String>()
    private fun check(what: String, edit: Edit, container: Container, least: Double) {
        val wanted = edit.video.fileSize!!
        val (size, tries) = export(edit, container)
        println("$what: $size of $wanted bytes, %.1f %%, $tries tries".format(100.0 * size / wanted))
        if (size > wanted || size < wanted * least) problems += "$what: $size of $wanted"
    }

    @Test
    fun inEveryFileType() = read(File(clips, "h264_bf.mp4")) { source ->
        val edit = Edit(source, listOf(source.whole()), ExportMode.Reencode, Sound.Original)
        for (c in Container.entries.filter { Exporter.encodeProblem(it) == null && !it.isRaw }) for (size in listOf(400_000L, 1_500_000L))
            check("${c.label}, $size", edit.atMost(size), c, 0.8)
        // It says no times, so this engine does not open it.
        val (raw, _) = export(edit.atMost(500_000), Container.RawH264, null)
        assertTrue("raw: $raw", raw in 400_000..500_000)
        assertEquals(emptyList<String>(), problems)
    }

    @Test
    fun withEveryEncoder() = read(File(clips, "h264_bf.mp4")) { source ->
        val edit = Edit(source, listOf(Segment(source, 10..129)), ExportMode.Reencode, Sound.Converted)
        for (e in listOf(VideoEncoder.Auto, VideoEncoder.X264, VideoEncoder.X265, VideoEncoder.SvtAv1, VideoEncoder.Vpx)) for (size in listOf(300_000L, 900_000L))
            check("$e, $size", edit.atMost(size, e), Container.Mp4, 0.8)
        assertEquals(emptyList<String>(), problems)
    }

    /** Copied sound of which the file does not say how large it is, sound without loss, and several tracks. */
    @Test
    fun whateverTheSoundTakes() {
        for (name in listOf("sounds/surround.mkv", "two_audio.mp4", "vfr.mkv")) read(File(clips, name)) { source ->
            val edit = Edit(source, listOf(source.whole()), ExportMode.Reencode, Sound.Original)
            check(name, edit.atMost(3_000_000), Container.Mkv, 0.7)
        }
        assertEquals(emptyList<String>(), problems)
    }

    @Test
    fun soundThatLeavesNoRoomIsSaidBefore() = read(File(clips, "sounds/surround.mkv")) { source ->
        val edit = Edit(source, listOf(source.whole()), ExportMode.Reencode, Sound.Original).atMost(100_000)
        val plan = Exporter.planSize(edit, Container.Mkv)!!
        assertFalse("$plan", plan.isPossible)
        val said = assertThrows(EngineException::class.java) { export(edit, Container.Mkv, null) }.message!!
        assertTrue(said, "so there is no room for the picture in a file of 0.1 MB" in said)
    }

    /** At this size, no encoder gets a large picture that small. */
    @Test
    fun whatCannotBeMetIsNotSaved() = read(File(clips, "encoders/moving.mp4")) { source ->
        val edit = Edit(source, listOf(Segment(source, 0..59)), ExportMode.Reencode, tracks = emptyList()).atMost(100_000)
        val plan = Exporter.planSize(edit, Container.Mp4)!!
        assertTrue("$plan", plan.isPossible && !plan.looksGood)
        assertNotNull("$plan", plan.betterSide)
        val said = assertThrows(EngineException::class.java) { export(edit, Container.Mp4, null) }.message!!
        assertTrue(said, "Nothing was saved." in said && "0.1 MB you chose" in said)
        val (size, _) = export(edit.atMost(100_000, side = plan.betterSide!!), Container.Mp4)
        assertTrue("$size", size <= 100_000)
    }
}
