// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EffectsTest {
    private val a = FakeFootage("a", 100)
    private val b = FakeFootage("b", 30)
    private val info = a.info
    private val all = Effects(90, mirrored = true, flipped = true, Crop(10, 20, 100, 200), Fill.Cut, Fade(0, 500_000), Fade(1_000_000, 1_500_000, Fade.WHITE))

    /** Where the pixel x, y of the stored picture is seen, or null if it is cut off. As Stage in C++ does it: turn, change of sides, crop. */
    private fun Effects.placeOf(x: Int, y: Int): Pair<Int, Int>? {
        val (w, h) = info.seenSize.turned(turn)
        var (px, py) = when (turn) {
            90 -> 359 - y to x
            180 -> 639 - x to 359 - y
            270 -> y to 639 - x
            else -> x to y
        }
        if (mirrored) px = w - 1 - px
        if (flipped) py = h - 1 - py
        val c = crop ?: Crop(0, 0, w, h)
        return if (px - c.left in 0..<c.width && py - c.top in 0..<c.height) px - c.left to py - c.top else null
    }

    @Test
    fun turningTurnsWhatIsSeen() {
        val places = listOf(100 to 60, 101 to 60, 300 to 200, 0 to 0, 639 to 359)
        for (turn in 0..270 step 90) for (mirrored in listOf(false, true)) for (flipped in listOf(false, true)) for (cropped in listOf(false, true)) {
            val size = info.seenSize.turned(turn)
            val before = Effects(turn, mirrored, flipped, if (cropped) Crop(20, 40, size.width - 60, size.height - 90) else null)
            val (w, h) = before.sizeOf(info)
            for (right in listOf(true, false)) {
                val after = before.turnedBy(right, info)
                assertEquals(PictureSize(h, w), after.sizeOf(info))
                for ((x, y) in places) assertEquals("$before, right: $right", before.placeOf(x, y)?.let { (px, py) -> if (right) h - 1 - py to px else py to w - 1 - px }, after.placeOf(x, y))
                assertEquals(before, after.turnedBy(!right, info))
            }
            for (sideways in listOf(true, false)) {
                val after = before.swapped(sideways, info)
                for ((x, y) in places) assertEquals("$before, sideways: $sideways", before.placeOf(x, y)?.let { (px, py) -> if (sideways) w - 1 - px to py else px to h - 1 - py }, after.placeOf(x, y))
            }
        }
    }

    @Test
    fun theSizeThatIsSeen() {
        fun size(width: Int, height: Int, aspect: Double, rotation: Int = 0) = info.copy(width = width, height = height, pixelAspect = aspect, rotation = rotation).seenSize.toString()
        assertEquals("640×360", size(640, 360, 1.0))
        assertEquals("360×640", size(640, 360, 1.0, 90))
        assertEquals("a wide television picture", "1024×576", size(720, 576, 64.0 / 45))
        assertEquals("a narrow one", "720×540", size(720, 480, 8.0 / 9))
        assertEquals("576×1024", size(720, 576, 64.0 / 45, 270))
        assertEquals("an odd size", "640×360", size(641, 361, 1.0))
        assertEquals(PictureSize(100, 200), all.sizeOf(info))
        assertEquals(PictureSize(360, 640), all.copy(crop = null).sizeOf(info))
    }

    @Test
    fun effectsStayWithTheirFrames() {
        val turned = Effects(turn = 90)
        val draft = Draft(Timeline.of(listOf(a.whole(), b.whole())), frame = 50)
        assertNull("nothing changes the pictures", draft.output(a))
        // The marked part gets its own segment, and loses it again.
        val marked = draft.withEffects(20..29) { turned }
        assertEquals(listOf(0..19, 20..29, 30..99, 0..29), marked.timeline.segments.map { it.frames })
        assertEquals(listOf(false, true, false, false), marked.timeline.segments.map { it.effects == turned })
        assertEquals(draft.timeline, marked.withEffects(20..29) { Effects.NONE }.timeline)
        assertEquals("only one video", listOf(true, true, true, false), marked.withEffects(marked.timeline.all, a) { turned.copy(mirrored = true) }.timeline.run { listOf(5, 25, 95, 110).map { !segments[segmentAt(it)].effects.isNone } })
        // Every operation keeps them, and the size that was chosen.
        val sized = marked.copy(canvas = PictureSize(320, 180))
        assertEquals(PictureSize(320, 180), sized.output(a)!!.size)
        val cut = sized.mark(25..34).deleteMarked()!!
        assertEquals(listOf(turned, Effects.NONE), listOf(24, 25).map { cut.timeline.run { segments[segmentAt(it)].effects } })
        for (after in listOf(cut, sized.mark(25..34).keepMarked()!!, sized.goTo(0).insert(listOf(b.whole())), sized.append(listOf(b.whole())), sized.moveSegment(1)!!)) {
            assertEquals(sized.canvas, after.canvas)
            assertTrue("$after", after.timeline.segments.any { it.effects == turned && it.source == a })
        }
        // A frame looks the same wherever it is now.
        val moved = sized.goTo(25).moveSegment(1)!!
        assertEquals(sized.goTo(25).run { timeline.sourceFrame(frame, output(a)) }, moved.run { timeline.sourceFrame(frame, output(a)) })
    }

    @Test
    fun theSizeFollowsTheMainVideo() {
        val draft = Draft(Timeline.of(listOf(b.whole(), a.whole())))
        assertEquals(PictureSize(360, 640), draft.withEffects(draft.timeline.all, a) { Effects(turn = 270) }.output(a)!!.size)
        assertEquals("of the other video", PictureSize(640, 360), draft.withEffects(draft.timeline.all, b) { Effects(turn = 270) }.output(a)!!.size)
        assertEquals(PictureSize(100, 200), draft.withEffects(draft.timeline.all) { all }.output(a)!!.size)
        assertEquals(640.0 / 360, draft.timeline.sourceFrame(0).aspect, 0.0)
        assertEquals(0.5, draft.withEffects(draft.timeline.all) { all }.run { timeline.sourceFrame(0, output(a)) }.aspect, 0.0)
    }

    @Test
    fun undoKnowsEffects() {
        val start = History(Draft(Timeline.of(a)))
        val turned = start.edit(start.present.withEffects(0..99) { Effects(turn = 90) })
        assertTrue(turned.canUndo)
        val sized = turned.edit(turned.present.copy(canvas = PictureSize(320, 180)))
        assertEquals(2, sized.past.size)
        assertEquals(turned.present, sized.undo().present)
        assertEquals(sized.present, sized.undo().undo().redo().redo().present)
        assertEquals("the same again is no step", 2, sized.edit(sized.present.withEffects(0..99) { Effects(turn = 90) }).past.size)
    }

    @Test
    fun textForTheEngineAndProjects() {
        assertEquals("", Effects.NONE.toNative())
        assertEquals("turn 90\nmirror\nflip\ncrop 10 20 100 200\nfill 1\nfadein 0 500000 0\nfadeout 1000000 1500000 16777215", all.toNative())
        for (e in listOf(Effects.NONE, all, Effects(270, fill = Fill.Stretch), Effects(crop = Crop(0, 0, 16, 16)))) assertEquals(e, Effects.fromJson(JSONObject(e.toJson().toString())))
        assertEquals("{}", Effects.NONE.toJson().toString())
        assertEquals(listOf("turn", "mirror", "crop", "fit", "fade"), all.names)
        for (bad in listOf("""{"turn":45}""", """{"crop":{"left":1,"top":0,"width":16,"height":16}}""", """{"crop":{"left":0,"top":0,"width":8,"height":16}}""", """{"fadeIn":{"startUs":5,"endUs":5,"color":0}}"""))
            assertThrows(bad, IllegalArgumentException::class.java) { Effects.fromJson(JSONObject(bad)) }
    }
}
