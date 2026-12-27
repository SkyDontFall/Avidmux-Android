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
        return SourceFrame(s.source, s.shownAt(frame - firstFrames[i]), output?.let { Finish(s.effects, it) })
    }

    /** With other effects for these frames, as far as they come from the video [only]. Segments that are only partly meant are split. */
    fun withEffects(frames: IntRange, only: Footage? = null, change: (Segment) -> Effects): Timeline = changed(frames, only) { it.copy(effects = change(it)) }

    /** With any other change of these segments. */
    fun changed(frames: IntRange, only: Footage?, change: (Segment) -> Segment): Timeline = of(
        slice(0..<frames.first) + slice(frames).map { if (only == null || it.source == only) change(it) else it } +
            slice(frames.last + 1..lastFrame),
    )

    /** The edited frame that shows this source frame of a segment, or the nearest one the segment has. */
    fun frameOf(segment: Int, sourceFrame: Int): Int {
        val s = segments[segment]
        val frame = sourceFrame.coerceIn(s.frames)
        return firstFrames[segment] + if (s.motion.reversed) s.frames.last - frame else frame - s.frames.first
    }

    fun startUs(frame: Int): Long = segmentAt(frame).let { i -> firstTimes[i] + segments[i].beginUs(frame - firstFrames[i]) }
    fun endUs(frame: Int): Long = segmentAt(frame).let { i -> firstTimes[i] + segments[i].beginUs(frame - firstFrames[i] + 1) }

    /** The time of a marker: where this frame starts, or the end for the frame count. */
    fun markerUs(at: Int): Long = if (at == frameCount) durationUs else startUs(at)

    /** The frame on screen at this time. */
    fun frameAt(timeUs: Long): Int {
        val found = firstTimes.binarySearch(timeUs.coerceIn(0, durationUs - 1))
        val i = if (found >= 0) found else -found - 2
        return firstFrames[i] + segments[i].indexAt(timeUs.coerceIn(0, durationUs - 1) - firstTimes[i])
    }

    fun isKeyframe(frame: Int): Boolean = sourceFrame(frame).run { source.index.isKeyframe(this.frame) }

    fun keyframeBefore(frame: Int): Int? = (segmentAt(frame) downTo 0).firstNotNullOfOrNull { keyframeIn(it, frame, before = true) }
    fun keyframeAfter(frame: Int): Int? = (segmentAt(frame)..segments.lastIndex).firstNotNullOfOrNull { keyframeIn(it, frame, before = false) }

    /** The nearest keyframe of this segment that is seen before or after this frame. */
    private fun keyframeIn(segment: Int, frame: Int, before: Boolean): Int? {
        val s = segments[segment]
        // A picture that stays has nothing to go to.
        if (s.motion.still != null) return null
        val index = s.source.index
        val lower = before != s.motion.reversed
        val from = when {
            frame in framesOf(segment) -> sourceFrame(frame).frame
            lower -> s.frames.last + 1
            else -> s.frames.first - 1
        }
        return (if (lower) index.keyframeBefore(from) else index.keyframeAfter(from))?.takeIf { it in s.frames }?.let { frameOf(segment, it) }
    }

    fun cutBefore(frame: Int): Int? = cuts.lastOrNull { it < frame }
    fun cutAfter(frame: Int): Int? = cuts.firstOrNull { it > frame }

    /** These frames as segments of their own. */
    fun slice(range: IntRange): List<Segment> = segments.mapIndexedNotNull { i, s ->
        val own = framesOf(i)
        val from = maxOf(range.first, own.first)
        val to = minOf(range.last, own.last)
        if (from > to) null
        else if (s.motion.reversed) s.copy(frames = s.frames.last - (to - own.first)..s.frames.last - (from - own.first))
        else s.copy(frames = s.frames.first + from - own.first..s.frames.first + to - own.first)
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
    override fun toString() = segments.joinToString(prefix = "Timeline(", postfix = ")") { listOfNotNull(it.frames, it.effects.names.takeUnless { _ -> it.effects.isNone }, it.speed.label.takeUnless { _ -> it.speed.isNormal }, it.motion.names.takeUnless { _ -> it.motion.isUsual }).joinToString(" ") }

    companion object {
        /** Neighbors that continue each other in the same source with the same effects and motion become one segment, as there is no cut between them. */
        fun of(segments: List<Segment>): Timeline {
            require(segments.isNotEmpty()) { "no segments" }
            val joined = mutableListOf<Segment>()
            for (s in segments) {
                val before = joined.lastOrNull()
                val fits = before != null && before.source == s.source && before.effects == s.effects && before.motion == s.motion && s.motion.holdUs == 0L
                if (fits && !s.motion.reversed && before.frames.last + 1 == s.frames.first) joined[joined.lastIndex] = before.copy(frames = before.frames.first..s.frames.last)
                else if (fits && s.motion.reversed && before.frames.first - 1 == s.frames.last) joined[joined.lastIndex] = before.copy(frames = s.frames.first..before.frames.last)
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
