// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

/** The marked frames with the start marker moved. Set past the end marker, the two swap places. */
fun IntRange.withStart(frame: Int): IntRange = if (frame <= last) frame..last else last..frame

/** The marked frames with the end marker moved. Set before the start marker, the two swap places. */
fun IntRange.withEnd(frame: Int): IntRange = if (frame >= first) first..frame else frame..first

/**
 * What the user sees while editing: the timeline, the part between the markers (both ends included) and
 * the current frame. Never changes; every operation returns a new one.
 */
data class Draft(val timeline: Timeline, val marked: IntRange = timeline.all, val frame: Int = 0) {
    init {
        require(frame in timeline.all && !marked.isEmpty() && marked.first >= 0 && marked.last <= timeline.lastFrame) {
            "bad frame $frame or markers $marked"
        }
    }

    val allMarked: Boolean get() = marked == timeline.all
    val markedSegments: List<Segment> get() = timeline.slice(marked)

    fun goTo(frame: Int) = copy(frame = frame.coerceIn(timeline.all))
    fun markStart() = copy(marked = marked.withStart(frame))
    fun markEnd() = copy(marked = marked.withEnd(frame))
    fun markAll() = copy(marked = timeline.all)

    /** Without the marked part, at the frame that followed it. Null if that is the whole video. */
    fun deleteMarked(): Draft? = timeline.without(marked)?.let { Draft(it, frame = marked.first.coerceAtMost(it.lastFrame)) }

    /** Only the marked part. */
    fun keepMarked(): Draft =
        Draft(Timeline.of(markedSegments), frame = (frame - marked.first).coerceIn(0, marked.last - marked.first))

    /** With [parts] in front of the current frame, which moves to the first inserted one. */
    fun insert(parts: List<Segment>): Draft = insertAt(frame, parts)

    /** With [parts] after the end. Stays at the current frame. */
    fun append(parts: List<Segment>): Draft = insertAt(timeline.frameCount, parts).copy(frame = frame)

    private fun insertAt(at: Int, parts: List<Segment>): Draft {
        val result = timeline.withInserted(parts, at)
        val added = result.frameCount - timeline.frameCount
        val marks = when {
            allMarked -> result.all
            at <= marked.first -> marked.first + added..marked.last + added
            at <= marked.last -> marked.first..marked.last + added
            else -> marked
        }
        return Draft(result, marks, at)
    }

    /** With the current segment moved this many places later, or earlier if negative. Null if it cannot. */
    fun moveSegment(places: Int): Draft? {
        val from = timeline.segmentAt(frame)
        val to = from + places
        if (places == 0 || to !in timeline.segments.indices) return null
        // Neighbors may become one segment, so the new position is counted in frames.
        val before = timeline.segments.toMutableList().apply { removeAt(from) }.take(to).sumOf { it.frames.count() }
        val offset = frame - timeline.framesOf(from).first
        return Draft(timeline.withMoved(from, to), frame = before + offset)
    }
}

/** A draft with the ones before it, for undo, and the ones undone, for redo. */
data class History(val present: Draft, val past: List<Draft> = emptyList(), val future: List<Draft> = emptyList()) {
    /** Moves the current frame or the markers, which needs no undo step. */
    fun look(draft: Draft): History {
        require(draft.timeline == present.timeline)
        return copy(present = draft)
    }

    /** A change to the timeline itself. */
    fun edit(draft: Draft): History =
        if (draft.timeline == present.timeline) copy(present = draft)
        else History(draft, (past + present).takeLast(LIMIT))

    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    fun undo(): History = if (canUndo) History(past.last(), past.dropLast(1), listOf(present) + future) else this
    fun redo(): History = if (canRedo) History(future.first(), past + present, future.drop(1)) else this

    /** Every video that is still needed. */
    val sources: Set<Footage>
        get() = (past + present + future).flatMapTo(LinkedHashSet()) { d -> d.timeline.segments.map { it.source } }

    private companion object {
        const val LIMIT = 100
    }
}
