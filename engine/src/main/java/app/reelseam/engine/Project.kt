// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A video a project refers to. Size and frame count tell whether a file is still the same one. */
data class ProjectSource(val uri: String, val name: String, val size: Long, val frames: Int)

/** Frames [first] to [last] of the project's source number [source]. */
data class ProjectSegment(val source: Int, val first: Int, val last: Int, val effects: Effects = Effects.NONE, val motion: Motion = Motion.USUAL, val transition: Transition? = null, val split: Boolean = false)

/** A layer that shows either a [video] or other [content]. */
data class ProjectLayer(val video: ProjectSegment?, val content: LayerContent?, val startUs: Long, val style: LayerStyle) {
    init {
        require((video == null) != (content == null) && content !is LayerContent.Video && video?.transition == null && startUs in 0..Layer.LONGEST_US) { "bad layer" }
        require(content == null || content.lengthUs in 1..Layer.LONGEST_US) { "bad length of a layer" }
    }
}

data class ProjectLayerTrack(val layers: List<ProjectLayer>, val muted: Boolean, val hidden: Boolean, val locked: Boolean)

/** An audio file a project refers to. The size and exact length tell whether it is still the same one. */
data class ProjectSound(val uri: String, val name: String, val size: Long, val durationUs: Long)

/**
 * An audio track of the result. [sound] is the number of an added file, or null for the videos' own sound. [tempo] belongs to
 * [settings], which here always name the videos, as only an added file can have another one.
 */
data class ProjectTrack(val sound: Int?, val settings: SoundTrack, val tempo: Int = 100) {
    init {
        require(tempo in SoundTrack.TEMPO && (tempo == 100 || sound != null)) { "bad tempo $tempo" }
    }
}

/**
 * A subtitle track of the result: number [track] of the videos, or [files] that each belong to one of the project's sources, by its number, or
 * with null to the edit itself.
 */
data class ProjectSubtitles(val track: Int, val files: Map<Int?, SubtitleFile>?, val language: String, val name: String, val isDefault: Boolean) {
    /** Up to version 5, a track had one file of one video. */
    val isSimple get() = files == null || files.keys.singleOrNull() != null
}

/**
 * What the user chose for exports. A null [container] or [name] leaves the choice to the main video. [leaveOut] are the
 * facts from the main video that new files do not repeat, and [chapters] says whether named markers become chapters.
 * Without a [video], re-encoding goes by what the app does for every video. [tags] are as in [Extras].
 */
data class ExportChoices(
    val container: Container? = null, val sound: Sound = Sound.Original, val name: String? = null, val look: Look = Look(),
    val leaveOut: Set<Fact> = Extras.PRIVATE, val chapters: Boolean = true, val video: VideoSettings? = null,
    val tags: Map<String, String> = emptyMap(),
)

/**
 * A saved edit. The first source is the main video, as long as the edit uses it. Files hold JSON with a
 * version number, frames by number and videos by reference; never any video itself.
 */
data class Project(
    val sources: List<ProjectSource>, val segments: List<ProjectSegment>,
    val markStart: Int, val markEnd: Int, val position: Int, val export: ExportChoices = ExportChoices(),
    val sounds: List<ProjectSound> = emptyList(),
    /** Null while the audio tracks follow the main video. */
    val tracks: List<ProjectTrack>? = null,
    val named: List<NamedMarker> = emptyList(),
    /** Null while the result has all subtitles of the videos. */
    val subtitles: List<ProjectSubtitles>? = null,
    /** Null while the size of the result follows the main video. */
    val canvas: PictureSize? = null,
    /** Null while all frames keep their times. */
    val rate: FrameRate? = null,
    /** Whether a main video with HDR gets normal colors. */
    val sdr: Boolean = false,
    val layers: List<ProjectLayerTrack> = emptyList(),
    val beats: Beats? = null,
) {
    init {
        require(segments.isNotEmpty()) { "no segments" }
        for (s in segments + layerVideos) {
            require(s.source in sources.indices) { "no source ${s.source}" }
            require(s.first in 0..s.last && s.last < sources[s.source].frames) { "bad segment $s" }
            require((s.motion.holdUs == 0L || s.first == s.last) && (s.motion.still ?: 0) < sources[s.source].frames) { "bad motion of $s" }
        }
        // Only the videos themselves say how many frames transitions have. A draft checks its numbers again.
        val frames = if (segments.any { it.transition != null }) Int.MAX_VALUE.toLong() else segments.sumOf { it.last - it.first + 1L }
        require(markStart in 0..markEnd && markEnd <= frames && position in 0..<frames) { "bad markers or position" }
        require(named.fit(frames)) { "bad named markers" }
        for (t in tracks.orEmpty()) require(t.sound == null || t.sound in sounds.indices) { "no sound ${t.sound}" }
        for (t in subtitles.orEmpty()) require(t.track >= 0 && (t.files == null || t.files.isNotEmpty() && t.files.keys.all { it == null || it in sources.indices })) { "bad subtitles" }
        require(canvas == null || PictureSize.isPossible(canvas.width, canvas.height)) { "bad size $canvas" }
    }

    private val layerVideos get() = layers.flatMap { t -> t.layers.mapNotNull { it.video } }

    /** Whether it has something that only version 7 knows. */
    private val cleans get() = tracks.orEmpty().any { it.settings.shape.noise != 0 }

    /** Whether it has something that only version 6 knows. */
    private val captions get() = subtitles.orEmpty().any { !it.isSimple }

    /** Whether its sound has something that only version 4 knows. */
    private val shapes get() = tracks.orEmpty().any { t -> t.tempo != 100 || t.settings.run { !shape.isNone || fadeInMs > 0 || fadeOutMs > 0 || curve.isNotEmpty() } }

    /** Whether it has something that only version 5 knows. */
    private val mixes get() = layers.isNotEmpty() || beats != null || segments.any { it.transition != null } || tracks.orEmpty().any { it.settings.mixed || it.settings.ducking != null }

    /** The edit, given the opened videos and audio files in the order of [sources] and [sounds]. */
    fun toDraft(videos: List<Footage>, files: List<AddedSound> = emptyList()): Draft {
        require(videos.size == sources.size && videos.indices.all { videos[it].index.count == sources[it].frames })
        require(files.size == sounds.size)
        fun ProjectSegment.open() = Segment(videos[source], first..last, effects, motion, transition, split = split)
        val draft = Draft(Timeline.of(segments.map { it.open() }), Markers(markStart, markEnd), position, named = named,
            subtitles = subtitles?.map { s ->
                SubtitleTrack(s.files?.let { f -> SubtitlesFrom.Added(f.mapKeys { (video) -> video?.let(videos::get) }) } ?: SubtitlesFrom.Videos(s.track), s.language, s.name, s.isDefault)
            }, canvas = canvas, rate = rate, sdr = sdr, beats = beats,
            layers = layers.map { t -> LayerTrack(t.layers.map { Layer(it.content ?: LayerContent.Video(it.video!!.open()), it.startUs, it.style) }, t.muted, t.hidden, t.locked) })
        val part = draft.exportSegments
        return draft.copy(sound = tracks?.map { t ->
            val s = t.settings
            val from = if (t.sound == null) s.from else SoundFrom.Added(files[t.sound], s.from.track)
            // Projects only hold peaks that were right when they were saved.
            val level = (s.level as? Level.Normalized)?.measured?.let { Level.Normalized(it.copy(part = part, startUs = draft.exportStartUs)) } ?: s.level
            s.copy(from = from, level = level, tempo = t.tempo)
        })
    }

    fun toJson(): String = JSONObject()
        .put("format", FORMAT)
        // Older versions of the app can open what they know.
        .put("version", if (cleans) VERSION else if (captions) BEFORE_NOISE else if (mixes) BEFORE_CAPTIONS else if (canvas == null && rate == null && !sdr && !shapes && segments.all { it.effects.isNone && it.motion.isUsual }) BEFORE_EFFECTS else BEFORE_LAYERS)
        .put("sources", sources.toArray { put("uri", it.uri).put("name", it.name).put("size", it.size).put("frames", it.frames) })
        .put("segments", segments.toArray { write(it) })
        .put("canvas", canvas?.let { JSONObject().put("width", it.width).put("height", it.height) })
        .put("rate", rate?.toString())
        .put("sdr", if (sdr) true else null)
        .put("markers", JSONObject().put("start", markStart).put("end", markEnd))
        .put("named", named.toArray { put("frame", it.frame).put("name", it.name) })
        .put("position", position)
        .put("export", export.toJson())
        .put("sounds", sounds.toArray { put("uri", it.uri).put("name", it.name).put("size", it.size).put("durationUs", it.durationUs) })
        .put("tracks", tracks?.toArray { write(it) })
        .put("subtitles", subtitles?.toArray { s ->
            put("language", s.language).put("name", s.name).put("default", s.isDefault)
            fun JSONObject.write(video: Int?, file: SubtitleFile) = put("video", video).put("file", file.name).put("text", file.text)
            if (s.files == null) put("track", s.track) else if (s.isSimple) s.files.entries.single().let { write(it.key, it.value) }
            else put("files", s.files.entries.toList().toArray { write(it.key, it.value) })
        })
        .put("layers", if (layers.isEmpty()) null else layers.toArray { t ->
            put("muted", t.muted).put("hidden", t.hidden).put("locked", t.locked).put("items", t.layers.toArray { l ->
                put("startUs", l.startUs).put("style", l.style.toJson())
                if (l.video != null) put("video", JSONObject().apply { write(l.video) }) else put("content", l.content!!.toJson())
            })
        })
        .put("beats", beats?.toJson())
        .toString(1)

    companion object {
        private const val FORMAT = "reelseam-project"
        private const val OLD_FORMAT = "avidmuxport-project" // the app's former name
        private const val VERSION = 7
        private const val BEFORE_NOISE = 6
        private const val BEFORE_CAPTIONS = 5
        private const val BEFORE_LAYERS = 4
        private const val BEFORE_EFFECTS = 3

        /** [describe] and [describeSound] give the file of each video and added sound; [main] comes first if the edit uses it. */
        fun of(
            draft: Draft, main: Footage, export: ExportChoices,
            describeSound: (AddedSound) -> ProjectSound = { error("no added sound expected") },
            describe: (Footage) -> ProjectSource,
        ): Project {
            val segments = draft.timeline.segments
            val part = draft.exportSegments
            val files = draft.addedSounds
            val shown = segments.map { it.source }
            // One that only a layer shows comes last, as the first one is the main video.
            val videos = (listOf(main).filter { it in shown } + shown + draft.layers.videos.map { it.source }).distinct()
            fun Segment.saved() = ProjectSegment(videos.indexOf(source), frames.first, frames.last, effects, motion, transition, split)
            return Project(
                videos.map(describe),
                segments.map { it.saved() },
                draft.markers.start, draft.markers.end, draft.frame, export,
                files.map(describeSound),
                draft.sound?.map { t ->
                    val level = if (t.needsMeasuring(part, draft.exportStartUs)) Level.Normalized() else (t.level as? Level.Normalized)?.run { Level.Normalized(Peak(measured?.db, emptyList())) } ?: t.level
                    val file = (t.from as? SoundFrom.Added)?.file
                    // Without the file itself, so that equal projects are equal.
                    ProjectTrack(file?.let(files::indexOf), t.copy(from = SoundFrom.Videos(t.from.track), level = level, tempo = 100), t.tempo)
                },
                draft.named,
                draft.subtitles?.mapNotNull { s ->
                    when (val from = s.from) {
                        is SubtitlesFrom.Videos -> ProjectSubtitles(from.track, null, s.language, s.name, s.isDefault)
                        // Without its video, a file has nothing to follow.
                        is SubtitlesFrom.Added -> from.files.filterKeys { it == null || it in videos }.mapKeys { (video) -> video?.let(videos::indexOf) }
                            .takeIf { it.isNotEmpty() }?.let { ProjectSubtitles(0, it, s.language, s.name, s.isDefault) }
                    }
                },
                draft.canvas,
                draft.rate,
                draft.sdr,
                draft.layers.map { t ->
                    ProjectLayerTrack(t.layers.map { l -> (l.content as? LayerContent.Video)?.segment.let { ProjectLayer(it?.saved(), l.content.takeIf { _ -> it == null }, l.startUs, l.style) } }, t.muted, t.hidden, t.locked)
                },
                draft.beats,
            )
        }

        /** Throws [EngineException] when this is not a project this version can read. */
        fun fromJson(text: String): Project {
            try {
                val json = JSONObject(text)
                if (json.optString("format") !in listOf(FORMAT, OLD_FORMAT)) throw EngineException("This is not a ReelSeam project.")
                val version = json.getInt("version")
                if (version > VERSION)
                    throw EngineException("This project was saved by a newer version of the app. Update the app to open it.")
                val markers = json.getJSONObject("markers").run {
                    if (version >= 3) Markers(getInt("start"), getInt("end"))
                    // Up to version 2, the end marker belonged to the marked part.
                    else (getInt("first")..getInt("last")).let { require(!it.isEmpty()); Markers(it.first, it.last + 1) }
                }
                return Project(
                    json.getJSONArray("sources").map { ProjectSource(getString("uri"), getString("name"), getLong("size"), getInt("frames")) },
                    json.getJSONArray("segments").map { readSegment() },
                    markers.start, markers.end, json.getInt("position"),
                    (json.optJSONObject("export") ?: JSONObject()).toExportChoices(),
                    json.optJSONArray("sounds")?.map { ProjectSound(getString("uri"), getString("name"), getLong("size"), getLong("durationUs")) }.orEmpty(),
                    json.optJSONArray("tracks")?.map { readTrack() },
                    json.optJSONArray("named")?.map { NamedMarker(getInt("frame"), getString("name")) }.orEmpty(),
                    json.optJSONArray("subtitles")?.map {
                        fun JSONObject.readFile() = (if (has("video")) getInt("video") else null) to SubtitleFile(getString("file"), getString("text"))
                        val files = optJSONArray("files")?.map { readFile() }?.toMap() ?: if (has("text")) mapOf(readFile()) else null
                        ProjectSubtitles(optInt("track"), files, getString("language"), getString("name"), getBoolean("default"))
                    },
                    json.optJSONObject("canvas")?.run { PictureSize(getInt("width"), getInt("height")) },
                    if (json.has("rate")) FrameRate.read(json.getString("rate")) ?: throw JSONException("unknown rate") else null,
                    json.has("sdr") && json.getBoolean("sdr"),
                    json.optJSONArray("layers")?.map {
                        ProjectLayerTrack(getJSONArray("items").map {
                            ProjectLayer(optJSONObject("video")?.readSegment(), optJSONObject("content")?.toLayerContent(), getLong("startUs"), getJSONObject("style").toLayerStyle())
                        }, getBoolean("muted"), getBoolean("hidden"), getBoolean("locked"))
                    }.orEmpty(),
                    json.optJSONObject("beats")?.toBeats(),
                )
            } catch (_: JSONException) {
                throw EngineException("This project file is damaged.")
            } catch (_: IllegalArgumentException) {
                throw EngineException("This project file is damaged.")
            }
        }

        /** Whether a file that starts like this may be a project. No video starts with a brace. */
        fun startsLikeOne(text: String) = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t').startsWith("{")

        private fun JSONObject.write(segment: ProjectSegment) {
            put("source", segment.source).put("first", segment.first).put("last", segment.last).put("effects", segment.effects.takeUnless { it.isNone }?.toJson())
            if (!segment.motion.isUsual) put("motion", segment.motion.toJson())
            put("transition", segment.transition?.toJson())
            if (segment.split) put("split", true)
        }

        private fun JSONObject.readSegment() = ProjectSegment(
            getInt("source"), getInt("first"), getInt("last"), optJSONObject("effects")?.let(Effects::fromJson) ?: Effects.NONE,
            optJSONObject("motion")?.readMotion() ?: Motion.USUAL, optJSONObject("transition")?.toTransition(), optBoolean("split"),
        )

        internal fun JSONObject.write(track: ProjectTrack) {
            val s = track.settings
            put("sound", track.sound).put("track", s.from.track).put("language", s.language).put("default", s.isDefault).put("shiftMs", s.shiftMs)
            when (val level = s.level) {
                is Level.Gain -> put("gainDb", level.gainDb)
                is Level.Normalized -> put("normalize", JSONObject().put("measured", level.measured != null).put("peakDb", level.measured?.db))
            }
            put("rate", s.rate)
            when (val c = s.channels) {
                Channels.Same -> {}
                is Channels.Mix -> put("mix", c.count)
                is Channels.Map -> put("map", JSONArray(c.inputs.map { it ?: -1 }))
            }
            if (!s.shape.isNone) put("shape", JSONObject().put("compression", s.shape.compression.name.lowercase()).put("bass", s.shape.bassDb).put("middle", s.shape.middleDb).put("treble", s.shape.trebleDb).apply { if (s.shape.pitch != 0) put("pitch", s.shape.pitch); if (s.shape.noise != 0) put("noise", s.shape.noise) })
            if (track.tempo != 100) put("tempo", track.tempo)
            if (s.fadeInMs > 0) put("fadeInMs", s.fadeInMs)
            if (s.fadeOutMs > 0) put("fadeOutMs", s.fadeOutMs)
            if (s.curve.isNotEmpty()) put("curve", JSONArray(s.curve.map { JSONObject().put("atUs", it.atUs).put("db", it.db) }))
            if (s.mixed) put("mixed", true)
            s.ducking?.let { put("ducking", JSONObject().put("depthDb", it.depthDb).put("attackMs", it.attackMs).put("releaseMs", it.releaseMs)) }
            s.encoding?.let { put("convert", JSONObject().put("codec", it.codec.name.lowercase()).put("kbps", it.kbps).put("bits", it.bits)) }
        }

        internal fun JSONObject.readTrack(): ProjectTrack {
            fun JSONObject.number(name: String) = if (isNull(name)) null else getInt(name)
            val level = optJSONObject("normalize")?.run {
                Level.Normalized(if (getBoolean("measured")) Peak(if (isNull("peakDb")) null else getDouble("peakDb"), emptyList()) else null)
            } ?: Level.Gain(optDouble("gainDb", 0.0))
            val map = optJSONArray("map")
            val mix = number("mix")
            val channels = when {
                map != null -> Channels.Map(List(map.length()) { map.getInt(it).takeIf { n -> n != -1 } })
                mix != null -> Channels.Mix(mix)
                else -> Channels.Same
            }
            val encoding = optJSONObject("convert")?.run {
                val codec = SoundCodec.entries.find { it.name.lowercase() == getString("codec") } ?: throw JSONException("unknown codec")
                Encoding(codec, number("kbps"), number("bits"))
            }
            val shape = optJSONObject("shape")?.run {
                val compression = Compression.entries.find { it.name.lowercase() == getString("compression") } ?: throw JSONException("unknown compression")
                SoundShape(compression, getInt("bass"), getInt("middle"), getInt("treble"), optInt("pitch"), optInt("noise"))
            } ?: SoundShape.NONE
            return ProjectTrack(
                number("sound"),
                SoundTrack(
                    SoundFrom.Videos(getInt("track")), getString("language"), getBoolean("default"), getInt("shiftMs"), level,
                    number("rate"), channels, encoding, shape, fadeInMs = optInt("fadeInMs"), fadeOutMs = optInt("fadeOutMs"),
                    curve = optJSONArray("curve")?.let { c -> List(c.length()) { c.getJSONObject(it).run { CurvePoint(getLong("atUs"), getDouble("db")) } } }.orEmpty(),
                    mixed = optBoolean("mixed"), ducking = optJSONObject("ducking")?.run { Ducking(getInt("depthDb"), getInt("attackMs"), getInt("releaseMs")) },
                ),
                optInt("tempo", 100),
            )
        }

        private fun Motion.toJson() = JSONObject().put("speed", speed.percent).put("keepsPitch", speed.keepsPitch)
            .put("ramp", speed.ramp?.let { JSONObject().put("to", it.toPercent).put("start", it.startUs).put("end", it.endUs) })
            .put("reversed", reversed).put("silent", silent).put("still", still).put("hold", holdUs)

        private fun JSONObject.readMotion() = Motion(
            Speed(getInt("speed"), getBoolean("keepsPitch"), optJSONObject("ramp")?.run { Ramp(getInt("to"), getLong("start"), getLong("end")) }),
            getBoolean("reversed"), getBoolean("silent"), if (has("still")) getInt("still") else null, getLong("hold"),
        )

        internal fun JSONObject.toExportChoices() = ExportChoices(
            Container.entries.find { it.extension == optString("container") },
            Sound.entries.find { it.id == optString("sound") } ?: Sound.Original,
            if (isNull("name")) null else getString("name"),
            optJSONObject("look")?.run { Look(getInt("turn"), getInt("wide"), getInt("high")) } ?: Look(),
            optJSONArray("leaveOut")?.let { list -> Fact.entries.filterTo(mutableSetOf()) { f -> (0..<list.length()).any { list.getString(it) == f.id } } } ?: Extras.PRIVATE,
            optBoolean("chapters", true),
            optJSONObject("video")?.let(VideoSettings::fromJson),
            optJSONObject("tags")?.let { all -> all.keys().asSequence().associateWith(all::getString) }.orEmpty(),
        )

        internal fun ExportChoices.toJson() = JSONObject().put("container", container?.extension).put("sound", sound.id).put("name", name)
            .put("look", look.takeUnless { it.isPlain }?.toJson()).put("leaveOut", JSONArray(leaveOut.sorted().map { it.id })).put("chapters", chapters)
            .put("video", video?.toJson()).put("tags", if (tags.isEmpty()) null else JSONObject(tags))

        private val Fact.id get() = name.lowercase()

        private fun Look.toJson() = JSONObject().put("turn", turn).put("wide", wide).put("high", high)

        // Converting once meant AAC only.
        private val Sound.id get() = if (this == Sound.Converted) "aac" else "original"

        private fun <T> List<T>.toArray(write: JSONObject.(T) -> Unit) =
            JSONArray().also { array -> forEach { array.put(JSONObject().apply { write(it) }) } }
    }
}
