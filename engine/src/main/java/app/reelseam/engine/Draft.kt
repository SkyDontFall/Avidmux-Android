// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Two points in time, each at the start of a frame, or after the last one. The marked part goes from [start] up to
 * [end]: the frame at the end marker is not part of it. Both at the same place mark nothing.
 */
data class Markers(val start: Int, val end: Int) {
    init {
        require(start in 0..end) { "bad markers $start and $end" }
    }

    /** The marked frames. */
    val frames: IntRange get() = start..<end
    val isEmpty: Boolean get() = start == end

    /** With the start marker moved. Set past the end marker, the two swap places. */
    fun withStart(at: Int) = if (at <= end) Markers(at, end) else Markers(end, at)

    /** With the end marker moved. Set before the start marker, the two swap places. */
    fun withEnd(at: Int) = if (at >= start) Markers(start, at) else Markers(at, start)
}

/** A frame of the edit with a name. It stays with its frame, and goes away with it. */
data class NamedMarker(val frame: Int, val name: String)

/** The chapters of these parts, which are played one after the other, as named markers. */
fun List<Segment>.chapterMarkers(): List<NamedMarker> {
    val whole = Timeline.of(this)
    var before = 0
    return flatMap { part ->
        val index = part.source.index
        val first = before - part.frames.first
        before += part.frames.count()
        part.source.info.chapters.mapIndexedNotNull { i, chapter ->
            // Files round these times, so that one can be just before its frame.
            val frame = index.frameAt((chapter.startUs + 1000).coerceAtLeast(0))
            // An unnamed one at the start only fills the time up to the first one.
            val name = chapter.name.replace('\n', ' ').trim().ifEmpty { if (i == 0 && frame == 0) return@mapIndexedNotNull null else "Chapter ${i + 1}" }
            NamedMarker(first + frame, name).takeIf { frame in part.frames && chapter.startUs < index.durationUs }
        }.distinctBy { it.frame }
    }.filter { it.frame in whole.all }
}

/** Whether an edit with this many frames can have these: at most one for each frame, in order, and each with a name. */
internal fun List<NamedMarker>.fit(frames: Long): Boolean =
    all { it.frame in 0..<frames && it.name.isNotBlank() } && zipWithNext().all { (a, b) -> a.frame < b.frame }

/**
 * What the user sees while editing: the timeline, the markers, the current frame, the audio tracks of the result and
 * the named markers. While the user has not changed the audio tracks, [sound] is null and they follow the main video, and
 * while [subtitles] is null, the result has all that the videos have. Without a [canvas], the size of the result follows the
 * main video, and without a [rate], all frames keep their times. With [sdr], a main video with
 * HDR gets normal colors. The [layers] lie over the timeline, the lowest first, at times of the edit: like added sounds, they stay there when a cut
 * makes the edit shorter. The [beats] are times of the edit too.
 * The position is where the current frame starts or, with [atEnd], after the last frame, which is then the current one.
 * Never changes; every operation returns a new one.
 */
data class Draft(
    val timeline: Timeline, val markers: Markers = Markers(0, timeline.frameCount), val frame: Int = 0,
    val sound: List<SoundTrack>? = null, val named: List<NamedMarker> = emptyList(),
    val subtitles: List<SubtitleTrack>? = null, val canvas: PictureSize? = null,
    val rate: FrameRate? = null, val sdr: Boolean = false, val atEnd: Boolean = false,
    val layers: List<LayerTrack> = emptyList(), val beats: Beats? = null,
) {
    init {
        require(!atEnd || frame == timeline.lastFrame) { "frame $frame is not the end" }
        require(frame in timeline.all && markers.end <= timeline.frameCount) { "bad frame $frame or $markers" }
        require(named.fit(timeline.frameCount.toLong())) { "bad named markers $named" }
        require(layers.size <= LayerTrack.MOST) { "too many layer tracks" }
    }

    /** Whether both hold the same work, wherever the two markers and the current frame are. */
    fun sameEdit(other: Draft?): Boolean =
        timeline == other?.timeline && sound == other.sound && named == other.named && subtitles == other.subtitles && canvas == other.canvas && rate == other.rate && sdr == other.sdr &&
            layers == other.layers && beats == other.beats

    /**
     * What only an encoder can make of the pictures, for the user: transitions and layers.
     */
    val mixes: List<String> get() = listOfNotNull("transitions".takeIf { exportSegments.any { it.transition != null } }, "layers".takeIf { layers.any { !it.hidden && it.layers.isNotEmpty() } })

    /**
     * The finished pictures, or null for an edit that changes none: that one keeps its frames as they are. Their size is
     * [canvas], or what the effects leave of the main video where it is used first.
     */
    fun output(main: Footage): OutputPicture? {
        val converts = if (main.info.isHdr) sdr else timeline.segments.any { it.source.info.isHdr }
        if (canvas == null && !converts && timeline.segments.all { it.effects.isNone && it.transition == null } && layers.all { it.hidden || it.layers.isEmpty() }) return null
        return OutputPicture(main, canvas ?: usualSize(main), if (converts && main.info.isHdr) Conversion.Video else Conversion.None)
    }

    /**
     * The same for a re-encoded export whose own main video is [part]. Without effects, that one would decide about the size and the
     * turn, which belong to the whole edit with its [main] video.
     */
    fun exportOutput(main: Footage, part: Footage): OutputPicture? =
        output(main) ?: OutputPicture(main, usualSize(main)).takeIf { it.size != Effects.NONE.sizeOf(part.info) }

    /** The size of the result while the user has not chosen one. */
    fun usualSize(main: Footage): PictureSize = timeline.segments.firstOrNull { it.source == main }?.effects.let { (it ?: Effects.NONE).sizeOf(main.info) }

    /**
     * Makes a step in places, see [Timeline]: [change] gets this draft with all its numbers as places. Then come the transitions that still
     * fit, and the numbers go back to the frames that show the same.
     */
    private fun inPlaces(change: Draft.() -> Draft?): Draft? {
        val before = copy(timeline = timeline.apart, markers = markers.moved(timeline::placeOfMarker), frame = timeline.placeOf(frame),
            named = named.inOrder(timeline.apart.frameCount, timeline::placeOf))
        val after = before.change() ?: return null
        val now = after.timeline.together
        // Several frames of a transition can be one place. If nothing moved, they stay what they were.
        if (now.frameCount == timeline.frameCount && after.markers == before.markers && after.frame == before.frame && after.named == before.named)
            return after.copy(timeline = now, markers = markers, frame = frame, named = named)
        return after.copy(timeline = now, markers = after.markers.moved(now::markerAtPlace), frame = now.frameAtPlace(after.frame), named = after.named.inOrder(now.frameCount, now::frameAtPlace))
    }

    private fun Markers.moved(to: (Int) -> Int) = Markers(to(start), to(end))

    /** With other numbers. If two get the same one, the second goes to the next frame. */
    private fun List<NamedMarker>.inOrder(count: Int, to: (Int) -> Int): List<NamedMarker> {
        var next = 0
        return map { it.copy(frame = to(it.frame)) }.sortedBy { it.frame }.map { marker -> marker.copy(frame = maxOf(marker.frame, next)).also { next = it.frame + 1 } }.filter { it.frame < count }
    }

    /**
     * With this transition from the segment before number [segment] to that one, or without any. Null if it is longer than
     * [Timeline.longestTransitionUs]. Steps that leave no room for a transition, or give one of its segments another neighbor, remove it.
     */
    fun withTransition(segment: Int, transition: Transition?): Draft? {
        if (transition != null && transition.lengthUs > (timeline.longestTransitionUs(segment) ?: 0)) return null
        return inPlaces { copy(timeline = timeline.withTransition(segment, transition)) }
    }

    /** With the layers of one track changed, in any order. Null if the track is locked, or if two of them would be there at once. */
    fun withLayers(track: Int, change: (List<Layer>) -> List<Layer>): Draft? {
        val old = layers[track]
        val new = change(old.layers).sortedBy { it.startUs }
        return if (old.locked || !new.follow()) null else copy(layers = layers.mapIndexed { i, t -> if (i == track) t.copy(layers = new) else t })
    }

    /** With the effects of these frames changed, as far as they come from the video [only]. */
    fun withEffects(frames: IntRange, only: Footage? = null, change: (Segment) -> Effects): Draft = changed(frames, only) { it.copy(effects = change(it)) }

    private fun changed(frames: IntRange, only: Footage?, change: (Segment) -> Segment): Draft {
        val places = timeline.placesOf(frames)
        return inPlaces { copy(timeline = timeline.changed(places, only, change)) }!!
    }

    /**
     * With these frames played at another speed, as far as they come from the video [only]. With another [toPercent], each segment
     * among them gets a ramp: it is played from the one speed to the other.
     */
    fun withSpeed(frames: IntRange, only: Footage?, percent: Int, toPercent: Int = percent, keepsPitch: Boolean = true): Draft = withMotion(frames, only) { s ->
        val speed = if (percent == toPercent) Speed.of(percent, keepsPitch) else {
            val index = s.source.index
            // A ramp belongs to the source, and that is played the other way round.
            val (from, to) = if (s.motion.reversed) toPercent to percent else percent to toPercent
            Speed(from, keepsPitch, Ramp(to, index.startUs(s.frames.first), index.endUs(s.frames.last)))
        }
        s.motion.copy(speed = speed)
    }

    /** With these frames played in another way. A frozen frame stays as it is. */
    fun withMotion(frames: IntRange, only: Footage?, change: (Segment) -> Motion): Draft =
        changed(frames, only) { if (it.motion.holdUs > 0) it else it.copy(motion = change(it)) }

    /**
     * With the picture of the current frame shown for this long. Either the sound pauses, and what follows comes later. Or it goes on, and
     * the picture goes on at the place where the sound is then, at the latest at the end of the segment. That needs a part that is played forwards.
     */
    fun freeze(lengthUs: Long, soundGoesOn: Boolean): Draft? {
        val at = timeline.segmentAt(frame)
        val segment = timeline.segments[at]
        val shown = timeline.sourceFrame(frame).frame
        if (!soundGoesOn) return insert(listOf(segment.copy(frames = shown..shown, motion = Motion(holdUs = lengthUs), transition = null)))
        if (!segment.motion.isForward) return null
        val end = timeline.startUs(frame) + lengthUs
        val last = timeline.framesOf(at).last.let { if (timeline.endUs(it) <= end) it else timeline.frameAt(end - 1) }
        return withMotion(frame..last, null) { it.motion.copy(still = shown) }
    }

    /**
     * The frame rate of an export, or null if all its frames keep their times. Faster parts would have more frames in a second
     * than many players can show, so then the result gets the usual rate of the main video. So it does with a frozen frame, as some players do not like one
     * frame that stays for seconds.
     */
    fun exportRate(main: Footage): FrameRate? =
        rate ?: if (exportSegments.none { it.speed.isFast || it.motion.holdUs > 0 }) null else FrameRate.near(main.index.run { count * 1e6 / durationUs })

    /** The subtitle tracks of the result. */
    val subtitleTracks: List<SubtitleTrack> get() = subtitles ?: SubtitleTrack.allOf(timeline.segments)

    /** With the subtitle tracks changed. */
    fun withSubtitles(change: (List<SubtitleTrack>) -> List<SubtitleTrack>): Draft {
        val before = subtitleTracks
        val after = change(before)
        return if (after == before) this else copy(subtitles = after)
    }

    /** The segments of which something is among these frames, as far as they come from the video [only]: their first and last frame there. */
    private fun partsOf(frames: IntRange, only: Footage?): List<IntRange> = (timeline.segmentAt(frames.first)..timeline.segmentAt(frames.last))
        .filter { only == null || timeline.segments[it].source == only }
        .map { i -> timeline.framesOf(i).run { maxOf(first, frames.first)..minOf(last, frames.last) } }

    /** The fade at the start of the first of these segments, or at the end of the last one. */
    fun fadeOf(frames: IntRange, only: Footage?, isIn: Boolean): Fade? = fadingSegment(frames, only, isIn)?.run { if (isIn != motion.reversed) effects.fadeIn else effects.fadeOut }

    /** How long that takes in the edited video. */
    fun fadeUs(frames: IntRange, only: Footage?, isIn: Boolean): Long? = fadeOf(frames, only, isIn)?.let { fade ->
        fadingSegment(frames, only, isIn)!!.run { abs(timeAt(fade.endUs.toDouble()) - timeAt(fade.startUs.toDouble())).roundToLong() }
    }

    private fun fadingSegment(frames: IntRange, only: Footage?, isIn: Boolean): Segment? = partsOf(frames, only).run { if (isIn) firstOrNull() else lastOrNull() }
        ?.let { timeline.segments[timeline.segmentAt(it.first)] }

    /**
     * With such a fade, instead of all that these segments have there. The first or last frame is only the color. A fade takes
     * no longer than its segment, whose speed counts, and none at all for a length of 0 or a segment with a single frame.
     */
    fun withFade(frames: IntRange, only: Footage?, isIn: Boolean, lengthUs: Long, color: Int): Draft {
        val sound = fadeOf(frames, only, isIn)?.sound ?: true
        val without = withEffects(frames, only) { if (isIn != it.motion.reversed) it.effects.copy(fadeIn = null) else it.effects.copy(fadeOut = null) }
        val part = without.partsOf(frames, only).run { if (isIn) firstOrNull() else lastOrNull() } ?: return without
        return without.withEffects(part) { segment ->
            val index = segment.source.index
            val first = index.startUs(segment.frames.first)
            val last = index.startUs(segment.frames.last)
            val atStart = isIn != segment.motion.reversed
            // From the first or the last frame, as far as the user wants it in the edited video.
            val near = segment.timeAt((if (atStart) first else last).toDouble())
            val far = segment.placeAt((if (isIn) near + lengthUs else near - lengthUs).coerceIn(0.0, segment.durationUs.toDouble())).roundToLong()
            val length = minOf(abs(far - if (atStart) first else last), last - first)
            when {
                length <= 0 || segment.motion.still != null -> segment.effects
                atStart -> segment.effects.copy(fadeIn = Fade(first, first + length, color, sound))
                else -> segment.effects.copy(fadeOut = Fade(last - length, last, color, sound))
            }
        }
    }

    /** With that fade fading the videos' own sound too, or not. */
    fun withFadeSound(frames: IntRange, only: Footage?, isIn: Boolean, sound: Boolean): Draft {
        val part = partsOf(frames, only).run { if (isIn) firstOrNull() else lastOrNull() } ?: return this
        return withEffects(part) { s ->
            if (isIn != s.motion.reversed) s.effects.copy(fadeIn = s.effects.fadeIn?.copy(sound = sound)) else s.effects.copy(fadeOut = s.effects.fadeOut?.copy(sound = sound))
        }
    }

    /** With a slow movement in each of these segments, from its first to its last frame, or without any. */
    fun withZoom(frames: IntRange, only: Footage?, start: ZoomPart, end: ZoomPart): Draft = withEffects(frames, only) { segment ->
        val index = segment.source.index
        val (from, to) = if (segment.motion.reversed) end to start else start to end
        val zoom = if (start == ZoomPart.ALL && end == ZoomPart.ALL) null else Zoom(from, to, index.startUs(segment.frames.first), index.startUs(segment.frames.last))
        segment.effects.copy(zoom = zoom)
    }

    /** The audio tracks of the result. Empty means no sound. */
    fun soundTracks(main: Footage): List<SoundTrack> =
        sound ?: SoundTrack.allOf(soundModel(main, timeline.segments).info.audio) { SoundFrom.Videos(it) }

    /** With the audio tracks changed. */
    fun withSound(main: Footage, change: (List<SoundTrack>) -> List<SoundTrack>): Draft {
        val before = soundTracks(main)
        val after = change(before)
        return if (after == before) this else copy(sound = after)
    }

    /** Where the position line is. */
    val positionUs: Long get() = if (atEnd) timeline.durationUs else timeline.startUs(frame)

    val allMarked: Boolean get() = markers.start == 0 && markers.end == timeline.frameCount
    /** Empty if nothing is marked. */
    val markedSegments: List<Segment> get() = timeline.slice(markers.frames)

    /** What an export holds: the marked part, or everything if nothing is marked. */
    val exportFrames: IntRange get() = if (markers.isEmpty) timeline.all else markers.frames
    /** Without the splits of the user, which are no cuts: a copy could not begin at most of them. */
    val exportSegments: List<Segment> get() {
        val part = timeline.part(exportFrames)
        if (part.none { it.split }) return part
        return part.map { it.copy(split = false) }.let { if (it.overlaps) it else Timeline.of(it).segments }
    }
    val exportStartUs: Long get() = timeline.startUs(exportFrames.first)
    /** The layers over it, or null if there are none. */
    val exportLayers: LayersOver? get() = if (layers.all { it.layers.isEmpty() }) null else LayersOver(layers, timeline, exportFrames)

    /** The named markers in what an export holds, as chapters. With a [plan], its times count. */
    fun exportChapters(plan: CopyPlan? = null): List<Chapter> = named.filter { it.frame in exportFrames }.mapNotNull {
        val at = if (plan == null) timeline.startUs(it.frame) - exportStartUs else plan.placeOf(it.frame - exportFrames.first)
        at?.let { us -> Chapter(us, it.name) }
    }.distinctBy { it.startUs }

    /** The added audio files in use. */
    val addedSounds: List<AddedSound> get() = sound.orEmpty().mapNotNull { (it.from as? SoundFrom.Added)?.file }.distinct()

    fun goTo(frame: Int) = copy(frame = frame.coerceIn(timeline.all), atEnd = false)
    fun goToEnd() = copy(frame = timeline.lastFrame, atEnd = true)

    /** At the end, the last frame counts, as nothing comes after the end. The position goes to the marker. */
    fun markStart() = copy(markers = markers.withStart(frame), atEnd = false)

    /** On the last frame, the end marker goes to the end of the video, as no frame starts there. */
    fun markEnd() = copy(markers = markers.withEnd(if (frame == timeline.lastFrame) timeline.frameCount else frame))
    fun markAll() = copy(markers = Markers(0, timeline.frameCount))

    /** With this name at the current frame, instead of the one it may have. */
    fun withName(name: String): Draft =
        copy(named = (named.filter { it.frame != frame } + NamedMarker(frame, name.trim())).sortedBy { it.frame })

    /** With a named marker at each of these starts of scenes, except where one is already. */
    fun withScenes(starts: List<Int>): Draft {
        val taken = named.map { it.frame }.toSet()
        val used = named.map { it.name }.toSet()
        val names = generateSequence(1) { it + 1 }.map { "Scene $it" }.filter { it !in used }.iterator()
        return copy(named = (named + starts.filter { it !in taken }.map { NamedMarker(it, names.next()) }).sortedBy { it.frame })
    }

    fun withoutName(marker: NamedMarker): Draft = copy(named = named - marker)
    fun renamed(marker: NamedMarker, name: String): Draft = copy(named = named.map { if (it == marker) it.copy(name = name.trim()) else it })

    /** Without the marked part, at the frame that followed it. Null if nothing is marked, or everything. */
    fun deleteMarked(): Draft? = inPlaces { without(markers.frames) }

    /** The segment that the user has chosen by going to it, or null if there is only one, or if the markers say what is meant. */
    val chosenSegment: Int? get() = if (allMarked && timeline.segments.size > 1) timeline.segmentAt(frame) else null

    /** Without the chosen segment, at the frame that followed it. Null if none is chosen. */
    fun deleteSegment(): Draft? = chosenSegment?.let { segment -> inPlaces { without(timeline.framesOf(segment)) } }

    private fun without(gone: IntRange): Draft? {
        if (gone.isEmpty()) return null
        return timeline.without(gone)?.let { rest ->
            copy(timeline = rest, markers = Markers(0, rest.frameCount), frame = gone.first.coerceAtMost(rest.lastFrame), atEnd = false, named = named.moved {
                when {
                    it < gone.first -> it
                    it > gone.last -> it - gone.count()
                    else -> null
                }
            })
        }
    }

    /** The frames that lie wholly in this time of the edit, in microseconds. Empty if there are none. */
    fun framesWithin(timesUs: LongRange): IntRange {
        if (timesUs.isEmpty()) return IntRange.EMPTY
        val first = timeline.frameAt(timesUs.first).let { if (timeline.startUs(it) < timesUs.first) it + 1 else it }
        val last = timeline.frameAt(timesUs.last).let { if (timeline.endUs(it) > timesUs.last + 1) it - 1 else it }
        return first..last
    }

    /**
     * Without all these frames, which do not overlap and are in order, as one change. The current frame stays with what it shows,
     * or goes to what follows. Null if nothing would go, or everything.
     */
    fun deleteAll(gone: List<IntRange>): Draft? {
        val frames = gone.filter { !it.isEmpty() }
        require(frames.zipWithNext().all { (a, b) -> a.last < b.first } && frames.all { it.first >= 0 && it.last <= timeline.lastFrame }) { "bad parts $gone" }
        val parts = frames.map { timeline.placesOf(it) }.filter { !it.isEmpty() }
        return if (parts.isEmpty()) null else inPlaces { deletePlaces(parts) }
    }

    private fun deletePlaces(parts: List<IntRange>): Draft? {
        val rest = parts.asReversed().fold(timeline as Timeline?) { t, part -> t?.without(part) } ?: return null
        fun before(frame: Int) = parts.filter { it.last < frame }.sumOf { it.count() }
        fun moved(frame: Int): Int? = if (parts.any { frame in it }) null else frame - before(frame)
        // In a part that goes, the frame after it.
        val now = moved(frame) ?: parts.first { frame in it }.first.let { it - before(it) }
        return copy(timeline = rest, markers = Markers(0, rest.frameCount), frame = now.coerceIn(0, rest.lastFrame), atEnd = false, named = named.moved(::moved))
    }

    /** Not where a segment starts already, or at the end. */
    val canSplit: Boolean get() = !atEnd && timeline.framesOf(timeline.segmentAt(frame)).first < frame

    /** With the segment in two, the second one from the current frame on. Everything is marked then, so that a segment can be chosen. Null if that cannot be. */
    fun split(): Draft? = if (canSplit) inPlaces { copy(timeline = timeline.splitAt(frame), markers = Markers(0, timeline.frameCount)) } else null

    /** Only the marked part. Null if nothing is marked. */
    fun keepMarked(): Draft? = inPlaces {
        val kept = markers.frames
        if (kept.isEmpty()) return@inPlaces null
        val rest = Timeline.of(markedSegments).apart
        copy(timeline = rest, markers = Markers(0, rest.frameCount), frame = frame.coerceIn(kept) - kept.first, atEnd = false, named = named.moved { if (it in kept) it - kept.first else null })
    }

    /** With [parts], which have these [names], in front of the current frame, which moves to the first inserted one. */
    fun insert(parts: List<Segment>, names: List<NamedMarker> = emptyList()): Draft = insertAt(frame, parts, names)

    /** With [parts], which have these [names], after the end. Stays at the current frame. */
    fun append(parts: List<Segment>, names: List<NamedMarker> = emptyList()): Draft = insertAt(timeline.frameCount, parts, names).copy(frame = frame)

    private fun insertAt(at: Int, parts: List<Segment>, names: List<NamedMarker>): Draft {
        val place = timeline.placeOfMarker(at)
        return inPlaces { insertAtPlace(place, parts, names) }!!
    }

    private fun insertAtPlace(at: Int, parts: List<Segment>, names: List<NamedMarker>): Draft {
        val result = timeline.withInserted(parts, at)
        val added = result.frameCount - timeline.frameCount
        val marks = when {
            allMarked -> Markers(0, result.frameCount)
            at <= markers.start -> Markers(markers.start + added, markers.end + added)
            at < markers.end -> Markers(markers.start, markers.end + added)
            else -> markers
        }
        val all = named.moved { if (it < at) it else it + added } + names.map { it.copy(frame = it.frame + at) }
        return copy(timeline = result, markers = marks, frame = at, atEnd = false, named = all.sortedBy { it.frame })
    }

    /** With the current segment moved this many places later, or earlier if negative. Null if it cannot. */
    fun moveSegment(places: Int): Draft? {
        val from = timeline.segmentAt(frame)
        val to = from + places
        if (places == 0 || to !in timeline.segments.indices) return null
        return moveSegment(from, timeline.framesOf(to).run { if (places > 0) last + 1 else first })
    }

    /**
     * With this segment in front of frame [at], counted as it is now; the frame count means after the end. A segment that
     * goes on across that place is split. Null if nothing would change.
     */
    fun moveSegment(segment: Int, at: Int): Draft? = timeline.placeOfMarker(at).let { place -> inPlaces { moveToPlace(segment, place) } }

    private fun moveToPlace(segment: Int, at: Int): Draft? {
        val moving = timeline.framesOf(segment)
        if (at in moving.first..moving.last + 1) return null
        val first = if (at > moving.last) at - moving.count() else at
        fun moved(frame: Int): Int {
            if (frame in moving) return first + frame - moving.first
            val without = if (frame > moving.last) frame - moving.count() else frame
            return if (without >= first) without + moving.count() else without
        }
        val rest = timeline.without(moving)!! // there is something at that place
        val result = rest.withInserted(timeline.slice(moving), first)
        return copy(timeline = result, markers = Markers(0, result.frameCount), frame = moved(frame), atEnd = false, named = named.moved(::moved))
    }

    /** At the frames that [to] says, without those where it says null. */
    private fun List<NamedMarker>.moved(to: (Int) -> Int?): List<NamedMarker> =
        mapNotNull { marker -> to(marker.frame)?.let { marker.copy(frame = it) } }.sortedBy { it.frame }
}

/** A draft with the ones before it, for undo, and the ones undone, for redo. */
data class History(val present: Draft, val past: List<Draft> = emptyList(), val future: List<Draft> = emptyList()) {
    /** Moves the current frame or the markers, which needs no undo step. */
    fun look(draft: Draft): History {
        require(draft.sameEdit(present))
        return copy(present = draft)
    }

    /** A change to the timeline, its effects, the size of the result, the sound, the named markers, the layers or the beats. */
    fun edit(draft: Draft): History =
        if (draft.sameEdit(present)) copy(present = draft)
        else History(draft, (past + present).takeLast(LIMIT))

    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    fun undo(): History = if (canUndo) History(past.last(), past.dropLast(1), listOf(present) + future) else this
    fun redo(): History = if (canRedo) History(future.first(), past + present, future.drop(1)) else this

    /** Every video that is still needed. */
    val sources: Set<Footage>
        get() = (past + present + future).flatMapTo(LinkedHashSet()) { d -> d.timeline.segments.map { it.source } + d.layers.videos.map { it.source } }

    /** Every added audio file that is still needed. */
    val sounds: Set<AddedSound>
        get() = (past + present + future).flatMapTo(LinkedHashSet()) { it.addedSounds }

    private companion object {
        const val LIMIT = 100
    }
}
