// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

/**
 * An edited video: segments played one after the other. Never changes; every operation returns a new one.
 * Frames and times here count from the start of the edited video, unless they say "source".
 */
class Timeline private constructor(val segments: List<Segment>) {
    private val firstFrames = segments.runningFold(0) { at, s -> at + s.frames.count() }.toIntArray()
    private val firstTimes = segments.runningFold(0L) { at, s -> at + s.durationUs }.toLongArray()

    val frameCount: Int = firstFrames.last()
    val lastFrame: Int = frameCount - 1
    val all: IntRange = 0..lastFrame
    val durationUs: Long = firstTimes.last()

    /** The first frame of every segment except the first one. */
    val cuts: List<Int> = firstFrames.drop(1).dropLast(1)

    fun segmentAt(frame: Int): Int {
        require(frame in all) { "bad frame $frame" }
        val i = firstFrames.binarySearch(frame)
        return if (i >= 0) i else -i - 2
    }

    /** The first and last frame of a segment. */
    fun framesOf(segment: Int): IntRange = firstFrames[segment]..<firstFrames[segment + 1]
    fun startUsOf(segment: Int): Long = firstTimes[segment]

    /** Where a frame comes from, and if the edit has an [output] of its own, how its picture gets there. */
    fun sourceFrame(frame: Int, output: OutputPicture? = null): SourceFrame {
        val i = segmentAt(frame)
        val s = segments[i]
        return SourceFrame(s.source, s.frames.first + frame - firstFrames[i], output?.let { Finish(s.effects, it) })
    }

    /** With other effects for these frames, as far as they come from the video [only]. Segments that are only partly meant are split. */
    fun withEffects(frames: IntRange, only: Footage? = null, change: (Segment) -> Effects): Timeline = changed(frames, only) { it.copy(effects = change(it)) }

    /** The same for their speed. */
    fun withSpeed(frames: IntRange, only: Footage? = null, speed: Speed): Timeline = changed(frames, only) { it.copy(speed = speed) }

    private fun changed(frames: IntRange, only: Footage?, change: (Segment) -> Segment): Timeline = of(
        slice(0..<frames.first) + slice(frames).map { if (only == null || it.source == only) change(it) else it } +
            slice(frames.last + 1..lastFrame),
    )

    /** The edited frame that shows this source frame of a segment, or the nearest one the segment has. */
    fun frameOf(segment: Int, sourceFrame: Int): Int {
        val frames = segments[segment].frames
        return firstFrames[segment] + sourceFrame.coerceIn(frames) - frames.first
    }

    fun startUs(frame: Int): Long = timeUs(frame) { index, n -> index.startUs(n) }
    fun endUs(frame: Int): Long = timeUs(frame) { index, n -> index.endUs(n) }

    /** The time of a marker: where this frame starts, or the end for the frame count. */
    fun markerUs(at: Int): Long = if (at == frameCount) durationUs else startUs(at)

    private inline fun timeUs(frame: Int, inSource: (FrameIndex, Int) -> Long): Long {
        val i = segmentAt(frame)
        val index = segments[i].source.index
        val first = segments[i].frames.first
        return firstTimes[i] + segments[i].speed.inResult(inSource(index, first + frame - firstFrames[i]) - index.startUs(first))
    }

    /** The frame on screen at this time. */
    fun frameAt(timeUs: Long): Int {
        val found = firstTimes.binarySearch(timeUs.coerceIn(0, durationUs - 1))
        val i = if (found >= 0) found else -found - 2
        val index = segments[i].source.index
        val inSource = segments[i].speed.placeInSource(timeUs.coerceIn(0, durationUs - 1) - firstTimes[i]) + index.startUs(segments[i].frames.first)
        return frameOf(i, index.frameAt(inSource))
    }

    fun isKeyframe(frame: Int): Boolean = sourceFrame(frame).run { source.index.isKeyframe(this.frame) }

    fun keyframeBefore(frame: Int): Int? {
        for (i in segmentAt(frame) downTo 0) {
            val s = segments[i]
            val from = if (frame in framesOf(i)) sourceFrame(frame).frame else s.frames.last + 1
            val key = s.source.index.keyframeBefore(from)
            if (key != null && key in s.frames) return frameOf(i, key)
        }
        return null
    }

    fun keyframeAfter(frame: Int): Int? {
        for (i in segmentAt(frame)..segments.lastIndex) {
            val s = segments[i]
            val from = if (frame in framesOf(i)) sourceFrame(frame).frame else s.frames.first - 1
            val key = s.source.index.keyframeAfter(from)
            if (key != null && key in s.frames) return frameOf(i, key)
        }
        return null
    }

    fun cutBefore(frame: Int): Int? = cuts.lastOrNull { it < frame }
    fun cutAfter(frame: Int): Int? = cuts.firstOrNull { it > frame }

    /** These frames as segments of their own. */
    fun slice(range: IntRange): List<Segment> = segments.mapIndexedNotNull { i, s ->
        val own = framesOf(i)
        val from = maxOf(range.first, own.first)
        val to = minOf(range.last, own.last)
        if (from > to) null else s.copy(frames = s.frames.first + from - own.first..s.frames.first + to - own.first)
    }

    /** Null if nothing would be left. */
    fun without(range: IntRange): Timeline? =
        (slice(0..<range.first) + slice(range.last + 1..lastFrame)).let { if (it.isEmpty()) null else of(it) }

    /** [parts] go in front of frame [at]; the frame count means after the end. */
    fun withInserted(parts: List<Segment>, at: Int): Timeline {
        require(at in 0..frameCount) { "bad position $at" }
        return of(slice(0..<at) + parts + slice(at..lastFrame))
    }

    override fun equals(other: Any?) = other is Timeline && other.segments == segments
    override fun hashCode() = segments.hashCode()
    override fun toString() = segments.joinToString(prefix = "Timeline(", postfix = ")") { listOfNotNull(it.frames, it.effects.names.takeUnless { _ -> it.effects.isNone }, it.speed.label.takeUnless { _ -> it.speed.isNormal }).joinToString(" ") }

    companion object {
        /** Neighbors that continue each other in the same source with the same effects and speed become one segment, as there is no cut between them. */
        fun of(segments: List<Segment>): Timeline {
            require(segments.isNotEmpty()) { "no segments" }
            val joined = mutableListOf<Segment>()
            for (s in segments) {
                val before = joined.lastOrNull()
                if (before != null && before.source == s.source && before.frames.last + 1 == s.frames.first && before.effects == s.effects && before.speed == s.speed)
                    joined[joined.lastIndex] = before.copy(frames = before.frames.first..s.frames.last)
                else joined += s
            }
            return Timeline(joined)
        }

        /** All of one video. */
        fun of(source: Footage): Timeline = of(listOf(source.whole()))
    }
}

/** A frame of a video. With a [finish], what the edit makes of it. */
data class SourceFrame(val source: Footage, val frame: Int, val finish: Finish? = null) {
    /** Width by height of the picture as it is seen. */
    val aspect: Double get() = finish?.output?.size?.aspect ?: source.info.displayAspect
}

fun Footage.whole() = Segment(this, 0..index.lastFrame)
