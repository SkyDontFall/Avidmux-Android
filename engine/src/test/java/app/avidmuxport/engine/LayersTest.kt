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
    fun beatsComeFromTheMusicOrFromATempo() {
        assertEquals(listOf(50L, 600), Beats(listOf(50, 600, 1000)).within(1000))
        assertEquals(listOf(40L, 540), Beats(listOf(50, 100, 600), shiftUs = -60).within(1000))
        assertEquals(listOf(100_000L, 600_000, 1_100_000), Beats(perMinute = 120.0, shiftUs = 100_000).within(1_500_000))
        assertEquals("before the start", listOf(400_000L, 900_000), Beats(perMinute = 120.0, shiftUs = -100_000).within(1_000_000))
        assertEquals("a shift by more than a beat", listOf(100_000L, 600_000), Beats(perMinute = 120.0, shiftUs = 1_100_000).within(1_000_000))
    }
}
