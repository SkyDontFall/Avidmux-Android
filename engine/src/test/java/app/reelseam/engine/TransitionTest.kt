// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TransitionTest {
    private val a = FakeFootage("a", 100)
    private val b = FakeFootage("b", 100)
    /** 29.97 frames per second, with times that are rounded as files have them. */
    private val c = FakeFootage("c", 90, LongArray(91) { Math.round(it * 1001e6 / 30000) })
    /** A recording of a screen that hardly changes. */
    private val slow = FakeFootage("slow", 5, longArrayOf(0, 900_000, 1_000_000, 2_500_000, 2_510_000, 4_000_000))
    private val fade = Transition(TransitionKind.Crossfade, 400_000)

    /** Frames 0 to 49 of a, then b, with ten frames of both at once. */
    private val two = Draft(Timeline.of(listOf(Segment(a, 0..49), Segment(b, 20..69)))).withTransition(1, fade)!!

    private fun Draft.parts() = timeline.segments.map { "${it.source}${it.frames}" + if (it.transition != null) "+" else "" }
    private fun hold(source: Footage, frame: Int, us: Long) = Segment(source, frame..frame, motion = Motion(holdUs = us))

    @Test
    fun theEditGetsShorterByTheTransition() {
        val t = two.timeline
        assertEquals(3_600_000L, t.durationUs)
        assertEquals(90, t.frameCount)
        assertEquals(listOf(50), t.cuts)
        assertEquals(listOf(0L, 1_600_000L), listOf(t.startUsOf(0), t.startUsOf(1)))
        for (f in t.all) assertEquals(f * 40_000L, t.startUs(f))
        assertEquals(SourceFrame(a, 39), t.sourceFrame(39))
        assertEquals("it starts with only the first picture", SourceFrame(a, 40, mix = Mix(fade, 0.0, SourceFrame(b, 20))), t.sourceFrame(40))
        assertEquals(SourceFrame(a, 49, mix = Mix(fade, 0.9, SourceFrame(b, 29))), t.sourceFrame(49))
        assertEquals(SourceFrame(b, 30), t.sourceFrame(50))
        assertEquals(100, two.withTransition(1, null)!!.timeline.frameCount)
    }

    @Test
    fun itFitsBetweenItsNeighbors() {
        val three = Draft(Timeline.of(listOf(Segment(a, 0..49), Segment(b, 0..24), Segment(a, 60..99))))
        assertEquals(960_000L, three.timeline.longestTransitionUs(1))
        assertNull(three.timeline.longestTransitionUs(0))
        assertNull(three.withTransition(1, fade.copy(lengthUs = 960_001)))
        val both = three.withTransition(1, fade.copy(lengthUs = 600_000))!!
        assertEquals("the two of one segment do not overlap", 360_000L, both.timeline.longestTransitionUs(2))
        assertNull(both.withTransition(2, fade))
        assertEquals(2, both.withTransition(2, fade.copy(lengthUs = 360_000))!!.timeline.transitionCount)
        assertNull(three.withTransition(3, fade))
        for (length in listOf(0L, 39_999, 10_000_001)) assertThrows(IllegalArgumentException::class.java) { fade.copy(lengthUs = length) }
    }

    @Test
    fun stepsKeepATransitionWhoseEndsStay() {
        assertEquals(listOf("a10..49", "b20..69+"), two.mark(0..9).deleteMarked()!!.parts())
        assertEquals(listOf("a0..49", "b20..59+"), two.mark(80..89).deleteMarked()!!.parts())
        assertEquals(listOf("a0..49", "b20..69+"), two.mark(0..89).keepMarked()!!.parts())
        assertEquals(listOf("b0..99", "a0..49", "b20..69+"), two.insert(listOf(b.whole())).parts())
        assertEquals(listOf("a0..49", "b20..69+", "a0..99"), two.append(listOf(a.whole())).parts())
        assertEquals("effects of one segment", listOf("a0..49", "b20..69+"), two.withEffects(50..89) { Effects(turn = 180) }.parts())
        assertEquals(listOf(0, 180), two.withEffects(50..89) { Effects(turn = 180) }.timeline.segments.map { it.effects.turn })
        assertEquals(listOf(180, 0), two.withEffects(0..49) { Effects(turn = 180) }.timeline.segments.map { it.effects.turn })
        assertEquals("a change of nothing across it", two, two.withEffects(45..60) { it.effects })
        assertEquals("twice as fast, it still fits", 1, two.withSpeed(0..49, null, 200).timeline.transitionCount)
        assertEquals("what is copied goes in as it is", 2, two.append(two.timeline.segments).timeline.transitionCount)
    }

    @Test
    fun stepsThatBreakATransitionRemoveIt() {
        val whole = listOf("a0..49", "b20..69")
        assertEquals("the end of a", listOf("a0..39", "b20..69"), two.mark(40..49).deleteMarked()!!.parts())
        assertEquals("the start of b with what the transition hid", listOf("a0..49", "b40..69"), two.mark(50..59).deleteMarked()!!.parts())
        assertEquals("all of b", listOf("a0..49"), two.goTo(60).deleteSegment()!!.parts())
        assertEquals("all of a", listOf("b20..69"), two.goTo(0).deleteSegment()!!.parts())
        assertEquals("across it", listOf("a0..44", "b40..69"), two.mark(45..59).deleteMarked()!!.parts())
        assertEquals(listOf("a45..49", "b20..39"), two.mark(45..59).keepMarked()!!.parts())
        assertEquals("something between them", listOf("a0..49", "b0..99", "b20..69"), two.goTo(50).insert(listOf(b.whole())).parts())
        assertEquals("another order", whole.reversed(), two.goTo(0).moveSegment(1)!!.parts())
        assertEquals("another effect from its middle on", listOf("a0..44", "a45..49", "b20..69"), two.withEffects(45..49) { Effects(turn = 180) }.parts())
        assertEquals("four times as fast, b is too short", 0, Draft(Timeline.of(listOf(Segment(a, 0..49), Segment(b, 0..12)))).withTransition(1, fade)!!.withSpeed(50..52, null, 400).timeline.transitionCount)
        assertEquals("a frozen frame in it", 0, two.goTo(45).freeze(1_000_000, false)!!.timeline.transitionCount)
        assertEquals("a frozen frame after it", listOf("a0..49", "b20..39+", "b40..40", "b40..69"), two.goTo(60).freeze(1_000_000, false)!!.parts())
        val history = History(two).edit(two.mark(40..49).deleteMarked()!!)
        assertEquals("one step", two.parts(), history.undo().present.parts())
    }

    @Test
    fun numbersStayWithTheirFrames() {
        val named = two.copy(named = listOf(NamedMarker(5, "a5"), NamedMarker(45, "a45"), NamedMarker(50, "b30"), NamedMarker(60, "b40")), markers = Markers(50, 60), frame = 70)
        fun Draft.shown() = this.named.map { "${it.name} is " + timeline.sourceFrame(it.frame).run { "$source$frame" } }
        val same = listOf("a5 is a5", "a45 is a45", "b30 is b30", "b40 is b40")
        assertEquals(same, named.shown())
        val without = named.withTransition(1, null)!!
        assertEquals(same, without.shown())
        assertEquals("the mark at the start of b takes all of b in", 50 to 70, without.markers.start to without.markers.end)
        assertEquals(SourceFrame(b, 50), without.timeline.sourceFrame(without.frame))
        assertEquals(named, without.withTransition(1, fade))
        assertEquals(same.drop(1), named.mark(0..9).deleteMarked()!!.shown())
        assertEquals(same, named.goTo(0).insert(listOf(b.whole())).shown())
        assertEquals("nothing moves with an effect", named.copy(timeline = two.timeline), named.withEffects(50..89) { Effects(turn = 90) }.withEffects(50..89) { Effects.NONE })
    }

    @Test
    fun photosAndSlowVideosMoveSmoothly() {
        val photos = Draft(Timeline.of(listOf(hold(a, 0, 3_000_000), hold(b, 0, 3_000_000), hold(a, 9, 3_000_000)))).withTransition(1, Transition(TransitionKind.Slide, 1_000_000))!!
            .withTransition(2, Transition(TransitionKind.Zoom, 500_000))!!
        val t = photos.timeline
        assertEquals(7_500_000L, t.durationUs)
        assertEquals(listOf(31, 47), t.cuts)
        assertEquals(1 + 30 + 1 + 15 + 1, t.frameCount)
        assertEquals(2_000_000L, t.startUs(1))
        assertEquals(1.0 / 30, t.sourceFrame(2).mix!!.share, 0.0001)
        // All of these frames show the same frames of both, but steps elsewhere leave the current one and the names alone.
        val here = photos.copy(frame = 20, named = listOf(NamedMarker(10, "x"), NamedMarker(12, "y")))
        assertEquals(here.frame to here.named, here.withEffects(47..47) { Effects(turn = 90) }.run { frame to named })
        assertEquals("no name is lost", 2, here.append(listOf(b.whole())).goTo(47).insert(listOf(a.whole())).named.size)
        assertEquals("a part within the transition", 1, t.slice(5..9).size)
        val screen = Draft(Timeline.of(listOf(slow.whole(), a.whole()))).withTransition(1, Transition(TransitionKind.Wipe, 1_200_000))!!.timeline
        assertEquals("the frames of the one that has more", List(30) { 2_800_000L + it * 40_000 }, screen.run { framesOf(0).map { startUs(it) }.filter { it >= 2_800_000 } })
    }

    @Test
    fun roundedTimesDoNotSkipFrames() {
        val t = Draft(Timeline.of(listOf(Segment(c, 7..60), Segment(c, 1..70)))).withTransition(1, Transition(TransitionKind.Crossfade, 1_001_000))!!.timeline
        val mixed = t.framesOf(0).map { t.sourceFrame(it) }.filter { it.mix != null }
        assertEquals((31..60).toList(), mixed.map { it.frame })
        assertEquals((1..30).toList(), mixed.map { it.mix!!.other.frame })
        assertEquals(31, t.sourceFrame(t.cuts.single()).frame)
        assertTrue(t.all.drop(1).all { abs(t.startUs(it) - t.startUs(it - 1) - 33_367) < 1000 })
    }

    @Test
    fun soundAndLengthCountTransitions() {
        assertEquals(two.timeline.durationUs, two.timeline.segments.lengthUs)
        val track = SoundTrack(SoundFrom.Videos(0), fadeOutMs = 1000)
        assertEquals("the fade ends with the edit", listOf(3.6, 2.6, -1.0), track.nativeNumbers(two.timeline.segments, 0).takeLast(3))
        assertTrue(SoundTrack(SoundFrom.Videos(0)).isProcessedIn(two.timeline.segments))
    }

    @Test
    fun aFadeOfThePictureStaysInItsOwnSegment() {
        val faded = two.withEffects(0..49) { Effects(fadeOut = Fade(1_600_000, 2_000_000)) }.timeline.segments
        assertEquals("only the first one gets quieter", listOf(0.0, 2.0, 2.0, 1.6, 0.0), SoundTrack(SoundFrom.Videos(0)).nativeNumbers(faded, 0).takeLast(5))
    }

    @Test
    fun aPartOfATransitionNeedsAnEncoder() {
        assertEquals(listOf("transitions"), two.mark(45..60).mixes)
        assertEquals("what the transition hid stays hidden", listOf(b to 30..69), two.mark(50..89).exportSegments.map { it.source to it.frames })
        assertEquals(emptyList<String>(), two.mark(50..89).mixes)
        assertEquals(listOf(a to 40..49, b to 20..34), two.mark(45..54).exportSegments.map { it.source to it.frames })
        assertEquals(listOf(200_000L to 0L, 0L to 0L), two.mark(45..54).exportSegments.map { it.skipUs to it.dropUs })
        assertEquals(listOf(0L to 0L, 0L to 200_000L), two.mark(30..44).exportSegments.map { it.skipUs to it.dropUs })
    }

    @Test
    fun anEditWithATransitionHasToBeEncoded() {
        assertEquals(PictureSize(640, 360), two.output(a)!!.size)
        assertEquals(listOf("transitions"), two.mixes)
        assertEquals("not in the marked part", emptyList<String>(), two.mark(0..9).mixes)
        assertNull(two.withTransition(1, null)!!.output(a))
    }

    @Test
    fun keyframesAndSearches() {
        val t = two.timeline
        assertEquals(listOf(10, 20, 30, 40, 50, 60, 70, 80), generateSequence(t.keyframeAfter(0)) { t.keyframeAfter(it) }.toList())
        assertEquals(listOf(80, 70, 60, 50, 40, 30, 20, 10, 0), generateSequence(t.keyframeBefore(89)) { t.keyframeBefore(it) }.toList())
        val asked = mutableListOf<String>()
        assertNull(t.findIn(t.all, false, null) { segment, frames, _ -> asked += "${segment.source}$frames"; -1 })
        assertEquals(listOf("a0..49", "b30..69"), asked)
        val scenes = t.findScenes(48..52, null) { source, frames, _ -> asked += "$source$frames"; FloatArray(frames.count()) { 50f } }
        assertEquals(listOf("a48..49", "b30..32"), asked.drop(2))
        assertEquals("a cut is no new scene", listOf(49, 51, 52), scenes.starts(Sensitivity.Low))
    }

    /** Hundreds of random steps: what must always be true of an edit with transitions. */
    @Test
    fun randomStepsKeepTheEditWhole() {
        val random = Random(2)
        val sources = listOf(a, b, c, slow)
        var kept = 0
        repeat(150) {
            var d = Draft(Timeline.of(List(4) { sources.random(random).whole() }))
            repeat(12) {
                val t = d.timeline
                val from = random.nextInt(t.frameCount)
                d = d.copy(markers = Markers(from, random.nextInt(from, t.frameCount) + 1), frame = random.nextInt(t.frameCount), atEnd = false)
                if (random.nextInt(3) == 0) d = d.withName("n$it")
                val segment = random.nextInt(t.segments.size)
                d = when (random.nextInt(9)) {
                    0 -> d.deleteMarked().takeIf { r -> r != null && r.timeline.durationUs > 1_000_000 }
                    1 -> d.insert(d.markedSegments)
                    2 -> d.moveSegment(segment, random.nextInt(t.frameCount + 1))
                    3 -> d.withSpeed(t.framesOf(segment), null, listOf(50, 100, 200).random(random))
                    4 -> d.withMotion(d.markers.frames, null) { s -> s.motion.copy(reversed = !s.motion.reversed) }
                    5 -> d.freeze(random.nextLong(40_000, 2_000_000), false)
                    else -> t.longestTransitionUs(segment)?.let { most -> d.withTransition(segment, Transition(TransitionKind.entries.random(random), random.nextLong(40_000, most + 1))) }
                } ?: d
                check(d.timeline)
                kept += d.timeline.transitionCount
            }
        }
        assertTrue("$kept", kept > 1000)
    }

    /** Exports of any frames, also of some from within transitions: they show the same at the same times. */
    @Test
    fun aPartShowsWhatTheEditShows() {
        val random = Random(3)
        val sources = listOf(a, b, c, slow)
        var inside = 0
        repeat(400) {
            var d = Draft(Timeline.of(List(4) {
                val s = sources.random(random)
                val from = random.nextInt(s.index.count)
                if (random.nextInt(4) == 0) hold(s, from, random.nextLong(100_000, 3_000_000))
                else Segment(s, from..random.nextInt(from, s.index.count), motion = Motion(Speed(listOf(50, 100, 100, 130, 400).random(random)), reversed = random.nextBoolean()))
            }))
            for (i in 1..<d.timeline.segments.size) d.timeline.longestTransitionUs(i)?.let { most ->
                d = d.withTransition(i, Transition(TransitionKind.entries.random(random), if (random.nextBoolean()) most else random.nextLong(40_000, most + 1)))!!
            }
            val t = d.timeline
            repeat(10) { n ->
                val from = random.nextInt(t.frameCount)
                val range = if (n == 0) t.all else from..random.nextInt(from, t.frameCount)
                val part = t.part(range)
                val shown = Timeline.ofExport(part)
                val what = "$t $range"
                if (n == 0) assertEquals(what, t.segments, part)
                assertEquals(what, range.count(), shown.frameCount)
                assertEquals(what, part.lengthUs, shown.durationUs)
                assertTrue(what, abs(t.endUs(range.last) - t.startUs(range.first) - shown.durationUs) <= NEAR_US)
                for (f in range) {
                    val was = t.sourceFrame(f)
                    val new = shown.sourceFrame(f - range.first)
                    assertEquals("$what $f", was.copy(mix = null), new.copy(mix = null))
                    assertEquals("$what $f", was.mix?.run { transition to other }, new.mix?.run { transition to other })
                    assertEquals("$what $f", was.mix?.share ?: 0.0, new.mix?.share ?: 0.0, 1e-4)
                    assertTrue("$what $f", abs(t.startUs(f) - t.startUs(range.first) - shown.startUs(f - range.first)) <= NEAR_US)
                }
                if (part.first().skipUs > 0 || part.last().dropUs > 0) inside++
                // The native side goes through the same frames in the same way.
                val numbers = part.nativeRanges()
                var at = 0
                val frames = part.flatMapIndexed { i, s ->
                    val own = numbers.sliceArray(at..<at + 18)
                    val mixed = List(own[17].toInt()) { k -> numbers.slice(at + 18 + 3 * k..at + 20 + 3 * k) }
                    at += 18 + 3 * mixed.size
                    mixed.map { (_, before, own) -> part[i - 1].run { source to shownAt(before.toInt()) } to s.run { source to shownAt(own.toInt()) } } +
                        (own[11]..own[12]).map { s.run { source to shownAt(it.toInt()) } to null }
                }
                assertEquals(what, numbers.size, at)
                assertEquals(what, shown.all.map { f -> shown.sourceFrame(f).run { (source to frame) to mix?.other?.run { source to frame } } }, frames)
            }
        }
        assertTrue("$inside", inside > 500)
    }

    private fun check(t: Timeline) {
        assertEquals(t.segments.sumOf { it.durationUs } - t.segments.sumOf { it.transition?.lengthUs ?: 0 }, t.durationUs)
        assertEquals(0, t.startUs(0))
        assertEquals(t, Timeline.of(t.segments))
        for (f in t.all) {
            assertTrue("$t $f", t.endUs(f) - t.startUs(f) > NEAR_US - 10)
            assertEquals(f, t.frameAt(t.startUs(f)))
            assertEquals(f, t.frameAt(t.endUs(f) - 1))
            val i = t.segmentAt(f)
            val shown = t.sourceFrame(f)
            assertTrue(shown.frame in t.segments[i].frames)
            shown.mix?.let { assertTrue("$t $f", it.share in 0.0..<1.0 && it.other.frame in t.segments[i + 1].frames) }
            val back = t.frameAtPlace(t.placeOf(f))
            if (shown.mix == null) assertEquals(f, back) else assertEquals("$t $f", shown.frame, t.sourceFrame(back).frame)
        }
        val places = t.apart
        for (p in places.all) assertTrue(t.frameAtPlace(p) in t.all)
        assertEquals("in order", places.all.map { t.markerAtPlace(it) }.sorted(), places.all.map { t.markerAtPlace(it) })
    }
}
