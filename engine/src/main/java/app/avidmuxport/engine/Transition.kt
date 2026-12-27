// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

/** How one picture gives way to the next. The sound always fades from one to the other. */
enum class TransitionKind(val label: String) { Crossfade("Crossfade"), Wipe("Wipe"), Slide("Slide"), Zoom("Zoom") }

/**
 * How a segment follows the one before it: for [lengthUs] microseconds of the edit, the end of that one and the start of this one are
 * seen and heard together, so the edit is shorter by that. Which lengths two neighbors allow, [Timeline.longestTransitionUs] says.
 */
data class Transition(val kind: TransitionKind, val lengthUs: Long) {
    init {
        require(lengthUs in SHORTEST_US..LONGEST_US) { "bad transition $this" }
    }

    companion object {
        const val SHORTEST_US = 40_000L
        const val LONGEST_US = 10_000_000L

        /** Each segment is seen alone for at least this long. */
        const val ALONE_US = 40_000L
    }
}

/** What a frame of a transition shows beside the frame of the segment that ends: [other], and how far the [transition] is, from 0 up to but not including 1. */
data class Mix(val transition: Transition, val share: Double, val other: SourceFrame)

/** When each of these begins if they are played one after the other, and at last when all of them end. What [Timeline.part] leaves out is before 0 and after that end. */
internal fun List<Segment>.beginsUs(): LongArray {
    val begins = LongArray(size + 1)
    if (isEmpty()) return begins
    begins[0] = -first().skipUs
    for (i in indices) begins[i + 1] = begins[i] + this[i].durationUs - (getOrNull(i + 1)?.transition?.lengthUs ?: 0)
    begins[size] -= last().dropUs
    return begins
}

/** Whether some of these are seen together, or not from their start to their end. */
internal val List<Segment>.overlaps: Boolean get() = any { it.transition != null || it.skipUs > 0 || it.dropUs > 0 }

/** How long these take if they are played one after the other. */
val List<Segment>.lengthUs: Long get() = beginsUs().last()

/** Without the transitions that their neighbors are too short for. The first one follows nothing. */
internal fun List<Segment>.withoutBrokenTransitions(): List<Segment> {
    if (all { it.transition == null }) return this
    var free = 0L // of the segment before
    return map { s ->
        val length = s.transition?.lengthUs ?: 0
        val fits = length <= minOf(free, s.durationUs) - Transition.ALONE_US
        free = s.durationUs - if (fits) length else 0
        if (fits || length == 0L) s else s.copy(transition = null)
    }
}

/**
 * The times in a transition from [a] to [b] at which the edit has a new frame, counted from its start, which is the first one. They are the
 * frames of the one that has more of them. If both have few, such as photos, there are 30 per second.
 * Saved projects count these frames, so this must never change.
 */
internal fun transitionTimes(a: Segment, b: Segment, lengthUs: Long): LongArray {
    val from = a.durationUs - lengthUs
    /** When the frames of this one begin in the transition, which starts at [at] of its time. */
    fun Segment.times(at: Long) = (indexAt(at)..indexAt(at + lengthUs - 1)).map { beginUs(it) - at }.filter { it > NEAR_US && it < lengthUs - NEAR_US }
    val more = listOf(a.times(from), b.times(0)).maxBy { it.size }
    val times = if ((more.size + 1) * 50_000L >= lengthUs) more else (lengthUs / 33_333).let { n -> (1..<n).map { lengthUs * it / n } }
    return longArrayOf(0) + times
}

/** Frames closer than this to the start or the end of a transition count as being there. No video has frames as short as this. */
internal const val NEAR_US = 4_000L
