// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EffectsTest {
    private val a = FakeFootage("a", 100)
    private val b = FakeFootage("b", 30)
    private val info = a.info
    private val all = Effects(90, mirrored = true, flipped = true, Crop(10, 20, 100, 200), Fill.Cut, Fade(0, 500_000), Fade(1_000_000, 1_500_000, Fade.WHITE, sound = false))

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

    /** A hidden area stays on what it hides: where the picture is turned, it is turned with it, as turnedArea() in C++ does it. */
    @Test
    fun hiddenAreasTurnWithThePicture() {
        val area = Area(0.1, 0.2, 0.3, 0.25, Hiding.Fill)
        // The middle of the area, in shares of the stored picture, is seen there after the effects.
        val middle = 0.25 to 0.325
        for (turn in 0..270 step 90) for (mirrored in listOf(false, true)) for (flipped in listOf(false, true)) {
            val e = Effects(turn, mirrored, flipped)
            val t = area.turned(e)
            var (x, y) = when (turn) {
                90 -> 1 - middle.second to middle.first
                180 -> 1 - middle.first to 1 - middle.second
                270 -> middle.second to 1 - middle.first
                else -> middle
            }
            if (mirrored) x = 1 - x
            if (flipped) y = 1 - y
            assertEquals("$e", x, t.left + t.width / 2, 1e-9)
            assertEquals("$e", y, t.top + t.height / 2, 1e-9)
            assertEquals(area.how, t.how)
            val back = t.unturned(e)
            for ((a, b) in listOf(area.left to back.left, area.top to back.top, area.width to back.width, area.height to back.height)) assertEquals("$e", a, b, 1e-9)
        }
    }

    @Test
    fun partFReachesTheEngine() {
        val lut = EffectFile("0123456789abcdef0123456789abcdef.cube", "Warm film.cube")
        val logo = EffectFile("fedcba9876543210fedcba9876543210.png", "logo.png")
        val e = Effects(
            grade = Grade(10, -20, 30, -40, lut), denoise = 25, sharpen = 50, hidden = listOf(Area(0.1, 0.2, 0.3, 0.4, Hiding.Pixelate)),
            pictures = listOf(Overlay(logo, 2.0, 0.5, 0.25, 0.2, 80, Span(1_000_000, null))),
            drawings = listOf(Drawing(Figure.Free, listOf(Point(0.1, 0.2), Point(0.3, 0.4), Point(0.5, 0.25)), 0xE53935, 16, Span(null, 2_000_000))),
        )
        assertEquals(
            listOf(
                "denoise 25", "sharpen 50", "look 10 -20 30 -40", "lut ${lut.file.path}", "hide 1 -1 -1 0.1 0.2 0.3 0.4",
                "picture 80 1000000 -1 0.5 0.25 0.2 ${logo.file.path}", "draw 4 ${0xE53935} 16 -1 2000000 0.1 0.2 0.3 0.4 0.5 0.25",
            ),
            e.toNative().lines(),
        )
        assertEquals(listOf("denoise", "hidden areas", "colors", "LUT", "sharpen", "pictures on top", "drawings"), e.names)
        assertEquals(e, Effects.fromJson(e.toJson()))
        assertEquals("not more than this", 1, Effects(grade = Grade(lut = lut)).names.size)
        assertThrows(IllegalArgumentException::class.java) { EffectFile("../../secret.cube", "x") }
        assertThrows(IllegalArgumentException::class.java) { Area(0.9, 0.0, 0.2, 0.5) }
        assertThrows(IllegalArgumentException::class.java) { Drawing(Figure.Line, listOf(Point(0.0, 0.0), Point(1.0, 1.0), Point(0.5, 0.5))) }
        assertThrows(IllegalArgumentException::class.java) { Span(2, 1) }
        assertEquals(0.2 * 1920 / 1080 / 2.0, e.pictures[0].heightIn(PictureSize(1920, 1080)), 1e-12)
    }

    @Test
    fun textAndSubtitlesReachTheEngine() {
        val srt = EffectFile("0123456789abcdef0123456789abcdef.srt", "film.srt")
        val e = Effects(
            titles = listOf(Title("Line one\\\r\nC:\\x", 0.25, 0.75, 1, 90, 0xFDD835, TitleEdge.Box, Span(500_000, null)), Title("Hi")),
            subtitles = Burn(file = srt, size = 150),
        )
        assertEquals(
            listOf("text 1 0.25 0.75 90 ${0xFDD835} 2 500000 -1 Line one\\\\\\nC:\\\\x", "text 2 0.5 0.9 60 ${Fade.WHITE} 1 -1 -1 Hi", "subtitlefile 150 ${srt.file.path}"),
            e.toNative().lines(),
        )
        assertEquals("subtitles 100 2", Effects(subtitles = Burn(track = 2)).toNative())
        assertEquals(listOf("text", "subtitles in the picture"), e.names)
        assertEquals(e, Effects.fromJson(e.toJson()))
        val track = Effects(subtitles = Burn(track = 1, size = 50))
        assertEquals(track, Effects.fromJson(track.toJson()))
        assertThrows(IllegalArgumentException::class.java) { Title(" ") }
        assertThrows(IllegalArgumentException::class.java) { Title("x", align = 0) }
        assertThrows(IllegalArgumentException::class.java) { Burn() }
        assertThrows(IllegalArgumentException::class.java) { Burn(track = 0, file = srt) }
        assertThrows(IllegalArgumentException::class.java) { Burn(track = 0, size = 10) }
    }

    /** An area that follows something (F7) stands where its last step says, as Area::at() in C++, and moves with its whole path. */
    @Test
    fun areaThatFollows() {
        val path = listOf(PathStep(0, 0.5, 0.5), PathStep(40_000, 0.6, 0.45), PathStep(80_000, 0.95, 0.5))
        val area = Area(0.4, 0.4, 0.2, 0.2, Hiding.Pixelate, path)
        assertEquals(Area(0.4, 0.4, 0.2, 0.2, Hiding.Pixelate), area.at(-5))
        assertEquals(Area(0.4, 0.4, 0.2, 0.2, Hiding.Pixelate), area.at(39_999))
        assertEquals(0.5, area.at(40_000).left, 1e-9)
        assertEquals(0.35, area.at(40_000).top, 1e-9)
        // Near the edge it stays in the picture.
        assertEquals(0.8, area.at(1_000_000).left, 1e-9)
        // Put 0.1 further right at 40 ms: all steps move.
        val moved = area.placed(40_000, Area(0.6, 0.35, 0.2, 0.2))
        assertEquals(listOf(0.6, 0.7, 1.05), moved.path.map { Math.round(it.x * 100) / 100.0 })
        assertEquals(Hiding.Pixelate, moved.how)
        assertEquals(Area(0.1, 0.1, 0.3, 0.3), Area(0.1, 0.1, 0.3, 0.3).placed(5, Area(0.1, 0.1, 0.3, 0.3)))
        val e = Effects(hidden = listOf(Area(0.1, 0.1, 0.1, 0.1), area))
        assertEquals(
            listOf("hide 0 -1 -1 0.1 0.1 0.1 0.1", "hide 1 -1 -1 0.4 0.4 0.2 0.2", "path 1 0 0.5 0.5 40000 0.6 0.45 80000 0.95 0.5"),
            e.toNative().lines(),
        )
        assertEquals(e, Effects.fromJson(e.toJson()))
        assertThrows(IllegalArgumentException::class.java) { Area(0.4, 0.4, 0.2, 0.2, path = path.reversed()) }
        assertThrows(IllegalArgumentException::class.java) { Area(0.4, 0.4, 0.2, 0.2, path = listOf(PathStep(0, 2.5, 0.5))) }
    }

    /** G1: the effects of one segment go to another, all or chosen ones, with their times moved to it. */
    @Test
    fun effectsAreCopied() {
        val a = FakeFootage("a", 100)
        val b = FakeFootage("b", 100)
        val lut = EffectFile("0123456789abcdef0123456789abcdef.cube", "warm.cube")
        val from = Segment(
            a, 25..74,
            Effects(
                turn = 90, crop = Crop(0, 0, 200, 200), sharpen = 30, grade = Grade(10, 0, 0, 0, lut),
                fadeIn = Fade(1_000_000, 1_400_000), fadeOut = Fade(2_600_000, 3_000_000, Fade.WHITE),
                zoom = Zoom(ZoomPart.ALL, ZoomPart.middle(2.0), 1_000_000, 3_000_000),
                hidden = listOf(Area(0.4, 0.4, 0.2, 0.2, path = listOf(PathStep(1_000_000, 0.3, 0.3), PathStep(2_000_000, 0.6, 0.6)), span = Span(1_200_000, null))),
                titles = listOf(Title("Hi", span = Span(1_500_000, 2_000_000))),
            ),
        )
        // The second half of the same video, and all of another one, which is twice as long.
        val same = Segment(a, 75..99, Effects(denoise = 20))
        val other = Segment(b, 0..99)
        val all = from.effects.names.toSet()
        val toSame = same.withEffectsOf(from, all)
        assertEquals(20, toSame.denoise)
        assertEquals(from.effects.crop, toSame.crop)
        assertEquals(from.effects.hidden.single().path, toSame.hidden.single().path)
        assertEquals(Span(3_200_000, null), toSame.hidden.single().span)
        assertEquals(Fade(3_000_000, 3_400_000), toSame.fadeIn)
        assertEquals("the last frame is only the color", Fade(3_560_000, 3_960_000, Fade.WHITE), toSame.fadeOut)
        // Backwards, the same end is seen first. One frame has no room for a fade.
        val back = same.copy(motion = Motion(reversed = true)).withEffectsOf(from, setOf("fade"))
        assertEquals(Fade(3_000_000, 3_400_000, Fade.WHITE) to Fade(3_560_000, 3_960_000), back.fadeIn to back.fadeOut)
        assertEquals(Effects(), Segment(b, 5..5).withEffectsOf(from, setOf("fade")))
        // Over the same share: the zoom took all of the segment.
        assertEquals(3_000_000L to 4_000_000L, toSame.zoom!!.run { startUs to endUs })
        val toOther = other.withEffectsOf(from, all)
        assertNull("the crop belongs to its video", toOther.crop)
        // Another video has its own times: the area stands where it was at the start of the segment.
        toOther.hidden.single().run { assertEquals(listOf(0.2, 0.2, 0.2, 0.2), listOf(left, top, width, height).map { Math.round(it * 1000) / 1000.0 }) }
        assertEquals(emptyList<PathStep>() to Span(200_000, null), toOther.hidden.single().run { path to span })
        assertEquals(Span(500_000, 1_000_000), toOther.titles.single().span)
        assertEquals(0L to 4_000_000L, toOther.zoom!!.run { startUs to endUs })
        assertEquals(90, toOther.turn)
        // The stabilizer belongs to its video.
        val moves = EffectFile("00112233445566778899aabbccddeeff.stab", "stabilized.stab")
        val steady = from.copy(effects = Effects(steady = moves))
        assertEquals(listOf("stabilize"), steady.effects.names)
        assertEquals(listOf("steady ${moves.file.path}"), steady.effects.toNative().lines())
        assertEquals(steady.effects, Effects.fromJson(steady.effects.toJson()))
        assertEquals(moves, same.withEffectsOf(steady, setOf("stabilize")).steady)
        assertNull(other.withEffectsOf(steady, setOf("stabilize")).steady)
        // Only the chosen ones.
        val some = other.withEffectsOf(from, setOf("sharpen", "LUT"))
        assertEquals(Effects(sharpen = 30, grade = Grade(lut = lut)), some)
    }

    /** The colors as one matrix, for playing: what C++ calculates for each sample, before it keeps them within 0 and 1. */
    @Test
    fun colorsAsOneMatrix() {
        val identity = Grade.NONE.matrix()
        for (i in 0..15) assertEquals(if (i % 5 == 0) 1f else 0f, identity[i], 1e-6f)
        val g = Grade(brightness = 20, contrast = 30, saturation = -40, warmth = 50)
        val m = g.matrix()
        val c = doubleArrayOf(0.3, 0.5, 0.7)
        c[0] += 0.05
        c[2] -= 0.05
        val k = Math.pow(4.0, 0.3)
        for (i in 0..2) c[i] = (c[i] + 0.1 - 0.5) * k + 0.5
        val y = 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]
        for (i in 0..2) c[i] = y + (c[i] - y) * 0.6
        val rgb = floatArrayOf(0.3f, 0.5f, 0.7f, 1f)
        for (row in 0..2) assertEquals(c[row].toFloat(), (0..3).sumOf { (m[it * 4 + row] * rgb[it]).toDouble() }.toFloat(), 1e-5f)
    }

    /** A file is kept once, by what it holds, under a name that the engine can read. */
    @Test
    fun filesAreKeptByWhatTheyHold() {
        val folder = kotlin.io.path.createTempDirectory("effects").toFile()
        val before = EffectFile.folder
        try {
            EffectFile.folder = folder
            val one = EffectFile.store("LUT_3D_SIZE 2".byteInputStream(), "Film.CUBE")
            val two = EffectFile.store("LUT_3D_SIZE 2".byteInputStream(), "copy of film.cube")
            assertEquals(one.name, two.name)
            assertTrue(one.name.endsWith(".cube"))
            assertEquals("LUT_3D_SIZE 2", one.file.readText())
            assertEquals(listOf(one.name), folder.list()!!.toList())
            assertTrue(EffectFile.store("x".byteInputStream(), "no extension").name.endsWith(".bin"))
        } finally {
            EffectFile.folder = before
            folder.deleteRecursively()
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
    fun hdrBecomesNormal() {
        val hdr = FakeFootage("hdr", 100, info = FakeFootage.info().copy(transfer = "smpte2084", bitDepth = 10))
        val draft = Draft(Timeline.of(listOf(hdr.whole(), a.whole())), frame = 50)
        assertNull("not without being asked", draft.output(hdr))
        assertEquals("parts of a normal video always", OutputPicture(a, PictureSize(640, 360)), draft.output(a))
        val sdr = draft.copy(sdr = true)
        assertEquals(OutputPicture(hdr, PictureSize(640, 360), Conversion.Video), sdr.output(hdr))
        assertFalse(sdr.output(hdr)!!.isHdr)
        assertNull("there is nothing to convert", Draft(Timeline.of(a), sdr = true).output(a))
        assertTrue("effects alone convert nothing", draft.withEffects(0..9) { Effects(turn = 90) }.output(hdr)!!.isHdr)
        for (after in listOf(sdr.mark(5..14).deleteMarked()!!, sdr.mark(5..14).keepMarked()!!, sdr.append(listOf(a.whole())), sdr.moveSegment(1)!!, sdr.withEffects(0..9) { Effects(turn = 90) })) assertTrue(after.sdr)
        assertTrue(History(draft).edit(sdr).canUndo)
        // A JPEG cannot hold HDR, whatever the user chose for the video.
        for (d in listOf(draft, sdr)) assertEquals(OutputPicture(hdr, PictureSize(640, 360), Conversion.Picture), d.output(hdr).withoutHdr(hdr))
        assertNull("frames as they are", Draft(Timeline.of(a)).output(a).withoutHdr(a))
        assertEquals("13 numbers for the engine", listOf(0L, 1L), listOf(false, true).map { VideoSettings().toNative(false, null, null, it).also { n -> assertEquals(13, n.size) }.last() })
    }

    @Test
    fun scenesBecomeMarkers() {
        val timeline = Timeline.of(listOf(Segment(a, 10..59), b.whole()))
        val asked = mutableListOf<Pair<Footage, IntRange>>()
        val seen = mutableListOf<Double>()
        // Source frame 30 is a clear change in both, 20 a weak one.
        val scenes = timeline.findScenes(5..69, { seen += it; true }) { source, frames, part ->
            asked += source to frames
            part.onProgress(1.0)
            FloatArray(frames.count()) { i -> when (frames.first + i) { 0, 15 -> 90f; 30 -> 15f; 12, 20 -> 7f; else -> 1f } }
        }
        assertEquals(listOf(a to 15..59, b to 0..19), asked)
        assertEquals(1.0, seen.last(), 1e-9)
        assertEquals("the start of a segment is a cut already", listOf(20, 65), scenes.starts(Sensitivity.Normal))
        assertEquals(listOf(65), scenes.starts(Sensitivity.Low))
        assertEquals(listOf(10, 20, 62, 65), scenes.starts(Sensitivity.High))
        val draft = Draft(timeline, named = listOf(NamedMarker(3, "Scene 1"), NamedMarker(20, "mine"))).withScenes(listOf(10, 20, 62))
        assertEquals(listOf(3 to "Scene 1", 10 to "Scene 2", 20 to "mine", 62 to "Scene 3"), draft.named.map { it.frame to it.name })
        assertEquals("nothing is cut", timeline, draft.timeline)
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

    @Test
    fun draggingACrop() {
        val whole = PictureSize(640, 360)
        val crop = Crop(100, 50, 200, 100)
        assertEquals("the middle moves all", Crop(110, 40, 200, 100), crop.dragged(0, 0, 10.4, -10.6, whole))
        assertEquals("not out of the picture", Crop(440, 0, 200, 100), crop.dragged(0, 0, 900.0, -900.0, whole))
        assertEquals("a corner", Crop(80, 60, 220, 90), crop.dragged(-1, -1, -20.0, 10.0, whole))
        assertEquals("a side", Crop(100, 50, 540, 100), crop.dragged(1, 0, 900.0, 77.0, whole))
        assertEquals("never too small", Crop(284, 50, 16, 100), crop.dragged(-1, 0, 900.0, 0.0, whole))
        // With a shape, the larger change counts, and the opposite corner stays.
        assertEquals(Crop(100, 50, 240, 120), crop.dragged(1, 1, 40.0, 0.0, whole, 2.0))
        assertEquals(Crop(60, 30, 240, 120), crop.dragged(-1, -1, 0.0, -20.0, whole, 2.0))
        assertEquals("up to the edge", Crop(0, 0, 300, 150), crop.dragged(-1, -1, -900.0, -900.0, whole, 2.0))
        assertEquals("a side grows to both of the others", Crop(100, 40, 240, 120), crop.dragged(1, 0, 40.0, 0.0, whole, 2.0))
        // Whatever a finger does, the result is a crop of this picture.
        val random = kotlin.random.Random(1)
        repeat(5000) {
            val aspect = listOf(null, 0.3, 1.0, 2.0, 5.0).random(random)
            val new = crop.dragged(random.nextInt(-1, 2), random.nextInt(-1, 2), random.nextDouble(-900.0, 900.0), random.nextDouble(-900.0, 900.0), whole, aspect)
            assertTrue("$new", new.left + new.width <= whole.width && new.top + new.height <= whole.height)
        }
    }

    /** What was found as black borders stays cut off, whatever the angle. */
    @Test
    fun straighteningKeepsBlackBordersOut() {
        val whole = PictureSize(1920, 1080)
        val hd = info.copy(width = 1920, height = 1080)
        for (bare in listOf(Crop(0, 140, 1920, 800), Crop(0, 0, 1920, 800), Crop(1400, 0, 520, 1080))) {
            val cut = Effects(crop = bare.copy(bare = bare))
            for (tilt in listOf(20, -20, 150, -300)) {
                val crop = cut.straightened(tilt, hd).crop!!
                val angle = tilt * PI / 1800
                for (x in listOf(crop.left, crop.left + crop.width)) for (y in listOf(crop.top, crop.top + crop.height)) {
                    val dx = x - whole.width / 2.0
                    val dy = y - whole.height / 2.0
                    val inX = dx * cos(angle) + dy * sin(angle) + whole.width / 2.0
                    val inY = dy * cos(angle) - dx * sin(angle) + whole.height / 2.0
                    assertTrue("$bare at $tilt: $crop shows a border at $inX, $inY", inX > bare.left - 1 && inX < bare.left + bare.width + 1 && inY > bare.top - 1 && inY < bare.top + bare.height + 1)
                }
                assertTrue("$bare at $tilt: $crop is small", tilt !in -20..20 || crop.width > bare.width * 0.85)
                assertEquals("another angle does not make it smaller", cut.straightened(20, hd), cut.straightened(tilt, hd).straightened(20, hd))
                assertEquals("as before", cut, cut.straightened(tilt, hd).straightened(0, hd))
                val turned = cut.straightened(tilt, hd)
                assertEquals(turned, (1..4).fold(turned) { e, _ -> e.turnedBy(true, hd) })
                assertEquals(turned, turned.swapped(true, hd).swapped(true, hd))
            }
        }
    }

    @Test
    fun straightening() {
        for (tilt in listOf(1, 50, -50, 200, 450)) {
            val crop = Crop.within(PictureSize(640, 360), tilt)
            assertTrue("$tilt: $crop shows corners", !Effects(tilt = tilt, crop = crop).showsCorners(info))
            // By this little, it only gets a margin.
            if (abs(tilt) > 1) {
                val larger = Crop(crop.left - 4, crop.top - 4, crop.width + 8, crop.height + 8)
                assertTrue("$tilt: $larger would do as well", Effects(tilt = tilt, crop = larger).showsCorners(info))
            }
            assertEquals("$tilt: the shape", 640.0 / 360, crop.size.aspect, 0.03)
        }
        val straight = Effects.NONE.straightened(50, info)
        assertEquals(Crop.within(PictureSize(640, 360), 50), straight.crop)
        assertEquals("another angle does not make it ever smaller", Crop.within(PictureSize(640, 360), 10), straight.straightened(10, info).crop)
        assertEquals("nothing is left of it", Effects.NONE, straight.straightened(0, info))
        assertEquals("the corners may stay", Effects(tilt = 50), Effects.NONE.straightened(50, info, keepsCorners = true))
        val small = Effects(crop = Crop(300, 150, 40, 40))
        assertEquals("a small crop has none", small.copy(tilt = 50), small.straightened(50, info))
        assertEquals("a square stays one", 1.0, Effects(crop = Crop(140, 0, 360, 360)).straightened(100, info).crop!!.size.aspect, 0.01)
        // In a mirror, the picture leans the other way; turned, it leans the same way.
        assertEquals(-50, straight.swapped(true, info).tilt)
        assertEquals(50, straight.turnedBy(true, info).tilt)
    }

    @Test
    fun zoomFollowsTurnsAndCuts() {
        val part = ZoomPart(0.1, 0.2, 0.5)
        val zoom = Effects(zoom = Zoom(ZoomPart.ALL, part, 0, 1_000_000))
        fun Effects.end(): List<Double> = this.zoom!!.end.run { listOf(left, top, size).map { Math.round(it * 1000) / 1000.0 } }
        assertEquals("turned right, the left side is the upper one", listOf(0.3, 0.1, 0.5), zoom.turnedBy(true, info).end())
        assertEquals(zoom.end(), zoom.turnedBy(true, info).turnedBy(false, info).end())
        assertEquals("mirrored", 0.4, zoom.swapped(true, info).zoom!!.end.left, 1e-9)
        assertEquals("flipped", 0.3, zoom.swapped(false, info).zoom!!.end.top, 1e-9)
        val draft = Draft(Timeline.of(listOf(Segment(a, 10..59), Segment(b, 0..29), Segment(a, 60..99))))
        val zoomed = draft.withZoom(draft.timeline.all, a, ZoomPart.ALL, part)
        assertEquals("each segment has its own times", listOf(10 to 59, null, 60 to 99),
            zoomed.timeline.segments.map { s -> s.effects.zoom?.let { z -> s.source.index.run { (0..lastFrame).first { startUs(it) == z.startUs } to (0..lastFrame).first { startUs(it) == z.endUs } } } })
        assertTrue(zoomed.withZoom(zoomed.timeline.all, null, ZoomPart.ALL, ZoomPart.ALL).timeline == draft.timeline)
    }
}
