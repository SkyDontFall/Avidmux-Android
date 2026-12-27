// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import kotlin.math.abs

/** A cut that a copy without re-encoding cannot make where it was chosen. */
data class MovedCut(
    /** Which of the chosen segments, and whether it is the end that moves rather than the start. */
    val segment: Int, val isEnd: Boolean,
    /** Source frames: the first or last one of the segment, as chosen and as possible. */
    val chosen: Int, val possible: Int,
) {
    /** In frames; negative means earlier. */
    val shift: Int get() = possible - chosen
}

/** How segments can be copied without re-encoding: [segments] is what the copy will hold. */
data class CopyPlan(val chosen: List<Segment>, val segments: List<Segment>, val moves: List<MovedCut>) {
    /** Cuts that would no longer cut anything, because the frames between them all stay. */
    val vanished: Int get() = chosen.size - segments.size

    /**
     * When in the edited video the copy begins, given when the chosen part does. Before the edited video, if its first cut
     * moves outward, so that added audio files stay where they are against the picture.
     */
    fun startUs(chosenUs: Long): Long =
        chosenUs + moves.filter { it.segment == 0 && !it.isEnd }.sumOf { m -> chosen[0].source.index.run { startUs(m.possible) - startUs(m.chosen) } }

    /**
     * When in the copy this frame of the chosen part is shown, in microseconds. If the copy leaves it out, the next one
     * counts. Null if there is none.
     */
    fun placeOf(frame: Int): Long? {
        val whole = Timeline.of(chosen)
        val segment = whole.segmentAt(frame)
        val kept = chosen.indices.map { i ->
            fun moved(isEnd: Boolean, frame: Int) = moves.find { it.segment == i && it.isEnd == isEnd }?.possible ?: frame
            chosen[i].run { copy(frames = moved(false, frames.first)..moved(true, frames.last)) }
        }
        val before = kept.take(segment).sumOf { it.durationUs }
        val at = whole.sourceFrame(frame).frame
        return kept[segment].run {
            when {
                at <= frames.last -> before + source.index.run { startUs(maxOf(at, frames.first)) - startUs(frames.first) }
                segment < kept.lastIndex -> before + durationUs
                else -> null
            }
        }
    }

    companion object {
        /**
         * Moves each cut that is not clean to the nearest place that is. A single segment instead grows, so
         * that no chosen frame is lost. Null when some segment has no clean place to start and end, or is a frozen frame.
         */
        fun of(segments: List<Segment>): CopyPlan? {
            // A copy cannot leave out a part of the time of a frame.
            val chosen = Timeline.of(segments.map { it.copy(skipUs = 0, dropUs = 0) }).segments
            if (chosen.any { it.motion.holdUs > 0 }) return null
            val possible = chosen.mapIndexed { i, s ->
                val index = s.source.index
                s.copy(frames = (if (chosen.size == 1) index.snapForCopy(s.frames) else index.nearestForCopy(s.frames, after = i > 0)) ?: return null)
            }
            val moves = chosen.indices.flatMap { i ->
                val from = chosen[i].frames
                val to = possible[i].frames
                listOf(MovedCut(i, false, from.first, to.first), MovedCut(i, true, from.last, to.last)).filter { it.shift != 0 }
            }
            return CopyPlan(chosen, Timeline.of(possible).segments, moves)
        }

        /** The range with the least change that can be copied and still shows some of [range]. */
        private fun FrameIndex.nearestForCopy(range: IntRange, after: Boolean): IntRange? =
            copyStartsAround(range.first, after).flatMap { a -> copyEndsAround(range.last).map { b -> a..b } }
                .filter { it.first <= it.last && it.first <= range.last && it.last >= range.first }
                // Between two equally near places, keep more.
                .minWithOrNull(compareBy({ abs(it.first - range.first) + abs(it.last - range.last) }, { it.first - it.last }))
    }
}
