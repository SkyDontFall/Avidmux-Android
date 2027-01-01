// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DraftTest {
    private val a = FakeFootage("a", 100)
    private val b = FakeFootage("b", 30)
    private val start = Draft(Timeline.of(a))

    private fun Draft.parts() = timeline.segments.map { "${it.source}${it.frames}" }

    @Test
    fun theFrameAtTheEndMarkerIsNotMarked() {
        for (order in listOf(
            start.goTo(4).markStart().goTo(6).markEnd(), start.goTo(6).markEnd().goTo(4).markStart(),
            start.goTo(6).markStart().goTo(4).markEnd(), start.goTo(4).markEnd().goTo(6).markStart(),
        )) {
            assertEquals(4..5, order.markers.frames)
            assertEquals(listOf("a4..5"), order.keepMarked()!!.parts())
            assertEquals(listOf("a0..3", "a6..99"), order.deleteMarked()!!.parts())
        }
    }

    @Test
    fun markersMove() {
        val m = Markers(10, 20)
        assertEquals(Markers(15, 20), m.withStart(15))
        assertEquals(Markers(5, 20), m.withStart(5))
        assertEquals(Markers(20, 20), m.withStart(20))
        assertEquals(Markers(10, 15), m.withEnd(15))
        assertEquals(Markers(10, 30), m.withEnd(30))
        assertEquals(Markers(10, 10), m.withEnd(10))
    }

    @Test
    fun markersSetInTheWrongOrderSwap() {
        assertEquals(Markers(20, 35), Markers(10, 20).withStart(35))
        assertEquals(Markers(3, 10), Markers(10, 20).withEnd(3))
    }

    @Test
    fun atTheLastFrameTheEndMarkerGoesToTheEnd() {
        assertEquals(20..99, start.goTo(20).markStart().goTo(99).markEnd().markers.frames)
        assertEquals("the last frame alone", 99..99, start.goTo(99).markStart().markEnd().markers.frames)
        assertTrue(start.goTo(50).markEnd().goTo(99).markEnd().allMarked)
    }

    @Test
    fun thePositionCanBeBehindTheLastFrame() {
        val end = start.goToEnd()
        assertEquals(99 to start.timeline.durationUs, end.frame to end.positionUs)
        assertEquals(start.timeline.startUs(99), start.goTo(99).positionUs)
        assertEquals(20..99, start.goTo(20).markStart().goToEnd().markEnd().markers.frames)
        val marked = end.markStart()
        assertEquals("the last frame alone, and the position is at the marker", 99..99 to start.timeline.startUs(99), marked.markers.frames to marked.positionUs)
        assertEquals(98 to start.timeline.startUs(98), end.goTo(98).run { frame to positionUs })
        assertTrue(end.goTo(99) == start.goTo(99))
    }

    @Test
    fun bothMarkersAtOnePlaceMarkNothing() {
        val d = start.goTo(30).markStart().markEnd()
        assertTrue(d.markers.isEmpty && !d.allMarked)
        assertEquals(emptyList<Segment>(), d.markedSegments)
        assertNull(d.deleteMarked())
        assertNull(d.keepMarked())
        assertEquals("exports then hold everything", start.timeline.segments, d.exportSegments)
        assertEquals(0L, d.exportStartUs)
        assertEquals("the markers still move along", Markers(60, 60), d.goTo(30).insert(listOf(b.whole())).markers)
        assertEquals(Markers(30, 30), d.goTo(31).insert(listOf(b.whole())).markers)
    }

    @Test
    fun deleteTheMarkedPart() {
        val d = start.mark(20..39).goTo(25).deleteMarked()!!
        assertEquals(listOf("a0..19", "a40..99"), d.parts())
        assertEquals(20, d.frame)
        assertTrue(d.allMarked)
        assertEquals("deleting the end", 19, start.mark(20..99).goTo(25).deleteMarked()!!.frame)
        assertNull("deleting everything", start.deleteMarked())
    }

    @Test
    fun deleteSeveralPartsAtOnce() {
        val named = start.goTo(5).withName("five").goTo(35).withName("gone").goTo(60).withName("sixty")
        val d = named.goTo(32).deleteAll(listOf(10..19, 20..20, IntRange.EMPTY, 30..39, 90..99))!!
        assertEquals(listOf("a0..9", "a21..29", "a40..89"), d.parts())
        assertEquals("the frame after the part it was in", 19, d.frame)
        assertEquals(listOf(NamedMarker(5, "five"), NamedMarker(39, "sixty")), d.named)
        assertTrue(d.allMarked)
        assertEquals("a frame that stays keeps what it shows", 9, named.goTo(9).deleteAll(listOf(10..19))!!.frame)
        assertEquals(50, named.goTo(60).deleteAll(listOf(10..19))!!.frame)
        assertNull("nothing", start.deleteAll(listOf(IntRange.EMPTY)))
        assertNull("everything", start.deleteAll(listOf(0..49, 50..99)))
        assertThrows(IllegalArgumentException::class.java) { start.deleteAll(listOf(30..39, 10..19)) }
        assertThrows(IllegalArgumentException::class.java) { start.deleteAll(listOf(90..100)) }
    }

    @Test
    fun theFramesWithinATime() {
        val t = start.timeline
        assertEquals(10..19, start.framesWithin(t.startUs(10)..<t.startUs(20)))
        assertEquals("only whole frames", 11..18, start.framesWithin(t.startUs(10) + 1..<t.startUs(20) - 1))
        assertEquals(IntRange.EMPTY.count(), start.framesWithin(t.startUs(10) + 1..<t.startUs(11) + 1).count())
        assertEquals(90..99, start.framesWithin(t.startUs(90)..<t.durationUs))
        assertTrue(start.framesWithin(LongRange.EMPTY).isEmpty())
    }

    @Test
    fun keepOnlyTheMarkedPart() {
        val d = start.mark(20..39).goTo(25).keepMarked()!!
        assertEquals(listOf("a20..39"), d.parts())
        assertEquals(5, d.frame)
        assertTrue(d.allMarked)
        assertEquals("frame outside", 19, start.mark(20..39).goTo(70).keepMarked()!!.frame)
    }

    @Test
    fun insertAndAppend() {
        val d = start.goTo(40).insert(listOf(b.whole()))
        assertEquals(listOf("a0..39", "b0..29", "a40..99"), d.parts())
        assertEquals(40, d.frame)
        assertTrue(d.allMarked)
        val end = start.goTo(40).append(listOf(b.whole(), b.whole()))
        assertEquals(listOf("a0..99", "b0..29", "b0..29"), end.parts())
        assertEquals(40, end.frame)
    }

    @Test
    fun markersKeepTheirFramesWhenSomethingIsInserted() {
        fun marks(at: Int) = start.mark(20..39).goTo(at).insert(listOf(b.whole())).markers.frames
        assertEquals("before", 50..69, marks(20))
        assertEquals("inside", 20..69, marks(21))
        assertEquals("after", 20..39, marks(40))
        assertEquals("at the end", 20..39, start.mark(20..39).append(listOf(b.whole())).markers.frames)
    }

    @Test
    fun cutAndPasteBackChangesNothing() {
        val marked = start.mark(20..39).goTo(25)
        val back = marked.deleteMarked()!!.insert(marked.markedSegments)
        assertEquals(start.timeline, back.timeline)
    }

    @Test
    fun reorderSegments() {
        val d = start.goTo(40).insert(listOf(b.whole())).goTo(45)
        val later = d.moveSegment(1)!!
        assertEquals("the two parts of a belong together again", listOf("a0..99", "b0..29"), later.parts())
        assertEquals(SourceFrame(b, 5), later.timeline.sourceFrame(later.frame))
        val earlier = d.moveSegment(-1)!!
        assertEquals(listOf("b0..29", "a0..99"), earlier.parts())
        assertEquals(5, earlier.frame)
        assertNull(earlier.moveSegment(-1))
        assertNull(start.moveSegment(1))
    }

    @Test
    fun segmentsGoToAnyPlace() {
        val d = start.goTo(40).insert(listOf(b.whole())).mark(3..5) // a0..39 b0..29 a40..99
        assertEquals("to the end", listOf("a0..99", "b0..29"), d.moveSegment(1, 130)!!.parts())
        assertEquals("to the start", listOf("a40..99", "a0..39", "b0..29"), d.moveSegment(2, 0)!!.parts())
        assertEquals("into one before it", listOf("a0..9", "b0..29", "a10..99"), d.moveSegment(1, 10)!!.parts())
        val into = d.goTo(41).withName("in b").moveSegment(1, 100)!!
        assertEquals("into one after it", listOf("a0..69", "b0..29", "a70..99"), into.parts())
        assertEquals(SourceFrame(b, 1), into.timeline.sourceFrame(into.frame))
        assertEquals("in b ${into.frame}", into.names().single())
        for (at in 40..70) assertNull("it is there already", d.moveSegment(1, at))
        assertNull(start.moveSegment(0, 0))
        assertNull(start.moveSegment(0, 100))
    }

    private val named = start.goTo(70).withName("late").goTo(10).withName("early").goTo(30).withName(" middle ")

    private fun Draft.names() = named.map { "${it.name} ${it.frame}" }

    @Test
    fun namedMarkers() {
        assertEquals("in the order of the frames", listOf("early 10", "middle 30", "late 70"), named.names())
        assertEquals("a frame has one name", listOf("early 10", "other 30", "late 70"), named.goTo(30).withName("other").names())
        assertEquals(listOf("early 10", "x 30", "late 70"), named.renamed(named.named[1], "x").names())
        assertEquals(listOf("early 10", "late 70"), named.withoutName(named.named[1]).names())
        assertThrows(IllegalArgumentException::class.java) { named.withName("  ") }
    }

    @Test
    fun namedMarkersStayWithTheirFrames() {
        val part = named.mark(20..39)
        assertEquals("deleted frames take theirs along", listOf("early 10", "late 50"), part.deleteMarked()!!.names())
        assertEquals(listOf("middle 10"), part.keepMarked()!!.names())
        assertEquals("inserted before", listOf("early 10", "middle 60", "late 100"), named.goTo(30).insert(listOf(b.whole())).names())
        assertEquals("inserted after", listOf("early 10", "middle 30", "late 100"), named.goTo(31).insert(listOf(b.whole())).names())
        assertEquals("appended", named.names(), named.append(listOf(b.whole())).names())
        assertEquals("sound", named.names(), named.copy(sound = emptyList()).names())
    }

    /** Whatever is moved, each name must still be at the source frame it was given to. */
    @Test
    fun namedMarkersMoveWithTheirSegment() {
        val cut = start.goTo(40).insert(listOf(b.whole())).goTo(80).insert(listOf(b.whole())) // a0..39 b a40..49 b a50..99
        val all = (0..cut.timeline.lastFrame step 7).fold(cut) { d, frame -> d.goTo(frame).withName("$frame") }
        for (segment in all.timeline.segments.indices) for (places in -4..4) {
            val d = all.goTo(all.timeline.framesOf(segment).first + 3)
            val moved = d.moveSegment(places) ?: continue
            assertEquals(all.named.size, moved.named.size)
            assertEquals(moved.named.sortedBy { it.frame }, moved.named)
            for (marker in moved.named)
                assertEquals("$segment by $places", all.timeline.sourceFrame(marker.name.toInt()), moved.timeline.sourceFrame(marker.frame))
            assertEquals(d.timeline.sourceFrame(d.frame), moved.timeline.sourceFrame(moved.frame))
        }
    }

    @Test
    fun namedMarkersAreUndoSteps() {
        val h = History(start).edit(start.goTo(10).withName("one"))
        assertTrue(h.canUndo && !h.present.sameEdit(start))
        assertEquals(emptyList<NamedMarker>(), h.undo().present.named)
        assertEquals("one", h.undo().redo().present.named.single().name)
    }

    @Test
    fun undoAndRedo() {
        val one = start.mark(20..39).deleteMarked()!!
        val two = one.append(listOf(b.whole()))
        var h = History(start).look(start.mark(20..39)).edit(one).edit(two)
        assertTrue(h.canUndo && !h.canRedo)
        h = h.undo()
        assertSame(one, h.present)
        h = h.undo()
        assertEquals("the markers come back too", 20..39, h.present.markers.frames)
        assertFalse(h.canUndo)
        assertSame(h, h.undo())
        h = h.redo().redo()
        assertSame(two, h.present)
        assertSame(h, h.redo())
        assertFalse("a new edit ends redo", h.undo().edit(start).canRedo)
    }

    @Test
    fun lookingAroundIsNotAnUndoStep() {
        val h = History(start).look(start.goTo(10).markStart()).edit(start.goTo(50))
        assertFalse(h.canUndo)
        assertEquals(50, h.present.frame)
    }

    @Test
    fun splittingMakesTwoSegmentsThatExportAsOne() {
        val whole = Draft(Timeline.of(a))
        assertFalse("a segment starts there", whole.canSplit)
        assertEquals(null, whole.split())
        assertEquals(null, whole.goToEnd().split())
        val two = whole.goTo(40).split()!!
        assertEquals(listOf(0..39, 40..99), two.timeline.segments.map { it.frames })
        assertEquals(whole.timeline.frameCount to 40, two.timeline.frameCount to two.frame)
        assertFalse("already split there", two.canSplit)
        assertFalse("something to undo", two.sameEdit(whole))
        assertEquals("a copy has no cut there", listOf(Segment(a, 0..99)), two.exportSegments)

        val colored = two.withEffects(40..99) { Effects(sharpen = 50) }
        assertEquals(2, colored.exportSegments.size)
        assertEquals("it stays split without the effect", two.timeline, colored.withEffects(40..99) { Effects.NONE }.timeline)
        assertEquals("more splits", listOf(0..39, 40..69, 70..99), two.goTo(70).split()!!.timeline.segments.map { it.frames })
        assertEquals("the first one follows nothing", listOf(Segment(a, 40..99)), two.mark(0..39).run { copy(timeline = timeline.without(0..39)!!, frame = 0, markers = Markers(0, 60)) }.timeline.segments)
    }

    @Test
    fun theSegmentAtTheCurrentFrameCanBeDeleted() {
        assertNull("only one", start.deleteSegment())
        val three = start.goTo(40).split()!!.goTo(70).split()!!
        for ((frame, left) in listOf(0 to listOf("a40..69", "a70..99"), 39 to listOf("a40..69", "a70..99"), 40 to listOf("a0..39", "a70..99"), 70 to listOf("a0..39", "a40..69")))
            assertEquals("at $frame", left, three.goTo(frame).deleteSegment()!!.parts())
        assertNull("the markers say what is meant", three.mark(0..9).deleteSegment())
        assertEquals("a split after marking the first part", listOf("a0..39"), start.goTo(40).markEnd().split()!!.deleteSegment()!!.parts())
    }

    @Test
    fun undoKeepsItsVideosOpen() {
        val h = History(start).edit(start.append(listOf(b.whole())))
        assertEquals(setOf<Footage>(a, b), h.sources)
        assertEquals(setOf<Footage>(a, b), h.undo().sources)
        assertEquals(setOf<Footage>(a), h.undo().edit(start.mark(0..9).keepMarked()!!).sources)
    }
}
