// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import app.avidmuxport.engine.Draft
import app.avidmuxport.engine.Timeline
import kotlin.math.abs

/** A place between two frames, counted like markers: the frame count means after the end. */
data class Place(val at: Int, val snapped: Boolean)

/** What something that is dragged can snap to: both ends, cuts, markers, named markers, beats and the position. */
fun Draft.snapTargets(): Set<Int> =
    (timeline.cuts + named.map { it.frame } + beats?.within(timeline.durationUs).orEmpty().map(timeline::frameAt) +
        listOf(0, timeline.frameCount, markers.start, markers.end, frame)).toSortedSet()

/** The nearest of [targets] if it is at most [nearUs] away from this time, or else the nearest place between two frames. */
fun Timeline.placeAt(us: Double, targets: Collection<Int>, nearUs: Double): Place {
    val target = targets.minByOrNull { abs(markerUs(it) - us) }
    if (target != null && abs(markerUs(target) - us) <= nearUs) return Place(target, true)
    val frame = frameAt(us.toLong())
    return Place(if (us - startUs(frame) > endUs(frame) - us) frame + 1 else frame, false)
}

/** What happens to this segment if the user drops it in front of frame [at]. */
fun Timeline.describeMove(segment: Int, at: Int): String {
    val own = framesOf(segment)
    val name = "Segment ${segment + 1}"
    if (at in own.first..own.last + 1) return "$name stays here. Drag it to another place."
    val between = (listOf(0) + cuts + frameCount).indexOf(at)
    return when {
        between < 0 -> "$name goes into segment ${segmentAt(at) + 1}, at ${formatTime(startUs(at))}"
        else -> "$name becomes number ${if (between > segment) between else between + 1} of ${segments.size}"
    }
}
