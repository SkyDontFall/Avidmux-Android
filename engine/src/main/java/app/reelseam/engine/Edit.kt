// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import android.os.ParcelFileDescriptor
import java.io.File
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong

enum class ExportMode { Copy, Reencode }

/** What happens to the sound when the picture is re-encoded. */
enum class Sound { Original, Converted }

/**
 * How players shall show the picture. It is only written into the file; the picture itself stays the same. It is turned
 * clockwise by [turn] degrees more than so far, and seen like that, it is [wide] to [high]. Zeros leave its shape alone.
 */
data class Look(val turn: Int = 0, val wide: Int = 0, val high: Int = 0) {
    init {
        require(turn in 0..270 && turn % 90 == 0 && (wide == 0) == (high == 0) && wide in 0..MOST && high in 0..MOST) { "bad look $this" }
    }

    val isPlain get() = turn == 0 && wide == 0

    companion object {
        const val MOST = 10_000
    }
}

/**
 * What goes into a new file beside picture and sound, as far as its type can hold it: what the main video says about
 * itself without the facts in [leaveOut], [chapters], whose times count from the start of the new file, and [subtitles],
 * where null stands for all that the videos have. [tags] are what the user wrote, by FFmpeg's names, instead of what the main video says there.
 */
data class Extras(
    val leaveOut: Set<Fact> = PRIVATE, val chapters: List<Chapter> = emptyList(), val subtitles: List<SubtitleTrack>? = null, val tags: Map<String, String> = emptyMap(),
) {
    companion object {
        /** What new files do not tell unless the user wants it. */
        val PRIVATE = setOf(Fact.Place)
    }
}

/**
 * A run of frames, first and last included, what is done to their pictures, how they are played, and how they follow what is before them: with a cut if [transition] is null.
 * [split] keeps it apart from a segment before it that it continues, as the user wants them to be two. Exports ignore that: see [Draft.exportSegments].
 * Only what [Timeline.part] makes leaves out [skipUs] at the start of its first segment and [dropUs] at the end of its last one.
 */
data class Segment(
    val source: Footage, val frames: IntRange, val effects: Effects = Effects.NONE, val motion: Motion = Motion.USUAL, val transition: Transition? = null,
    val skipUs: Long = 0, val dropUs: Long = 0, val split: Boolean = false,
) {
    init {
        require(frames.first >= 0 && frames.last < source.index.count && !frames.isEmpty()) { "bad range $frames" }
        require(skipUs >= 0 && dropUs >= 0) { "bad times left out: $skipUs, $dropUs" }
        require((motion.holdUs == 0L || frames.first == frames.last) && (motion.still ?: 0) < source.index.count) { "bad $motion for $frames" }
    }

    val speed: Speed get() = motion.speed
    val count: Int get() = frames.last - frames.first + 1

    /** The number in the source of the frame that is seen as number [k]. */
    fun shownAt(k: Int): Int = motion.still ?: if (motion.reversed) frames.last - k else frames.first + k

    /** When that one begins, counted from the start of the segment. For the [count], how long the segment takes. */
    fun beginUs(k: Int): Long = when {
        k == 0 -> 0
        motion.holdUs > 0 -> motion.holdUs
        else -> timeAt((if (motion.reversed) source.index.startUs(frames.last - k + 1) else source.index.endUs(frames.first + k - 1)).toDouble()).roundToLong()
    }

    /** Which frame is seen at this time. */
    fun indexAt(timeUs: Long): Int {
        if (motion.holdUs > 0) return 0
        val found = source.index.frameAt(placeAt(timeUs.toDouble()).toLong().coerceIn(source.index.startUs(frames.first), source.index.endUs(frames.last) - 1)).coerceIn(frames)
        val k = if (motion.reversed) frames.last - found else found - frames.first
        // Both times are rounded, so the next one may have begun already, or this one not yet.
        return if (k + 1 < count && beginUs(k + 1) <= timeUs) k + 1 else if (beginUs(k) > timeUs) k - 1 else k
    }

    /** When this place of the source is seen or heard, counted from the start of the segment, and the other way round. In microseconds. */
    fun timeAt(placeUs: Double): Double = abs(speed.timeOf(placeUs) - speed.timeOf(startPlace))
    fun placeAt(timeUs: Double): Double = speed.timeOf(startPlace).let { speed.placeOf(if (motion.reversed) it - timeUs else it + timeUs) }

    /** Where playing begins in the source: at the end if it is reversed. */
    private val startPlace: Double get() = (if (motion.reversed) source.index.endUs(frames.last) else source.index.startUs(frames.first)).toDouble()

    /** How long it takes in the edited video. */
    val durationUs: Long get() = beginUs(count)
}

/**
 * The effects of this segment, with those of these [kinds] (as [Effects.names] calls them) from [from] (G1). Fades keep their length
 * and the end at which they are seen; a zoom is stretched over the same share of this segment; pictures, drawings and texts keep their times from the
 * segment's start. What belongs to one video comes along only to a segment of the same video: the crop, the path of a hidden area,
 * the stabilizer and the video's own subtitles.
 */
fun Segment.withEffectsOf(from: Segment, kinds: Set<String>): Effects {
    val same = from.source == source
    val f = from.effects
    var e = effects
    val fromStart = from.source.index.startUs(from.frames.first)
    val fromEnd = from.source.index.endUs(from.frames.last)
    val start = source.index.startUs(frames.first)
    val end = source.index.endUs(frames.last)
    fun moved(t: Long) = (t - fromStart + start).coerceAtLeast(0)
    fun stretched(t: Long) = start + ((t - fromStart).toDouble() * (end - start) / (fromEnd - fromStart).coerceAtLeast(1)).toLong()
    fun Span.moved() = Span(startUs?.let(::moved), endUs?.let(::moved))
    for (kind in kinds) e = when (kind) {
        "turn" -> e.copy(turn = f.turn)
        "mirror" -> e.copy(mirrored = f.mirrored, flipped = f.flipped)
        "straighten" -> e.copy(tilt = f.tilt)
        "crop" -> if (same) e.copy(crop = f.crop) else e
        "zoom" -> e.copy(zoom = f.zoom?.run { copy(startUs = stretched(startUs), endUs = stretched(endUs)) })
        "deinterlace" -> e.copy(deinterlaced = f.deinterlaced)
        "fit" -> e.copy(fill = f.fill, border = f.border, blurred = f.blurred)
        "fade" -> {
            // The last frame is only the color, as in Draft.withFade, so a single frame has no fade.
            val last = source.index.startUs(frames.last)
            val (fadeIn, fadeOut) = if (from.motion.reversed == motion.reversed) f.fadeIn to f.fadeOut else f.fadeOut to f.fadeIn
            e.copy(
                fadeIn = fadeIn?.takeIf { start < last }?.run { copy(startUs = start, endUs = (start + endUs - startUs).coerceAtMost(last)) },
                fadeOut = fadeOut?.takeIf { start < last }?.run { copy(startUs = (last - (endUs - startUs)).coerceAtLeast(start), endUs = last) },
            )
        }
        "denoise" -> e.copy(denoise = f.denoise)
        "stabilize" -> if (same) e.copy(steady = f.steady) else e
        "hidden areas" -> e.copy(hidden = f.hidden.map { (if (same) it else it.at(fromStart)).copy(span = it.span.moved()) })
        "colors" -> e.copy(grade = f.grade.copy(lut = e.grade.lut))
        "LUT" -> e.copy(grade = e.grade.copy(lut = f.grade.lut))
        "sharpen" -> e.copy(sharpen = f.sharpen)
        "pictures on top" -> e.copy(pictures = f.pictures.map { it.copy(span = it.span.moved()) })
        "drawings" -> e.copy(drawings = f.drawings.map { it.copy(span = it.span.moved()) })
        "text" -> e.copy(titles = f.titles.map { it.copy(span = it.span.moved()) })
        "subtitles in the picture" -> if (same || f.subtitles?.file != null) e.copy(subtitles = f.subtitles) else e
        else -> e
    }
    return e
}

/**
 * What to export: segments played one after the other. [main] sets the format of the picture. [tracks] are the audio
 * tracks; null means the user has not changed them, so they are the main video's. Only then does [sound] count, and
 * only when re-encoding; a copy keeps the sound wherever it can. [startUs] says when in the edited video the first
 * segment begins, for added audio files. Only some file types take a [look]. [video] and [phoneDecoder] count only when
 * re-encoding. The phone's decoder gives the same pictures as software, or [Exporter.export] throws [PhoneDecoderException].
 * With a [rate], frames are repeated or left out, which needs an encoder. Effects need an [output], see [Draft.output]. Without one, the main video decides about the picture's size and turn.
 * Only re-encoding shows the [layers], which need an [output] too. A copy still has their sound.
 */
data class Edit(
    val main: VideoSource, val segments: List<Segment>, val mode: ExportMode, val sound: Sound = Sound.Converted,
    val tracks: List<SoundTrack>? = null, val startUs: Long = 0, val look: Look = Look(),
    val extras: Extras = Extras(), val video: VideoSettings = VideoSettings(), val phoneDecoder: Boolean = false,
    val output: OutputPicture? = null, val rate: FrameRate? = null, val layers: LayersOver? = null,
) {
    init {
        require(segments.any { it.source == main })
        require(mode == ExportMode.Copy || output != null || layers?.tracks?.seen.isNullOrEmpty()) { "layers without an output" }
    }

    internal val encoding: LongArray get() = video.toNative(phoneDecoder, output?.size, rate, output != null && !output.isHdr && main.info.isHdr)

    val durationUs: Long get() = segments.lengthUs

    /** The audio tracks of the result, whether the user chose them or not, and then the sound of the layers, which is mixed with them. */
    val soundTracks: List<SoundTrack>
        get() = (tracks ?: SoundTrack.allOf(soundModel(main, segments).info.audio) { SoundFrom.Videos(it) }).withLayers(layers?.tracks.orEmpty(), startUs, durationUs)

    companion object {
        /** Exactly [frames], re-encoded. */
        fun exactTrim(source: VideoSource, frames: IntRange) =
            Edit(source, listOf(Segment(source, frames)), ExportMode.Reencode)

        /** All of [main] with all of [clip] starting at frame [at]; the frame count means after the end. */
        fun insert(main: VideoSource, clip: VideoSource, at: Int): Edit {
            val last = main.index.lastFrame
            require(at in 0..last + 1) { "bad position $at" }
            return Edit(
                main,
                listOfNotNull(
                    if (at > 0) Segment(main, 0..<at) else null,
                    Segment(clip, 0..clip.index.lastFrame),
                    if (at <= last) Segment(main, at..last) else null,
                ),
                ExportMode.Reencode,
            )
        }

        /** Null when the range has no usable cut points. The result may be longer than [frames]. */
        fun losslessTrim(source: VideoSource, frames: IntRange): Edit? =
            source.index.snapForCopy(frames)?.let { Edit(source, listOf(Segment(source, it)), ExportMode.Copy) }
    }
}

/** File types for sound alone. They follow those of [Container] in the native enum. */
enum class SoundContainer(val label: String, val extension: String, val mimeType: String) {
    M4a("M4A", "m4a", "audio/mp4"),
    Mp3("MP3", "mp3", "audio/mpeg"),
    Ac3("AC3", "ac3", "audio/ac3"),
    Eac3("E-AC3", "eac3", "audio/eac3"),
    Flac("FLAC", "flac", "audio/flac"),
    Ogg("OGG", "ogg", "audio/ogg"),
    Wav("WAV", "wav", "audio/x-wav"),
    Mka("MKA", "mka", "audio/x-matroska");

    internal val number get() = Container.entries.size + ordinal

    /** Android has no reader for these, whoever made them. Some players bring their own. */
    val opensInAndroid get() = this != Ac3 && this != Eac3

    companion object {
        /** The usual file for sound of this kind, by FFmpeg's name for it. */
        fun forCopyOf(codec: String): SoundContainer = Native.soundFileFor(codec).let { file -> entries.first { it.number == file } }

        fun forCodec(codec: SoundCodec): SoundContainer = when (codec) {
            SoundCodec.Aac -> M4a
            SoundCodec.Ac3 -> Ac3
            SoundCodec.Flac -> Flac
            SoundCodec.Pcm -> Wav
            SoundCodec.Opus -> Ogg
            SoundCodec.Mp3 -> Mp3
        }
    }
}

/**
 * How an export makes one audio track of its result. [format] is null if the track is copied. [reason] says why it has
 * to be converted or changed although nobody asked for that.
 */
data class PlannedTrack(
    val track: SoundTrack, val source: AudioTrack?, val format: SoundFormat?, val reason: String? = null,
    /** If there are any, they are what is heard, and [track] only says what the mix is called and converted to. */
    val mixed: List<PlannedTrack> = emptyList(),
)

/** What the user should know about a finished export. */
data class ExportReport(
    /** Samples that were cut off because the gain was too high. */
    val clipped: Long,
    /** Tracks of the edit, by number, whose peak had to be measured again, with the gain they got. */
    val measured: Map<Int, Level.Normalized>,
    /** How much a mix was turned down where it was loudest, so that it never clips. */
    val turnedDownDb: Double = 0.0,
)

object Exporter {
    /** Why the picture of this video cannot be copied into the container, or null if it can. */
    fun pictureProblem(source: VideoSource, container: Container): String? =
        Native.pictureProblem(source.handle, container.ordinal).ifEmpty { null }

    /**
     * Why copying the picture cannot join these segments, or null if it can. Where they are cut is up to [CopyPlan].
     * [nameOf] names a video in the message.
     */
    fun joinProblem(segments: List<Segment>, container: Container, nameOf: (Footage) -> String): String? {
        val sources = segments.map { it.source as VideoSource }.distinct()
        for (s in sources) {
            pictureProblem(s, container)?.let { return if (sources.size == 1) it else "${nameOf(s)}: $it" }
            val difference = Native.joinProblem(sources[0].handle, s.handle)
            if (difference.isNotEmpty())
                return "${nameOf(s)} cannot follow ${nameOf(sources[0])} without re-encoding: $difference."
        }
        return null
    }

    /** Whether the segments were encoded so differently that some players may fail at the cuts between them. */
    fun isRiskyJoin(segments: List<Segment>): Boolean {
        val sources = segments.map { it.source as VideoSource }.distinct()
        return sources.any { Native.needsSetsInStream(sources[0].handle, it.handle) }
    }

    /** Which kinds of sound to offer in this container: those that Android's own reader finds there. */
    fun codecsFor(container: Container): List<SoundCodec> = when (container) {
        Container.Mp4 -> SoundCodec.entries - SoundCodec.Pcm
        Container.Mkv -> SoundCodec.entries - SoundCodec.Ac3
        Container.Mov -> listOf(SoundCodec.Aac, SoundCodec.Pcm, SoundCodec.Mp3)
        Container.Ts -> listOf(SoundCodec.Aac, SoundCodec.Ac3, SoundCodec.Mp3)
        Container.Mpg -> listOf(SoundCodec.Mp3)
        // Android finds nothing in there. MP3 is left out, as FLV does not know its most usual rate.
        Container.Flv -> listOf(SoundCodec.Aac, SoundCodec.Flac, SoundCodec.Opus)
        Container.RawH264, Container.RawHevc -> emptyList()
    }

    /** What sound becomes that nobody chose a codec for, but that has to be converted. */
    fun usualCodec(container: Container): SoundCodec = if (SoundCodec.Aac in codecsFor(container)) SoundCodec.Aac else SoundCodec.Mp3

    /** What [export] will do to the sound. Show it before. Reads a little of the files. */
    fun planSound(edit: Edit, container: Container): List<PlannedTrack> {
        if (container.isRaw) return emptyList()
        val tracks = edit.soundTracks.let { all -> all.filterIndexed { i, t -> !t.mixed || i == all.indexOfFirst { it.mixed } } }
        if (container == Container.Flv && tracks.size > 1)
            throw EngineException("FLV files hold only one audio track, and this edit has ${tracks.size}. Remove the others under Audio, or choose another file type.")
        val convertAll = edit.tracks == null && edit.mode == ExportMode.Reencode && edit.sound == Sound.Converted
        return plan(edit, tracks, convertAll, container) { copies ->
            edit.flat(copies).run {
                Native.copyProblems(sources, ranges, start, longs, ints, gains, languages, container.ordinal, edit.mode == ExportMode.Reencode)
            }
        }
    }

    /** The same for a file with only the audio track number [index], or with the mix that it is a part of, and what kind of file it becomes. */
    fun planSoundFile(edit: Edit, index: Int): Pair<PlannedTrack, SoundContainer> {
        val track = edit.soundTracks[index].let { t -> if (t.mixed) edit.soundTracks.first { it.mixed } else t }
        val source = track.sourceTrack(edit.main, edit.segments)
        val copied = SoundContainer.forCopyOf(source?.codec.orEmpty())
        val planned = plan(edit, listOf(track), false, null) { copies ->
            // One part can be cut anywhere. Joins only depend on the sound being alike.
            edit.flat(copies).run { Native.copyProblems(sources, ranges, start, longs, ints, gains, languages, copied.number, edit.segments.size == 1) }
        }.single()
        return planned to (planned.format?.let { SoundContainer.forCodec(it.codec) } ?: copied)
    }

    /** What is heard in the mix of an edit that comes out in this [format]. */
    internal fun partsOfMix(edit: Edit, format: SoundFormat): List<PlannedTrack> = edit.soundTracks.filter { it.mixed }.map { t ->
        val source = t.sourceTrack(edit.main, edit.segments)
        PlannedTrack(t, source, SoundFormat(SoundCodec.Pcm, format.rate, t.channelsFor(source ?: SILENT), 0, 16))
    }

    /** Without a [container], each track gets a file of its own. Of the mixed tracks, only the first is among these [tracks]. */
    private fun plan(
        edit: Edit, tracks: List<SoundTrack>, convertAll: Boolean, container: Container?, problems: (List<PlannedTrack>) -> Array<String>,
    ): List<PlannedTrack> {
        val possible = container?.let(::codecsFor) ?: SoundCodec.entries
        val fallback = Encoding(container?.let(::usualCodec) ?: SoundCodec.Aac)
        val sources = tracks.map { it.sourceTrack(edit.main, edit.segments) }
        fun converted(i: Int, encoding: Encoding, reason: String?) =
            PlannedTrack(tracks[i], sources[i], tracks[i].formatFor(sources[i] ?: SILENT, encoding), reason)

        val copies = tracks.indices.filter { !convertAll && tracks[it].encoding == null && !tracks[it].isProcessedIn(edit.segments) }
        val whyNot = if (copies.isEmpty()) emptyMap() else copies.zip(problems(copies.map { PlannedTrack(tracks[it], sources[it], null) })).toMap()
        return tracks.mapIndexed { i, t ->
            val wanted = t.encoding
            val problem = whyNot[i]
            when {
                wanted != null && wanted.codec !in possible -> converted(i, fallback, "This file type cannot hold ${wanted.codec.label} here.")
                container == Container.Mov && wanted?.codec == SoundCodec.Pcm && converted(i, wanted, null).format!!.channels > 2 ->
                    converted(i, fallback, "Android finds only mono and stereo PCM in MOV files.")
                container == Container.Mov && wanted?.codec == SoundCodec.Pcm && converted(i, wanted, null).format!!.bits > 16 ->
                    converted(i, wanted.copy(bits = 16), "Android finds only 16-bit PCM in MOV files.")
                wanted != null || convertAll -> converted(i, wanted ?: fallback, null)
                t.mixed -> converted(i, fallback, "It is mixed from several tracks.")
                t.isProcessed -> converted(i, fallback, "Its settings change the sound itself.")
                t.isProcessedIn(edit.segments) -> converted(i, fallback, if (edit.segments.any { it.fadesSound }) "A fade of the picture fades its sound too." else "A transition mixes the sound of two parts.")
                problem.isNullOrEmpty() -> PlannedTrack(t, sources[i], null)
                else -> converted(i, fallback, problem)
            }
        }.map { if (it.track.mixed) it.copy(mixed = partsOfMix(edit, it.format!!)) else it }
    }

    /** Looks for the highest peak of this track in the edit, before its gain. */
    fun measure(edit: Edit, track: SoundTrack, progress: Progress? = null): Peak {
        val source = track.sourceTrack(edit.main, edit.segments)
        val peak = edit.flat(listOf(PlannedTrack(track, source, track.formatFor(source ?: SILENT))))
            .run { Native.peak(sources, ranges, start, longs, ints, gains, languages, progress) }
        // Below what 24 bits can hold, there is only silence.
        return Peak(if (peak < 1e-7) null else 20 * log10(peak), edit.segments, edit.startUs)
    }

    /**
     * The parts of the edit where [track], as it is heard, stays below [limitDb] dBFS in all channels for at least [shortestUs], in
     * microseconds of the edit. [keptUs] of each end stays, so that words are not cut.
     */
    fun silences(edit: Edit, track: SoundTrack, limitDb: Int, shortestUs: Long, keptUs: Long = KEPT_OF_SILENCE_US, progress: Progress? = null): List<LongRange> {
        require(limitDb in SILENCE_LIMITS && shortestUs in SHORTEST_SILENCES && keptUs >= 0) { "bad limit $limitDb, length $shortestUs or rest $keptUs" }
        val source = track.sourceTrack(edit.main, edit.segments)
        val times = edit.flat(listOf(PlannedTrack(track, source, track.formatFor(source ?: SILENT))))
            .run { Native.silences(sources, ranges, start, longs, ints, gains, languages, 10.0.pow(limitDb / 20.0), shortestUs, keptUs, progress) }
        return (times.indices step 2).map { times[it]..<times[it + 1] }
    }

    /**
     * Writes the edit to an empty file opened for reading and writing, with the sound as [planSound] says. Blocks until
     * finished; throws [EngineException] on failure and CancellationException when [progress] returns false. Encoding in
     * two passes and to a size needs an empty folder for [notes], which the caller deletes in the end. [onTry] hears the number of each
     * further try to meet the size of the file, and the progress starts again.
     */
    fun export(
        edit: Edit, container: Container, output: ParcelFileDescriptor, progress: Progress? = null, notes: File? = null, onTry: (Int) -> Unit = {},
    ): ExportReport =
        if (edit.mode == ExportMode.Reencode && edit.video.fileSize != null) exportToSize(edit, container, output, progress, notes!!, onTry)
        else write(edit, planSound(edit, container), progress) { flat, rest ->
            val tags = edit.main.info.tagsFor(container, edit.extras.leaveOut, edit.extras.tags).flatMap { listOf(it.key, it.value) }.toTypedArray()
            val names = Fact.Title !in edit.extras.leaveOut
            val chapters = edit.extras.chapters.takeIf { container.storesChapters }.orEmpty()
            val starts = LongArray(chapters.size) { chapters[it].startUs * 1000 }
            val titles = Array(chapters.size) { chapters[it].name }
            val texts = if (container.storesSubtitles) (edit.extras.subtitles ?: SubtitleTrack.allOf(edit.segments)).kept(edit.segments, edit.extras.leaveOut) else emptyList()
            // One entry for each file. Those of one track follow each other and have its number.
            val files = texts.flatMapIndexed { i, t -> (t.from as? SubtitlesFrom.Added)?.files?.map { Triple(i, it.key, it.value.text) } ?: listOf(Triple(i, null, "")) }
                .filter { (_, video) -> video == null || edit.segments.any { it.source == video } }
            val videos = LongArray(files.size) { (files[it].second as VideoSource?)?.handle ?: 0 }
            val numbers = files.flatMap { (i) -> texts[i].let { listOf(i, (it.from as? SubtitlesFrom.Videos)?.track ?: -1, if (it.isDefault) 1 else 0) } }.toIntArray()
            val words = files.flatMap { (i, _, text) -> listOf(texts[i].language, texts[i].name, text) }.toTypedArray()
            flat.run {
                when (edit.mode) {
                    ExportMode.Copy -> Native.exportCopy(
                        sources, ranges, start, longs, ints, gains, languages, edit.look.turn, edit.look.wide, edit.look.high,
                        tags, names, starts, titles, videos, numbers, words,
                        container.ordinal, output.fd, rest,
                    )
                    ExportMode.Reencode -> edit.layers.opened { layers, times ->
                        Native.exportReencode(
                            edit.main.handle, sources, ranges, start, longs, ints, gains, languages, edit.look.turn, edit.look.wide, edit.look.high,
                            tags, names, starts, titles, videos, numbers, words,
                            container.ordinal, edit.encoding, effects, notes?.path.orEmpty(), layers, times, output.fd, rest,
                        )
                    }
                }
            }
        }

    /** Writes only the audio track number [index], as [planSoundFile] says. */
    fun exportSound(edit: Edit, index: Int, output: ParcelFileDescriptor, progress: Progress? = null): ExportReport {
        val (track, file) = planSoundFile(edit, index)
        return write(edit, listOf(track), progress) { flat, rest ->
            flat.run { Native.saveSound(sources, ranges, start, longs, ints, gains, languages, file.number, output.fd, rest) }
        }
    }

    /** Measures what the edit has changed since, then runs [export], which returns the number of clipped samples and the lowest gain of a mix. */
    private fun write(edit: Edit, plan: List<PlannedTrack>, progress: Progress?, export: (Flat, Progress?) -> DoubleArray): ExportReport {
        val heard = plan.flatMap { p -> p.mixed.ifEmpty { listOf(p) } }.map { it.track }
        val stale = heard.filter { it.needsMeasuring(edit.segments, edit.startUs) }
        val ducks = heard.any { it.ducking != null }
        val share = MEASURING / (heard.size + if (ducks) 1 else 0).coerceAtLeast(1)
        val levels = stale.withIndex().associate { (done, track) ->
            track to Level.Normalized(measure(edit, track, progress?.let { p -> Progress { p.onProgress((done + it) * share) } }))
        }
        val measured = stale.size * share
        fun PlannedTrack.ready() = levels[track]?.let { copy(track = track.copy(level = it)) } ?: this
        val ready = plan.map { p -> edit.ducked(p.ready().copy(mixed = p.mixed.map { it.ready() }), progress?.let { all -> Progress { all.onProgress(measured + it * share) } }) }
        val before = measured + if (ducks) share else 0.0
        val (clipped, lowest) = export(edit.flat(ready), progress?.let { p -> Progress { p.onProgress(before + it * (1 - before)) } })
        val numbers = edit.soundTracks.withIndex().filter { it.value in levels && it.value in heard }
        return ExportReport(clipped.toLong(), numbers.associate { (i, t) -> i to levels.getValue(t) }, -20 * log10(lowest))
    }

    /** The kinds of video and sound in the result that Android's own reader does not find there, by FFmpeg's names. */
    fun hiddenFromAndroid(container: Container, video: String, sound: List<PlannedTrack>): List<String> =
        (listOf(video).filterNot(container::androidFinds) + sound.mapNotNull { p ->
            val codec = p.format?.codecName ?: p.source!!.codec
            codec.takeUnless { container.androidFinds(codec, p.format?.channels ?: p.source!!.channels) }
        }).distinct()

    /** Why no video can be encoded for this container, or null if it can. */
    fun encodeProblem(container: Container): String? = Native.containerProblem(container.ordinal).ifEmpty { null }

    /** Why this edit cannot be re-encoded as it says, or null if it can. May try out the phone's encoder, so not for the main thread. */
    fun encodeProblem(edit: Edit, container: Container): String? =
        Native.encodeProblem(edit.main.handle, container.ordinal, edit.encoding).ifEmpty { null }

    /** What re-encoding makes. Not for the main thread either. */
    fun newPicture(edit: Edit, container: Container): NewPicture =
        Native.newPicture(edit.main.handle, container.ordinal, edit.encoding).split(' ').let { (codec, width, height) -> NewPicture(codec, width.toInt(), height.toInt()) }

    /** What re-encoding this edit loses, written for the user. Ask before exporting unless empty. */
    fun reencodeWarnings(edit: Edit, container: Container): List<String> {
        // The videos of layers lose the same as others.
        val videos = edit.layers?.tracks?.seen.orEmpty().mapNotNull { (it.content as? LayerContent.Video)?.segment }
        val all = if (videos.isEmpty()) edit else edit.copy(segments = edit.segments.map { it.copy(transition = null, skipUs = 0, dropUs = 0) } + videos)
        return all.flat(emptyList()).run {
            Native.reencodeWarnings(edit.main.handle, sources, ranges, container.ordinal, edit.encoding).lines().filter { it.isNotEmpty() }
        }
    }

    /** How much of the progress bar measuring every track may take. */
    private const val MEASURING = 0.3
}

/**
 * The numbers of this track that are not whole, as the native side reads them: the gain, the points of the volume curve, and the
 * fades. Times are in seconds since the start of the export of [segments], which begins at [startUs] of the edited video.
 */
internal fun SoundTrack.nativeNumbers(segments: List<Segment>, startUs: Long): List<Double> = buildList {
    add(level.gainDb.let { if (it == 0.0) 1.0 else 10.0.pow(it / 20) })
    add(curve.size.toDouble())
    for (p in curve) {
        add((p.atUs - startUs) / 1e6)
        add(p.db)
    }
    // Each fade: where it counts, where it is silent, where it is as loud as without it, and which segment alone it belongs to, or -1 for all sound at that time.
    val fades = mutableListOf<List<Double>>()
    val begins = segments.beginsUs()
    val length = begins.last() / 1e6
    val always = 1e9
    if (fadeInMs > 0) fades += listOf(-always, always, 0.0, fadeInMs / 1000.0, -1.0)
    if (fadeOutMs > 0) fades += listOf(-always, always, length, length - fadeOutMs / 1000.0, -1.0)
    fun addFades(s: Segment, begin: Long, alone: Double) {
        for ((fade, isIn) in listOf(s.effects.fadeIn to true, s.effects.fadeOut to false)) {
            if (fade == null || !fade.sound || s.motion.still != null || s.motion.holdUs > 0) continue
            val (a, b) = listOf(fade.startUs, fade.endUs).map { begin + s.timeAt(it.toDouble()) }
            fades += listOf(begin / 1e6, (begin + s.durationUs) / 1e6, (if (isIn) a else b) / 1e6, (if (isIn) b else a) / 1e6, alone)
        }
    }
    when (from) {
        is SoundFrom.Videos -> for ((i, s) in segments.withIndex())
            addFades(s, begins[i], if (s.transition == null && segments.getOrNull(i + 1)?.transition == null) -1.0 else i.toDouble())
        is SoundFrom.Layer -> addFades(from.segment, from.startUs - startUs, -1.0)
        is SoundFrom.Added -> {}
    }
    add(fades.size.toDouble())
    fades.forEach(::addAll)
}

/** What silence is written as. */
internal val SILENT = AudioTrack("", 2, 48000, "")

/** An edit as the native side takes it. For [ranges], see [nativeRanges]. */
internal class Flat(
    val sources: LongArray, val ranges: LongArray, val start: Long,
    val longs: LongArray, val ints: IntArray, val gains: DoubleArray, val languages: Array<String>, val effects: Array<String>,
)

internal fun Edit.flat(outputs: List<PlannedTrack>): Flat = outputs.flatMap { p -> listOf(p to 0) + p.mixed.map { it to 1 } }.let { all -> flat(all.map { it.first }, all.map { it.second }) }

/** [isPart] is 1 for a track that is only a part of the mix before it. After the numbers of all tracks come those of the segment for each sound of a layer. */
private fun Edit.flat(plan: List<PlannedTrack>, isPart: List<Int>) = Flat(
    LongArray(segments.size) { (segments[it].source as VideoSource).handle },
    segments.nativeRanges(),
    startUs * 1000,
    plan.flatMap { (t, _, format) ->
        val handle = when (val from = t.from) {
            is SoundFrom.Videos -> 0
            is SoundFrom.Added -> (from.file as SoundSource).handle
            is SoundFrom.Layer -> (from.segment.source as VideoSource).handle
        }
        listOf(handle, t.shiftMs * 1_000_000L, (format?.kbps ?: 0) * 1000L, ((t.from as? SoundFrom.Layer)?.run { this.startUs - this@flat.startUs } ?: 0) * 1000)
    }.toLongArray() + plan.mapNotNull { (it.track.from as? SoundFrom.Layer)?.segment }.flatMap { listOf(it).nativeRanges().asList() },
    plan.flatMapIndexed { i, (t, source, format) ->
        val map = (t.channels as? Channels.Map)?.inputs.orEmpty().map { it ?: -1 }
        listOf(
            // While nobody has changed the tracks, the file's own language is kept, whatever it is.
            t.from.track, if (tracks == null) 1 else 0, if (t.isDefault) 1 else 0, format?.run { codec.ordinal + 1 } ?: 0,
            format?.rate ?: 0, format?.channels ?: 0, format?.bits ?: 0, source?.channels ?: 0, map.size,
        ) + List(6) { map.getOrElse(it) { -1 } } + t.shape.run { listOf(compression.ordinal, bassDb, middleDb, trebleDb, pitch) } + t.tempo + isPart[i] + (if (t.from is SoundFrom.Layer) 1 else 0) + t.also(NoiseModel::giveFor).shape.noise
    }.toIntArray(),
    plan.flatMap { it.track.nativeNumbers(segments, startUs) }.toDoubleArray(),
    Array(plan.size) { plan[it].track.language },
    segments.nativeEffects(),
)

internal fun List<Segment>.nativeEffects() = Array(size) { this[it].effects.also(TextFont::giveFor).toNative() }

/**
 * The finished sound of an audio track, as exports have it before encoding. A mixed track is heard with all others that are mixed. For playing: 16-bit samples, interleaved.
 * Use from one thread at a time.
 */
class SoundReader(edit: Edit, track: SoundTrack) : AutoCloseable {
    val rate: Int
    val channels: Int
    private var handle: Long

    init {
        val planned = edit.ducked(planned(edit, track))
        rate = planned.format!!.rate
        channels = planned.format.channels
        handle = edit.flat(listOf(planned)).run { Native.openStream(sources, ranges, start, longs, ints, gains, languages) }
    }

    /** Fills [out] with [count] samples per channel from number [first] on. After the end there is silence. */
    fun read(first: Long, out: ShortArray, count: Int) {
        require(count * channels <= out.size)
        Native.readStream(handle, first, out, count)
    }

    override fun close() {
        Native.closeStream(handle)
        handle = 0
    }

    companion object {
        /** What is heard for this track. The mix has the format of its first track, as in an export. */
        fun planned(edit: Edit, track: SoundTrack): PlannedTrack {
            // Layers can make a mix of a track that is none without them.
            val mix = edit.soundTracks.filter { it.mixed }
            val isMixed = track.mixed || track.copy(mixed = true) in mix
            val first = if (isMixed) mix.first() else track
            val source = first.sourceTrack(edit.main, edit.segments)
            val format = formatOf(first, source)
            return PlannedTrack(first, source, format, mixed = if (isMixed) Exporter.partsOfMix(edit, format) else emptyList())
        }

        /** What a track sounds like: as converted, or when it is copied, as it is. */
        fun formatOf(track: SoundTrack, source: AudioTrack?): SoundFormat {
            val from = source ?: SILENT
            return if (track.encoding != null || track.isProcessed) track.formatFor(from)
            else SoundFormat(SoundCodec.Pcm, from.sampleRate, track.channelsFor(from), 0, 16)
        }
    }
}
