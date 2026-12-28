// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LayersTest {
    private val a = FakeFootage("a", 100)
    private val b = FakeFootage("b", 30)
    private val start = Draft(Timeline.of(a))
    private fun text(startUs: Long, lengthUs: Long) = Layer(LayerContent.Text("Hi", lengthUs), startUs)
    private val video = Layer(LayerContent.Video(Segment(b, 5..14)), 1_000_000)

    private fun refused(make: () -> Any) { assertThrows(IllegalArgumentException::class.java) { make() } }

    @Test
    fun valuesMoveFromPointToPoint() {
        val m = Moving(listOf(MovePoint(1000, 10.0), MovePoint(2000, 20.0, Easing.Start), MovePoint(3000, 0.0, Easing.End), MovePoint(4000, 8.0, Easing.Both), MovePoint(5000, 16.0)))
        for ((time, value) in listOf(0L to 10.0, 1000L to 10.0, 1500L to 15.0, 2000L to 20.0, 2500L to 15.0, 3000L to 0.0, 3500L to 6.0, 4250L to 9.25, 4500L to 12.0, 9000L to 16.0))
            assertEquals("$time", value, m.at(time), 1e-9)
        assertEquals(7.0, Moving(7.0).at(123), 0.0)
        for (e in Easing.entries) assertEquals(listOf(0.0, 1.0), listOf(e.at(0.0), e.at(1.0)))
    }

    @Test
    fun wrongNumbersAreRefused() {
        refused { Moving(emptyList()) }
        refused { Moving(listOf(MovePoint(5, 0.0), MovePoint(5, 1.0))) }
        refused { MovePoint(-1, 0.0) }
        refused { MovePoint(0, Double.NaN) }
        refused { Placing(scale = Moving(0.0)) }
        refused { Placing(opacity = Moving(101.0)) }
        refused { Placing(turn = Moving(3601.0)) }
        refused { Placing(x = Moving(listOf(MovePoint(0, 0.0), MovePoint(9, 1.0)))) }
        refused { Box(0.5, 0.0, 0.6, 1.0) }
        refused { Box(0.5, 0.0, 0.0, 1.0) }
        refused { Mask(MaskShape.Circle, softness = 101) }
        refused { KeyColor(strength = -1) }
        refused { LayerStyle(volumeDb = 12.5) }
        refused { text(-1, 10) }
        refused { text(0, 0) }
        refused { LayerContent.Text(" ", 10) }
        refused { LayerContent.Video(Segment(b, 0..9, transition = Transition(TransitionKind.Wipe, 100_000))) }
        refused { LayerTrack(listOf(text(0, 100), text(99, 100))) }
        refused { Ducking(depthDb = 0) }
        refused { Beats(listOf(5, 5)) }
        refused { Beats(perMinute = 19.0) }
        refused { start.copy(layers = List(21) { LayerTrack() }) }
    }

    @Test
    fun layersOfATrackChangeUnlessItIsLocked() {
        val two = start.copy(layers = listOf(LayerTrack(), LayerTrack(locked = true)))
        val with = two.withLayers(0) { it + video + text(0, 1_000_000) }!!
        assertEquals("in order of time", listOf(0L, 1_000_000L), with.layers[0].layers.map { it.startUs })
        assertNull("two at once", with.withLayers(0) { it + text(1_399_999, 10) })
        assertNull("locked", with.withLayers(1) { it + video })
        val history = History(start).edit(with)
        assertEquals("a video of a layer stays open", setOf(a, b), history.sources)
        assertEquals("one step", start, history.undo().present)
        assertTrue(!with.sameEdit(two))
    }

    @Test
    fun cutsLeaveLayersAndBeatsAtTheirTimes() {
        val with = start.copy(layers = listOf(LayerTrack(listOf(video))), beats = Beats(perMinute = 120.0))
        for (d in listOf(with.mark(0..9).deleteMarked()!!, with.mark(0..9).keepMarked()!!, with.insert(listOf(b.whole())), with.append(listOf(b.whole())).moveSegment(1)!!,
            with.deleteAll(listOf(0..1, 5..6))!!, with.withSpeed(0..9, null, 200))) assertEquals(with.layers to with.beats, d.layers to d.beats)
    }

    @Test
    fun onlyLayersThatAreSeenNeedAnEncoder() {
        fun with(track: LayerTrack) = start.copy(layers = listOf(track))
        assertEquals(PictureSize(640, 360), with(LayerTrack(listOf(video))).output(a)!!.size)
        assertEquals(listOf("layers"), with(LayerTrack(listOf(video))).mixes)
        for (none in listOf(LayerTrack(), LayerTrack(listOf(video), hidden = true))) {
            assertNull(with(none).output(a))
            assertEquals(emptyList<String>(), with(none).mixes)
        }
    }

    @Test
    fun framesKnowTheLayersThatAreSeenThen() {
        val hidden = LayerTrack(listOf(text(0, 100)), hidden = true)
        val d = start.copy(layers = listOf(LayerTrack(listOf(video)), hidden), markers = Markers(20, 30))
        val output = d.output(a)!!
        fun at(frame: Int) = d.timeline.sourceFrame(frame, output, d.layers).layers
        assertEquals("from its first frame to the one before its end", listOf(null, 1_000_000L, 1_360_000L, null), listOf(24, 25, 34, 35).map { at(it)?.timeUs })
        assertNull("without an output there is nothing to draw on", d.timeline.sourceFrame(25, null, d.layers).layers)
        val export = d.exportLayers!!
        assertEquals("times of the edit, not of the export", List(10) { 800_000L + 40_000 * it }, export.times.toList())
        assertEquals(at(25), export.at(5))
        assertNull(start.exportLayers)
        assertNull(start.copy(layers = listOf(LayerTrack())).exportLayers)
    }

    @Test
    fun theSoundOfLayersIsMixedWithTheRest() {
        val main = listOf(SoundTrack(SoundFrom.Videos(0)), SoundTrack(SoundFrom.Videos(1)))
        val quiet = video.copy(style = LayerStyle(volumeDb = -6.0))
        fun with(vararg tracks: LayerTrack, of: List<SoundTrack> = main, startUs: Long = 0, lengthUs: Long = 4_000_000) = of.withLayers(tracks.asList(), startUs, lengthUs)
        val sound = SoundTrack(SoundFrom.Layer(Segment(b, 5..14), 1_000_000, 0), level = Level.Gain(-6.0), mixed = true)
        assertEquals("the first track takes it", listOf(main[0].copy(mixed = true), main[1], sound), with(LayerTrack(listOf(quiet))))
        val second = listOf(main[0], main[1].copy(mixed = true))
        assertEquals("or the mix that is there", second + sound, with(LayerTrack(listOf(quiet)), of = second))
        assertEquals("hidden is not muted", 3, with(LayerTrack(listOf(quiet), hidden = true)).size)
        assertEquals("alone", listOf(sound), with(LayerTrack(listOf(quiet)), of = emptyList()))
        val silent = Layer(LayerContent.Video(Segment(b, 5..14, motion = Motion(silent = true))), 1_000_000)
        val mute = Layer(LayerContent.Video(Segment(FakeFootage("mute", 30, info = FakeFootage.info(audio = 0)), 5..14)), 1_000_000)
        for (none in listOf(LayerTrack(listOf(quiet), muted = true), LayerTrack(listOf(silent)), LayerTrack(listOf(mute)), LayerTrack(listOf(text(0, 9))))) assertEquals(main, with(none))
        assertEquals("over before the export", main, with(LayerTrack(listOf(quiet)), startUs = 1_400_000))
        assertEquals("not yet there at its end", main, with(LayerTrack(listOf(quiet)), lengthUs = 1_000_000))
        // The fade of its picture is at its time in the export.
        val faded = sound.copy(from = SoundFrom.Layer(Segment(b, 5..14, Effects(fadeIn = Fade(200_000, 400_000))), 1_000_000, 0), level = Level.None)
        assertEquals(listOf(1.0, 0.0, 1.0, 0.5, 0.9, 0.5, 0.7, -1.0), faded.nativeNumbers(listOf(a.whole()), 500_000).map { Math.round(it * 1e6) / 1e6 })
    }

    @Test
    fun duckingFollowsTheSpeech() {
        val by = Ducking(depthDb = 12, attackMs = 200, releaseMs = 800)
        fun List<CurvePoint>.rounded() = map { it.atUs to Math.round(it.db * 1000) / 1000.0 }
        val none = emptyList<CurvePoint>()
        assertEquals(none, none.ducked(emptyList(), by))
        assertEquals(listOf(1_000_000L to 0.0, 1_200_000L to -12.0, 3_000_000L to -12.0, 3_800_000L to 0.0), none.ducked(listOf(1_000_000L..3_000_000L), by).rounded().map { (t, db) -> t to db + 0.0 })
        // A word shorter than the attack, and one that begins while the volume is still coming back.
        assertEquals(listOf(-6.0, -3.0, -12.0, -12.0, 0.0), none.ducked(listOf(1_000_000L..1_100_000L, 1_300_000L..2_000_000L), by).rounded().map { it.second + 0.0 }.drop(1))
        // Together with a curve of the user: at each time the sum.
        val own = listOf(CurvePoint(500_000, 0.0), CurvePoint(1_500_000, -10.0), CurvePoint(5_000_000, -25.0))
        val speech = listOf(1_000_000L..1_600_000L, 4_000_000L..4_500_000L)
        val both = own.ducked(speech, by)
        val alone = none.ducked(speech, by)
        for (t in 0L..6_000_000L step 10_000) assertEquals("$t", own.at(t) + alone.at(t), both.at(t), 1e-3)
        assertEquals("never below what a curve can be", -40.0, listOf(CurvePoint(0, -35.0)).ducked(speech, by).minOf { it.db }, 0.0)
    }

    @Test
    fun beatsComeFromTheMusicOrFromATempo() {
        assertEquals(listOf(50L, 600), Beats(listOf(50, 600, 1000)).within(1000))
        assertEquals(listOf(40L, 540), Beats(listOf(50, 100, 600), shiftUs = -60).within(1000))
        assertEquals(listOf(100_000L, 600_000, 1_100_000), Beats(perMinute = 120.0, shiftUs = 100_000).within(1_500_000))
        assertEquals("before the start", listOf(400_000L, 900_000), Beats(perMinute = 120.0, shiftUs = -100_000).within(1_000_000))
        assertEquals("a shift by more than a beat", listOf(100_000L, 600_000), Beats(perMinute = 120.0, shiftUs = 1_100_000).within(1_000_000))
    }
}
