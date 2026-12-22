// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import app.avidmuxport.engine.Timeline

/** The part of a timeline that is on screen, in microseconds. Never changes; every operation returns a new one. */
data class Viewport(val startUs: Double, val spanUs: Double, private val durationUs: Double, private val minSpanUs: Double) {
    val endUs: Double get() = startUs + spanUs
    val isWhole: Boolean get() = spanUs >= durationUs
    val canZoomIn: Boolean get() = spanUs > minSpanUs

    /** Zooms in, or out if [factor] is below 1. What is at [aroundUs] stays in its place on screen. */
    fun zoomedBy(factor: Double, aroundUs: Double): Viewport {
        val span = (spanUs / factor).coerceIn(minSpanUs, durationUs)
        return at(aroundUs - (aroundUs - startUs) * span / spanUs, span)
    }

    fun movedBy(us: Double) = at(startUs + us, spanUs)

    /** Moves only if this part is not visible yet. */
    fun showing(fromUs: Double, toUs: Double): Viewport =
        if (fromUs >= startUs && toUs <= endUs) this else at((fromUs + toUs - spanUs) / 2, spanUs)

    /** The same part of another timeline, as far as that has it. All of it if all was visible. */
    fun on(timeline: Timeline): Viewport = of(timeline).let {
        if (isWhole) it else it.at(startUs, spanUs.coerceIn(it.minSpanUs, it.durationUs))
    }

    private fun at(start: Double, span: Double) =
        copy(startUs = start.coerceIn(0.0, (durationUs - span).coerceAtLeast(0.0)), spanUs = span)

    companion object {
        /** Closer than this many frames makes no frame easier to hit. */
        private const val MIN_FRAMES = 8

        fun of(timeline: Timeline): Viewport {
            val duration = timeline.durationUs.toDouble()
            val frame = timeline.segments.minOf { it.durationUs.toDouble() / it.frames.count() }
            return Viewport(0.0, duration, duration, (frame * MIN_FRAMES).coerceAtMost(duration))
        }
    }
}
