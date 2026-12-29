// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class TemplateTest {
    /** 4 seconds at 25 frames per second. */
    private val made = FakeFootage("made", 100)

    /** Parts from 1 s to 2 s, and from 1 s before the end to 0.2 s before it. */
    private fun template() = Template.of(
        "Intro off", Draft(Timeline.of(listOf(Segment(made, 25..49), Segment(made, 75..94)))),
    )

    private fun frames(video: Footage) = template().applyTo(video).timeline.segments.map { it.frames }

    @Test
    fun cutsCountFromTheStartOrTheEnd() {
        assertEquals(listOf(25..49, 75..94), frames(made))
        // 8 seconds at the same rate: the last part moves with the end.
        assertEquals(listOf(25..49, 175..194), frames(FakeFootage("long", 200)))
        assertEquals(template(), Template.fromJson(template().toJson()))
    }

    @Test
    fun cutsAreAtTheFirstFrameAtOrAfterTheTime() {
        // About 6 seconds at 29.97 frames per second.
        val other = FakeFootage("ntsc", 180, times = LongArray(181) { it * 1_001_000L / 30 })
        val (first, last) = frames(other)
        assertEquals(30, first.first) // 1.001 s, the first at or after 1 s
        assertEquals(59, first.last) // the frame at 2.002 s is the first one left out
        assertEquals(173, last.last) // 0.2 s before the end at 6.006 s is 5.806 s, where frame 174 is the first left out
    }

    @Test
    fun aVideoThatIsTooShortIsRefused() {
        // 1.5 seconds: shorter than the end of the first part.
        assertThrows(EngineException::class.java) { frames(FakeFootage("short", 38)) }
        // 2.6 seconds: the second part would begin before the first one ends.
        assertThrows(EngineException::class.java) { frames(FakeFootage("tight", 65)) }
    }

    @Test
    fun onlyOneVideoInOrder() {
        val other = FakeFootage("other", 30)
        assertNull(Template.refusal(Draft(Timeline.of(listOf(made.whole())))))
        assertNotNull(Template.refusal(Draft(Timeline.of(listOf(made.whole(), other.whole())))))
        assertNotNull(Template.refusal(Draft(Timeline.of(listOf(Segment(made, 50..99), Segment(made, 0..49))))))
    }
}
