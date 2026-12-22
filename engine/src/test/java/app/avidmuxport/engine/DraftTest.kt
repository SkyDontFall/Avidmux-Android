// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DraftTest {
    private val a = FakeFootage("a", 100)
    private val b = FakeFootage("b", 30)
    private val start = Draft(Timeline.of(a))

    private fun Draft.parts() = timeline.segments.map { "${it.source}${it.frames}" }

    @Test
    fun markersMove() {
        assertEquals(15..20, (10..20).withStart(15))
        assertEquals(5..20, (10..20).withStart(5))
        assertEquals(20..20, (10..20).withStart(20))
        assertEquals(10..15, (10..20).withEnd(15))
        assertEquals(10..30, (10..20).withEnd(30))
        assertEquals(10..10, (10..20).withEnd(10))
    }

    @Test
    fun markersSetInTheWrongOrderSwap() {
        assertEquals(20..35, (10..20).withStart(35))
        assertEquals(3..10, (10..20).withEnd(3))
        assertEquals(20..35, start.copy(marked = 10..20).goTo(35).markStart().marked)
        assertEquals(3..10, start.copy(marked = 10..20).goTo(3).markEnd().marked)
    }

    @Test
    fun deleteTheMarkedPart() {
        val d = start.copy(marked = 20..39, frame = 25).deleteMarked()!!
        assertEquals(listOf("a0..19", "a40..99"), d.parts())
        assertEquals(20, d.frame)
        assertTrue(d.allMarked)
        assertEquals("deleting the end", 19, start.copy(marked = 20..99, frame = 25).deleteMarked()!!.frame)
        assertNull("deleting everything", start.deleteMarked())
    }

    @Test
    fun keepOnlyTheMarkedPart() {
        val d = start.copy(marked = 20..39, frame = 25).keepMarked()
        assertEquals(listOf("a20..39"), d.parts())
        assertEquals(5, d.frame)
        assertTrue(d.allMarked)
        assertEquals("frame outside", 19, start.copy(marked = 20..39, frame = 70).keepMarked().frame)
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
        fun marks(at: Int) = start.copy(marked = 20..39).goTo(at).insert(listOf(b.whole())).marked
        assertEquals("before", 50..69, marks(20))
        assertEquals("inside", 20..69, marks(21))
        assertEquals("after", 20..39, marks(40))
        assertEquals("at the end", 20..39, start.copy(marked = 20..39).append(listOf(b.whole())).marked)
    }

    @Test
    fun cutAndPasteBackChangesNothing() {
        val marked = start.copy(marked = 20..39, frame = 25)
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
    fun undoAndRedo() {
        val one = start.copy(marked = 20..39).deleteMarked()!!
        val two = one.append(listOf(b.whole()))
        var h = History(start).look(start.copy(marked = 20..39)).edit(one).edit(two)
        assertTrue(h.canUndo && !h.canRedo)
        h = h.undo()
        assertSame(one, h.present)
        h = h.undo()
        assertEquals("the markers come back too", 20..39, h.present.marked)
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
    fun undoKeepsItsVideosOpen() {
        val h = History(start).edit(start.append(listOf(b.whole())))
        assertEquals(setOf<Footage>(a, b), h.sources)
        assertEquals(setOf<Footage>(a, b), h.undo().sources)
        assertEquals(setOf<Footage>(a), h.undo().edit(start.copy(marked = 0..9).keepMarked()).sources)
    }
}
