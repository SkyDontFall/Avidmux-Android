// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

/**
 * An edited video: segments played one after the other. Never changes; every operation returns a new one.
 * Frames and times here count from the start of the edited video, unless they say "source".
 *
 * In a transition, two segments are seen at once. Its frames belong to the segment that ends, so each frame of the edit still belongs to
 * exactly one segment. That leaves frames without a number of their own. A *place* counts all frames of all segments instead, whether
 * they are in a transition or not. Edit steps count in places: see [apart].
 */
class Timeline private constructor(val segments: List<Segment>, private val overlaps: Boolean = true) {
    private val firstTimes = if (overlaps) segments.beginsUs() else segments.runningFold(0L) { at, s -> at + s.durationUs }.toLongArray()
    private val firstPlaces = segments.runningFold(0) { at, s -> at + s.count }.toIntArray()

    /** The times of the frames of the transition after each segment. */
    private val mixed = segments.indices.map { i -> overlapUs(i + 1).let { if (it == 0L) NO_TIMES else seen(i + 1, it, transitionTimes(segments[i], segments[i + 1], it)) } }

    /** Of the times of a transition to this segment, those that [part] does not leave out. */
    private fun seen(segment: Int, lengthUs: Long, times: LongArray): LongArray {
        if (segments.first().skipUs == 0L && segments.last().dropUs == 0L) return times
        val begin = firstTimes[segment]
        return times.filterIndexed { n, it -> begin + (times.getOrNull(n + 1) ?: lengthUs) > NEAR_US / 2 && begin + it < firstTimes.last() - NEAR_US / 2 }.toLongArray()
    }

    /** The frames of each segment that are seen alone, counted in the segment. */
    private val alone = segments.indices.map { i ->
        val s = segments[i]
        val from = overlapUs(i)
        val to = s.durationUs - overlapUs(i + 1)
        val first = if (from == 0L) 0 else s.indexAt(from).let { if (s.beginUs(it + 1) - from < NEAR_US) it + 1 else it }
        val last = if (to == s.durationUs) s.count - 1 else s.indexAt(to).let { if (to - s.beginUs(it) < NEAR_US) it - 1 else it }
        // The same for what is seen alone.
        val firstSeen = if (i > 0 || s.skipUs == 0L) first else (first..last).firstOrNull { minOf(s.beginUs(it + 1), to) - s.skipUs > NEAR_US / 2 } ?: (last + 1)
        val lastSeen = if (i < segments.lastIndex || s.dropUs == 0L) last else (last downTo first).firstOrNull { firstTimes[i] + maxOf(s.beginUs(it), from) < firstTimes.last() - NEAR_US / 2 } ?: (first - 1)
        firstSeen..lastSeen
    }
    private val firstFrames = segments.indices.runningFold(0) { at, i -> at + alone[i].count() + mixed[i].size }.toIntArray()

    val frameCount: Int = firstFrames.last()
    val lastFrame: Int = frameCount - 1
    val all: IntRange = 0..lastFrame
    val durationUs: Long = firstTimes.last()

    /** The first frame of every segment except the first one. */
    val cuts: List<Int> = firstFrames.drop(1).dropLast(1)

    /** How long the transition to this segment takes, or 0. */
    private fun overlapUs(segment: Int): Long = if (overlaps) segments.getOrNull(segment)?.transition?.lengthUs ?: 0 else 0

    fun segmentAt(frame: Int): Int {
        require(frame in all) { "bad frame $frame" }
        return firstFrames.lastAtMost(frame)
    }

    /** The first and last frame of a segment, with the transition after it, but not the one before it. */
    fun framesOf(segment: Int): IntRange = firstFrames[segment]..<firstFrames[segment + 1]

    /** When a segment begins, which is where the transition to it begins. */
    fun startUsOf(segment: Int): Long = firstTimes[segment]

    /** Where a frame comes from, and if the edit has an [output] of its own, how its picture gets there, with what is seen of these [layers] over it. */
    fun sourceFrame(frame: Int, output: OutputPicture? = null, layers: List<LayerTrack> = emptyList()): SourceFrame =
        shownFrame(frame, output).let { if (output == null || layers.isEmpty()) it else it.copy(layers = layers.at(startUs(frame))) }

    private fun shownFrame(frame: Int, output: OutputPicture?): SourceFrame {
        val i = segmentAt(frame)
        fun shown(segment: Int, k: Int, mix: Mix? = null) = segments[segment].run { SourceFrame(source, shownAt(k), output?.let { Finish(effects, it) }, mix) }
        val time = mixedAt(i, frame) ?: return shown(i, alone[i].first + frame - firstFrames[i])
        val transition = segments[i + 1].transition!!
        val other = shown(i + 1, segments[i + 1].indexAt(time + ROUNDING_US))
        return shown(i, indexIn(i, time), Mix(transition, time.toDouble() / transition.lengthUs, other))
    }

    /** The time of a frame of this segment in the transition after it, or null if it is before that. */
    private fun mixedAt(segment: Int, frame: Int): Long? = mixed[segment].getOrNull(frame - firstFrames[segment] - alone[segment].count())

    /** Which frame of this segment is seen at this time of the transition after it. */
    private fun indexIn(segment: Int, timeUs: Long): Int = segments[segment].run { indexAt(durationUs - overlapUs(segment + 1) + timeUs + ROUNDING_US) }

    /**
     * What the native side has to know about the frames of a segment: the first and last one seen alone, then for each frame of the transition to
     * it the time in nanoseconds since that began, the number in the segment before and the number in this one.
     */
    internal fun nativeFrames(segment: Int): Pair<IntRange, List<Long>> = alone[segment] to
        if (segment == 0) emptyList() else mixed[segment - 1].flatMap { listOf(it * 1000, indexIn(segment - 1, it).toLong(), segments[segment].indexAt(it + ROUNDING_US).toLong()) }

    // Places

    /** The same segments with each transition only noted, so that no two are seen at once and frames and places are the same. */
    internal val apart: Timeline get() = if (overlaps) Timeline(segments, false) else this

    /** The same with their transitions. */
    internal val together: Timeline get() = if (overlaps) this else Timeline(segments)

    val transitionCount: Int get() = segments.count { it.transition != null }

    /** The place of a frame. In a transition, that is the one of the segment that ends. */
    internal fun placeOf(frame: Int): Int {
        val i = segmentAt(frame)
        return firstPlaces[i] + (mixedAt(i, frame)?.let { indexIn(i, it) } ?: (alone[i].first + frame - firstFrames[i]))
    }

    /** The frame that shows what is at this place, or the first one of several. */
    internal fun frameAtPlace(place: Int): Int {
        val i = firstPlaces.lastAtMost(place)
        val k = place - firstPlaces[i]
        return when {
            k in alone[i] -> firstFrames[i] + k - alone[i].first
            k < alone[i].first -> frameAt(firstTimes[i] + segments[i].beginUs(k) + ROUNDING_US)
            else -> firstFrames[i] + alone[i].count() + mixed[i].indices.first { indexIn(i, mixed[i][it]) >= k || it == mixed[i].lastIndex }
        }
    }

    /** The same for a point between frames, as markers are: the start of a frame, or the end. The start of a segment stays the start of all of it. */
    internal fun placeOfMarker(at: Int): Int = firstFrames.binarySearch(at).let { if (it >= 0) firstPlaces[it] else placeOf(at) }
    internal fun markerAtPlace(place: Int): Int {
        if (place == firstPlaces.last()) return frameCount
        val i = firstPlaces.lastAtMost(place)
        // What the transition before it hides is at its start too, so that markers keep their order.
        return if (place - firstPlaces[i] <= alone[i].first) firstFrames[i] else frameAtPlace(place)
    }

    /** The places of these frames, as far as the edit has them. Empty if all of them show a frame that goes on after them. */
    internal fun placesOf(frames: IntRange): IntRange =
        if (frames.isEmpty()) IntRange.EMPTY else placeOfMarker(frames.first.coerceIn(0, frameCount))..<placeOfMarker(frames.last.coerceAtMost(lastFrame) + 1)

    // Transitions

    /** The longest transition to this segment from the one before it, in microseconds, or null if there can be none. */
    fun longestTransitionUs(segment: Int): Long? {
        if (segment !in 1..segments.lastIndex) return null
        val free = minOf(segments[segment - 1].durationUs - overlapUs(segment - 1), segments[segment].durationUs - overlapUs(segment + 1))
        return (free - Transition.ALONE_US).coerceAtMost(Transition.LONGEST_US).takeIf { it >= Transition.SHORTEST_US }
    }

    /** With this transition to a segment, or none. */
    internal fun withTransition(segment: Int, transition: Transition?): Timeline =
        with(segments.mapIndexed { i, s -> if (i == segment) s.copy(transition = transition) else s })

    // Edit steps

    internal fun with(segments: List<Segment>) = Timeline(joined(segments), overlaps)

    /** With other effects for these frames, as far as they come from the video [only]. Segments that are only partly meant are split. */
    fun withEffects(frames: IntRange, only: Footage? = null, change: (Segment) -> Effects): Timeline = changed(frames, only) { it.copy(effects = change(it)) }

    /** With any other change of these segments. */
    fun changed(frames: IntRange, only: Footage?, change: (Segment) -> Segment): Timeline {
        val places = placesOf(frames)
        return with(
            pieces(0..<places.first) + pieces(places).map { if (only == null || it.source == only) change(it) else it } +
                pieces(places.last + 1..<firstPlaces.last()),
        )
    }

    /** The edited frame that shows this source frame of a segment, or the nearest one the segment has. */
    fun frameOf(segment: Int, sourceFrame: Int): Int {
        val s = segments[segment]
        val frame = sourceFrame.coerceIn(s.frames)
        return frameAtPlace(firstPlaces[segment] + if (s.motion.reversed) s.frames.last - frame else frame - s.frames.first)
    }

    fun startUs(frame: Int): Long {
        val i = segmentAt(frame)
        // The first frame of a part can have begun before it.
        mixedAt(i, frame)?.let { return (firstTimes[i + 1] + it).coerceAtLeast(0) }
        return (firstTimes[i] + maxOf(segments[i].beginUs(alone[i].first + frame - firstFrames[i]), overlapUs(i))).coerceAtLeast(0)
    }
    fun endUs(frame: Int): Long = if (frame == lastFrame) durationUs else startUs(frame + 1)

    /** The time of a marker: where this frame starts, or the end for the frame count. */
    fun markerUs(at: Int): Long = if (at == frameCount) durationUs else startUs(at)

    /** The frame on screen at this time. */
    fun frameAt(timeUs: Long): Int {
        val time = timeUs.coerceIn(0, durationUs - 1)
        val i = firstTimes.lastAtMost(time)
        if (overlapUs(i) > 0 && time < startUs(firstFrames[i])) return firstFrames[i] - mixed[i - 1].count { it > time - firstTimes[i] } - 1
        return firstFrames[i] + segments[i].indexAt(time - firstTimes[i]).coerceIn(alone[i]) - alone[i].first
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
        // In a transition, a keyframe may have no frame of its own, or not one on this side.
        return generateSequence(from) { if (lower) index.keyframeBefore(it) else index.keyframeAfter(it) }.drop(1).takeWhile { it in s.frames }
            .map { frameOf(segment, it) }.firstOrNull { it in framesOf(segment) && if (before) it < frame else it > frame }
    }

    fun cutBefore(frame: Int): Int? = cuts.lastOrNull { it < frame }
    fun cutAfter(frame: Int): Int? = cuts.firstOrNull { it > frame }

    /** These frames as segments of their own, at least one. A transition that is not completely among them is left out. */
    fun slice(range: IntRange): List<Segment> {
        if (range.isEmpty()) return emptyList()
        val places = placesOf(range).let { if (it.isEmpty()) it.first..it.first else it }
        return pieces(places).ifEmpty { return emptyList() }.let(::joined)
    }

    /**
     * These frames as an export has them: the same pictures at the same times. If they begin or end within a transition, both of its segments
     * are there with all of it, and say how much of their time is left out.
     */
    fun part(range: IntRange): List<Segment> {
        if (range.isEmpty() || transitionCount == 0) return slice(range)
        val first = segmentAt(range.first)
        val end = segmentAt(range.last)
        val last = if (mixedAt(end, range.last) == null) end else end + 1
        return (first..last).map { i ->
            val s = segments[i]
            fun aloneAt(frame: Int) = alone[i].first + frame - firstFrames[i]
            val from = if (i > first) 0 else if (mixedAt(i, range.first) == null) aloneAt(range.first) else s.indexAt(s.durationUs - overlapUs(i + 1))
            val to = if (i < last) s.count - 1 else if (last == end) aloneAt(range.last) else s.indexAt(overlapUs(i) - 1)
            s.only(from, to).copy(
                transition = s.transition.takeIf { i > first },
                skipUs = if (i > first) 0 else (startUs(range.first) - firstTimes[i] - s.beginUs(from)).coerceAtLeast(0),
                dropUs = if (i < last) 0 else (firstTimes[i] + s.beginUs(to + 1) - endUs(range.last)).coerceAtLeast(0),
            )
        }
    }

    /** What is seen of it from number [from] to number [to]. */
    private fun Segment.only(from: Int, to: Int) = copy(frames = if (motion.reversed) frames.last - to..frames.last - from else frames.first + from..frames.first + to)

    /** What is at these places. Each piece with the start of a segment has its transition, whether the one before it is there or not. */
    private fun pieces(places: IntRange): List<Segment> = segments.mapIndexedNotNull { i, s ->
        val from = maxOf(places.first, firstPlaces[i]) - firstPlaces[i]
        val to = minOf(places.last + 1, firstPlaces[i + 1]) - 1 - firstPlaces[i]
        when {
            from > to -> null
            from == 0 && to == s.count - 1 -> s
            else -> s.only(from, to).copy(transition = s.transition.takeIf { from == 0 }, split = s.split && from == 0)
        }
    }

    /** After something else than before, so without the transition from that. */
    private fun List<Segment>.elsewhere() = mapIndexed { i, s -> if (i == 0 && s.transition != null) s.copy(transition = null) else s }

    /** Null if nothing would be left. */
    fun without(range: IntRange): Timeline? {
        val places = placesOf(range)
        if (places.isEmpty()) return this
        return (pieces(0..<places.first) + pieces(places.last + 1..<firstPlaces.last()).elsewhere()).let { if (it.isEmpty()) null else with(it) }
    }

    /** With the segment there in two, the second one from this place on. */
    internal fun splitAt(place: Int): Timeline =
        with(pieces(0..<place) + pieces(place..<firstPlaces.last()).mapIndexed { i, s -> if (i == 0) s.copy(split = true) else s })

    /** [parts] go in front of frame [at]; the frame count means after the end. */
    fun withInserted(parts: List<Segment>, at: Int): Timeline {
        require(at in 0..frameCount) { "bad position $at" }
        val place = placeOfMarker(at)
        return with(pieces(0..<place) + parts.elsewhere() + pieces(place..<firstPlaces.last()).elsewhere())
    }

    override fun equals(other: Any?) = other is Timeline && other.segments == segments
    override fun hashCode() = segments.hashCode()
    override fun toString() = segments.joinToString(prefix = "Timeline(", postfix = ")") { listOfNotNull(it.frames, it.effects.names.takeUnless { _ -> it.effects.isNone }, it.speed.label.takeUnless { _ -> it.speed.isNormal }, it.motion.names.takeUnless { _ -> it.motion.isUsual }, it.transition).joinToString(" ") }

    companion object {
        private val NO_TIMES = LongArray(0)

        /** Files round the times of their frames, so that two that are meant to be equal can be this far apart. */
        private const val ROUNDING_US = 1000L

        private fun IntArray.lastAtMost(value: Int) = binarySearch(value).let { if (it >= 0) it else -it - 2 }
        private fun LongArray.lastAtMost(value: Long) = binarySearch(value).let { if (it >= 0) it else -it - 2 }

        fun of(segments: List<Segment>): Timeline = Timeline(joined(segments))

        /** What an export of these shows, frame by frame. They can be a [part], of which nothing is joined. */
        fun ofExport(segments: List<Segment>): Timeline = if (segments.overlaps) Timeline(segments) else of(segments)

        /**
         * Neighbors that continue each other in the same source with the same effects and motion become one segment, as there is no cut between
         * them, unless the user split them. Transitions that no longer fit are left out.
         */
        private tailrec fun joined(segments: List<Segment>): List<Segment> {
            require(segments.isNotEmpty()) { "no segments" }
            val joined = mutableListOf<Segment>()
            for (s in segments) {
                val before = joined.lastOrNull()
                val fits = before != null && !s.split && s.transition == null && before.source == s.source && before.effects == s.effects && before.motion == s.motion && s.motion.holdUs == 0L
                if (fits && !s.motion.reversed && before.frames.last + 1 == s.frames.first) joined[joined.lastIndex] = before.copy(frames = before.frames.first..s.frames.last)
                else if (fits && s.motion.reversed && before.frames.first - 1 == s.frames.last) joined[joined.lastIndex] = before.copy(frames = s.frames.first..before.frames.last)
                else joined += if (before == null && s.split) s.copy(split = false) else s
            }
            val whole = joined.withoutBrokenTransitions()
            // Without one, two more may continue each other.
            return if (whole == joined) joined else joined(whole)
        }

        /** All of one video. */
        fun of(source: Footage): Timeline = of(listOf(source.whole()))
    }
}

/** A frame of a video. With a [finish], what the edit makes of it. In a transition, [mix] says what is seen with it. The [layers] lie over both. */
data class SourceFrame(val source: Footage, val frame: Int, val finish: Finish? = null, val mix: Mix? = null, val layers: LayersAt? = null) {
    /** Width by height of the picture as it is seen. */
    val aspect: Double get() = finish?.output?.size?.aspect ?: source.info.displayAspect

    /** The same without what the segments do to their pictures. */
    fun withoutEffects(): SourceFrame = copy(finish = finish?.copy(effects = Effects.NONE), mix = mix?.run { copy(other = other.withoutEffects()) })
}

fun Footage.whole() = Segment(this, 0..index.lastFrame)
