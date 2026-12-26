// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.avidmuxport.engine.Channels
import app.avidmuxport.engine.Edit
import app.avidmuxport.engine.ExportMode
import app.avidmuxport.engine.Level
import app.avidmuxport.engine.Markers
import app.avidmuxport.engine.SoundReader
import app.avidmuxport.engine.changed
import java.io.File
import java.nio.file.Files
import kotlin.math.abs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The waveform, the small pictures, and dragging on the timeline. */
class TimelineArtTest : ScreenTest() {
    private val wave get() = model.art.wave.value
    private val timeline get() = screen.onNodeWithContentDescription("Position")

    /** Waits until the whole waveform of the edit as it is now is there. */
    private fun waitForWave(): Wave {
        screen.waitForIdle()
        waitFor("waveform") {
            wave?.run { window.timeline == draft.timeline && window.track == state.heardTrack && shownPeaks().none { it.second.isNaN() } } == true
        }
        return wave!!
    }

    /** The start of each column of the edited video and how loud it is. */
    private fun Wave.shownPeaks(): List<Pair<Long, Float>> =
        peaks.mapIndexed { i, peak -> (window.first + i) * window.columnUs to peak }.filter { it.first in 0..<window.timeline.durationUs }

    /** The same from the samples that playing and exports have. */
    private fun exportedPeaks(columnUs: Long): List<Float> {
        val track = state.heardTrack!!
        val edit = Edit(state.main!!.source, draft.timeline.segments, ExportMode.Reencode, tracks = listOf(track))
        return SoundReader(edit, track).use { reader ->
            val per = (reader.rate * columnUs / 1_000_000).toInt()
            assertEquals("whole samples", columnUs * reader.rate, per * 1_000_000L)
            val samples = ShortArray(per * reader.channels)
            (0..<(edit.durationUs + columnUs - 1) / columnUs).map { n ->
                reader.read(n * per, samples, per)
                samples.maxOf { abs(it.toInt()) } / 32768f
            }
        }
    }

    /** Each column may also know the 5 ms before and after it. */
    private fun assertLikeTheExport(what: String) {
        val shown = waitForWave().shownPeaks()
        val exported = exportedPeaks(wave!!.window.columnUs)
        assertEquals(what, exported.size, shown.size)
        for ((i, peak) in shown.map { it.second }.withIndex()) {
            val near = exported.subList((i - 1).coerceAtLeast(0), (i + 2).coerceAtMost(exported.size))
            assertTrue("$what: column $i shows $peak, exported are $near", peak <= near.max() + 0.02f && peak >= exported[i] - 0.02f)
        }
        assertTrue("$what: there is something to see", shown.maxOf { it.second } > 0.1f && shown.minOf { it.second } < 0.02f)
    }

    /** A beep starts each second, so a loud column has to be there and a silent one before it. */
    private fun assertBeepsAt(vararg seconds: Double) {
        val shown = waitForWave().shownPeaks()
        val starts = shown.zipWithNext().filter { (a, b) -> a.second < 0.05f && b.second > 0.1f }.map { it.second.first / 1e6 }
        val all = if (shown[0].second > 0.1f) listOf(0.0) + starts else starts
        assertEquals("$all", seconds.size, all.size)
        for ((a, b) in seconds.toList().zip(all)) assertEquals("$all", a, b, 0.04)
    }

    @Test
    fun theWaveformShowsWhatExportsHave() {
        open("h264_bf.mp4")
        assertLikeTheExport("as it is")
        assertBeepsAt(0.0, 1.0, 2.0, 3.0, 4.0, 5.0)
        picture("timeline")
        mark(20..69); model.deleteMarked() // 0.8 s to 2.8 s
        assertBeepsAt(0.0, 1.0, 2.0, 3.0)
        assertLikeTheExport("after a cut")
        picture("timeline_cut")
        model.changeSound { it.changed(0) { t -> t.copy(shiftMs = 300) } }
        assertBeepsAt(0.3, 1.3, 2.3, 3.3)
        assertLikeTheExport("later")
        model.changeSound { it.changed(0) { t -> t.copy(shiftMs = -400, level = Level.Gain(-12.0)) } }
        assertLikeTheExport("earlier and quieter")
        val quiet = wave!!.shownPeaks().maxOf { it.second }
        model.changeSound { it.changed(0) { t -> t.copy(level = Level.Gain(20.0)) } }
        assertLikeTheExport("louder, and cut off")
        assertEquals("cut off at full scale", 1f, wave!!.shownPeaks().maxOf { it.second })
        assertTrue("$quiet", quiet < 0.3f)
        model.changeSound { it.changed(0) { t -> t.copy(level = Level.None, channels = Channels.Map(listOf(null, null))) } }
        assertEquals("nothing but silence", 0f, waitForWave().shownPeaks().maxOf { it.second })
    }

    @Test
    fun addedSoundIsShownWhereItIsHeard() {
        open("noaudio.mp4")
        screen.waitForIdle()
        assertNull("no sound, no waveform", state.heardTrack)
        model.addSounds(listOf(host.clip("sounds/beep.mp3")))
        waitFor("added") { state.opening == null && state.soundTracks.size == 1 }
        assertLikeTheExport("added file")
        mark(30..89); model.deleteMarked()
        assertLikeTheExport("it goes on across the cut")
        press("Undo"); press("Undo")
        assertNull(state.heardTrack)
        open("h264_bf.ts")
        assertLikeTheExport("a file whose clock does not start at 0")
        model.append(listOf(host.clip("noaudio.mp4")))
        waitFor("added") { state.opening == null && draft.timeline.segments.size == 2 }
        assertLikeTheExport("a silent video after it")
    }

    private val cached get() = File(screen.activity.cacheDir, "timeline").listFiles().orEmpty().associate { it.name to it.lastModified() }

    /** Waits until nothing more is made. */
    private fun settle() {
        var before = -1
        waitFor("nothing new") {
            Thread.sleep(300)
            val now = cached.size
            (now == before).also { before = now }
        }
    }

    @Test
    fun smallPicturesComeFromKeyframesAndAreKept() {
        open("h264_bf.mp4")
        val source = state.main!!.source
        waitFor("pictures") { model.art.pictures.value.size >= 5 }
        waitForWave()
        val shown = model.art.pictures.value
        for ((frame, picture) in shown) {
            assertTrue("${frame.frame}", frame.source == source && source.index.isKeyframe(frame.frame))
            assertEquals(192 to 108, picture.width to picture.height)
        }
        settle()
        val files = cached
        assertEquals("pictures and one block of sound", shown.size + 1, files.size)
        assertTrue("$files", files.keys.none { "h264" in it || "bf" == it })
        assertTrue(files.keys.all { it.matches(Regex("[0-9a-f]{32}")) })

        // The same video opened again needs nothing new.
        model.reset()
        open("noaudio.mp4")
        waitFor("other pictures") { model.art.pictures.value.keys.any { it.source == state.main!!.source } }
        assertTrue("pictures of closed videos go", model.art.pictures.value.keys.none { it.source == source })
        settle()
        val more = cached.keys
        open("h264_bf.mp4")
        waitFor("pictures again") { model.art.pictures.value.keys.count { it.source == state.main!!.source } >= shown.size }
        waitForWave()
        settle()
        assertEquals(more, cached.keys)

        press("More"); choose("Small pictures")
        press("More"); choose("Waveform")
        val low = timeline.fetchSemanticsNode().size.height
        assertFalse(SettingsStore(screen.activity).settings.value.run { smallPictures || waveform })
        press("More"); choose("Small pictures")
        assertTrue(timeline.fetchSemanticsNode().size.height > low)
    }

    @Test
    fun smallPicturesStayAtTheirPlace() {
        open("h264_bf.mp4")
        val whole = slots(draft.timeline, 0.0, 6e6, 5e5)
        assertEquals(0L to 6_000_000L, whole.first().startUs to whole.last().endUs)
        whole.zipWithNext().forEach { (a, b) -> assertEquals(a.endUs, b.startUs) }
        assertEquals("moving the view changes none", whole.filter { it.endUs > 1.7e6 && it.startUs < 4e6 }, slots(draft.timeline, 1.7e6, 3.99e6, 5e5))
        mark(10..29); model.deleteMarked()
        val cut = slots(draft.timeline, 0.0, 5.2e6, 5e5)
        assertEquals("a cut only takes some away", whole.filter { it.startUs >= 2e6 }.map { it.picture }, cut.filter { it.startUs >= 1.2e6 }.map { it.picture })
        assertTrue("a new one begins at the cut", cut.any { it.startUs == 400_000L })
    }

    @Test
    fun zoomedInEveryFrameIsShown() {
        open("h264_bf.mp4")
        val source = state.main!!.source
        val key = source.index.keyframeAfter(40)!!
        model.mark(Markers(key - 3, key)); model.keepMarked()
        screen.waitForIdle()
        // Without a keyframe, and one is right behind it. As wide as the screen, and much smaller.
        for (perHeight in listOf(20e3, 1e4)) {
            val shown = slots(draft.timeline, 0.0, 120e3, perHeight)
            assertEquals(listOf(key - 3, key - 2, key - 1), shown.map { it.picture.frame }.distinct())
            for (slot in shown) assertEquals(slot.picture.frame - key + 3, draft.timeline.frameAt((slot.startUs + slot.endUs) / 2))
            assertEquals("whole frames", setOf(0L, 40_000L, 80_000L), shown.map { it.startUs }.filter { it % 40_000 == 0L }.toSet())
            assertEquals(0L to 120_000L, shown.first().startUs to shown.last().endUs)
            shown.zipWithNext().forEach { (a, b) -> assertEquals(a.endUs, b.startUs) }
        }
        assertEquals("only frames of the edit", setOf(key - 2), slots(draft.timeline, 0.0, 120e3, 1e6).map { it.picture.frame }.toSet())
        waitFor("the pictures") { (key - 3..<key).all { frame -> model.art.pictures.value.keys.any { it.frame == frame } } }
        picture("every_frame")
    }

    @Test
    fun theFingerReachesTheEnd() {
        open("h264_bf.mp4")
        model.mark(Markers(0, 4)); model.keepMarked()
        fun touch(us: Long) { timeline.performTouchInput { down(Offset(x(us), 20.dp.toPx())); up() }; screen.waitForIdle() }
        touch(160_000)
        assertEquals(3 to 160_000L, draft.frame to draft.positionUs)
        waitFor("time") { screen.onAllNodes(androidx.compose.ui.test.hasText("00:00.160 / 00:00.160")).fetchSemanticsNodes().isNotEmpty() }
        touch(130_000)
        assertEquals(3 to 120_000L, draft.frame to draft.positionUs)
        touch(90_000)
        assertEquals(2 to 80_000L, draft.frame to draft.positionUs)
    }

    @Test
    fun whatWasNotUsedForTheLongestTimeGoesFirst() {
        val folder = Files.createTempDirectory("art").toFile()
        val cache = ArtCache(folder, limit = 1000)
        for (i in 1..4) cache.write("$i", ByteArray(250) { i.toByte() })
        assertArrayEquals(ByteArray(250) { 1 }, cache.read("1"))
        cache.write("5", ByteArray(250))
        assertEquals(setOf("1", "3", "4", "5"), folder.list()!!.toSet())
        cache.write("6", ByteArray(600))
        assertEquals(setOf("5", "6"), folder.list()!!.toSet())
        assertTrue(cache.bytes <= 1000 && cache.bytes == folder.listFiles()!!.sumOf { it.length() })
        File(folder, "6").delete()
        assertNull("Android may delete them", cache.read("6"))
        File(folder, "5").setLastModified(5_000); File(folder, "new").writeText("half")
        cache.write("7", ByteArray(300))
        val again = ArtCache(folder, limit = 700)
        assertFalse(File(folder, "new").exists())
        again.write("8", ByteArray(300))
        assertEquals("the order is known after a restart", setOf("7", "8"), folder.list()!!.toSet())
        assertNotNull(again.read("7"))
        folder.deleteRecursively()
    }

    // Dragging

    /** Where a time is on the timeline while all of it is visible. */
    private fun TouchInjectionScope.x(us: Long): Float {
        val inset = 16.dp.toPx()
        return inset + us.toFloat() / draft.timeline.durationUs * (width - 2 * inset)
    }

    private fun drag(fromUs: Long, besideDp: Int, toUs: Long, lift: Boolean = true) {
        timeline.performTouchInput {
            down(Offset(x(fromUs) + besideDp.dp.toPx(), height - 10.dp.toPx()))
            val end = x(toUs) + besideDp.dp.toPx()
            val start = x(fromUs) + besideDp.dp.toPx()
            for (i in 1..20) moveTo(Offset(start + (end - start) * i / 20, height - 10.dp.toPx()))
            if (lift) up()
        }
        screen.waitForIdle()
    }

    @Test
    fun markersCanBeDragged() {
        open("h264_bf.mp4")
        model.goTo(75)
        drag(0, -7, 1_600_000)
        assertEquals(Markers(40, 150), draft.markers)
        assertEquals("the position stays", 75, draft.frame)
        drag(6_000_000, 7, 4_800_000)
        assertEquals(Markers(40, 120), draft.markers)
        picture("dragged_markers")
        drag(4_800_000, 7, 3_040_000)
        assertEquals("snaps to the position", Markers(40, 75), draft.markers)
        drag(1_600_000, -7, 4_000_000)
        assertEquals("beyond the other one", Markers(75, 100), draft.markers)
        model.goTo(20); model.nameFrame("here"); model.goTo(140)
        drag(3_000_000, -7, 840_000)
        assertEquals("snaps to a named marker", Markers(20, 100), draft.markers)
        press("More"); choose("Snap while dragging")
        drag(800_000, -7, 3_040_000)
        drag(3_040_000, -7, 840_000)
        assertEquals("not anymore", Markers(21, 100), draft.markers)
        assertFalse("markers are no undo step", state.history!!.past.size > 1)
        // Only touching a grip goes there, as it does elsewhere.
        timeline.performTouchInput { down(Offset(x(4_000_000) + 7.dp.toPx(), height - 10.dp.toPx())); up() }
        screen.waitForIdle()
        assertTrue("${draft.frame}", draft.frame in 100..103)
        assertEquals(Markers(21, 100), draft.markers)
        // The upper part of the timeline never moves a marker.
        timeline.performTouchInput { down(Offset(x(4_000_000), 20.dp.toPx())); moveTo(Offset(x(2_000_000), 20.dp.toPx())); up() }
        screen.waitForIdle()
        assertEquals(Markers(21, 100) to 50, draft.markers to draft.frame)
    }

    /** Holds the finger still at this time until the segment is picked up, moves it, and lifts it if [lift] says so. */
    private fun dragSegment(fromUs: Long, toUs: Long, lift: Boolean = true) {
        timeline.performTouchInput { down(Offset(x(fromUs), 20.dp.toPx())) }
        screen.mainClock.advanceTimeBy(1_000)
        timeline.performTouchInput {
            for (i in 1..20) moveTo(Offset(x(fromUs) + (x(toUs) - x(fromUs)) * i / 20, 20.dp.toPx()))
            if (lift) up()
        }
        screen.waitForIdle()
    }

    @Test
    fun segmentsCanBeDragged() {
        open("h264_bf.mp4", "insert.mp4")
        val second = draft.timeline.startUsOf(1)
        val end = draft.timeline.durationUs
        val (bf, insert) = parts()
        model.goTo(10)
        dragSegment(second + 500_000, second - 1_000_000, lift = false)
        val hint = "Segment 2 goes into segment 1, at "
        assertTrue(screen.onNodeWithText(hint, substring = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)!!.first().text.startsWith(hint))
        assertEquals("the position stays", 10, draft.frame)
        picture("dragged_segment")
        timeline.performTouchInput { moveTo(Offset(x(50_000), 20.dp.toPx())); up() }
        screen.waitForIdle()
        assertEquals("snaps to the start", listOf(insert, bf), parts())
        assertEquals("the position stays with its frame", 0 to 10, draft.timeline.sourceFrame(draft.frame).run { if (source == draft.timeline.segments[1].source) 0 to frame else 1 to frame })
        press("Undo")
        assertEquals(listOf(bf, insert), parts())
        dragSegment(1_000_000, end - 60_000)
        assertEquals("to the end", listOf(insert, bf), parts())
        press("Undo")
        dragSegment(1_000_000, 2_000_000)
        assertEquals("dropped on itself", listOf(bf, insert), parts())
        assertFalse(state.history!!.canUndo && state.history!!.future.isEmpty())
        dragSegment(second + 500_000, 2_000_000)
        assertEquals("into another segment", 3, parts().size)
        press("Undo")
        // A finger that moves at once goes along the timeline, as always.
        timeline.performTouchInput { down(Offset(x(1_000_000), 20.dp.toPx())); moveTo(Offset(x(3_000_000), 20.dp.toPx())); up() }
        screen.waitForIdle()
        assertEquals(listOf(bf, insert), parts())
        assertTrue("${draft.frame}", draft.frame in 74..76)
    }

    @Test
    fun placesNearATarget() {
        open("h264_bf.mp4")
        val t = draft.timeline
        assertEquals(Place(10, true), t.placeAt(430_000.0, listOf(0, 10, 150), 50_000.0))
        assertEquals("the nearer edge of the frame", Place(12, false), t.placeAt(470_000.0, listOf(0, 10, 150), 50_000.0))
        assertEquals(Place(11, false), t.placeAt(459_000.0, emptyList(), 50_000.0))
        assertEquals("after the last frame", Place(150, false), t.placeAt(5_999_000.0, emptyList(), 0.0))
        model.goTo(33); model.nameFrame("x"); model.goTo(7)
        assertEquals(setOf(0, 7, 33, 150), draft.snapTargets())
    }
}
