// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A video a project refers to. Size and frame count tell whether a file is still the same one. */
data class ProjectSource(val uri: String, val name: String, val size: Long, val frames: Int)

/** Frames [first] to [last] of the project's source number [source]. */
data class ProjectSegment(val source: Int, val first: Int, val last: Int)

/** An audio file a project refers to. The size and exact length tell whether it is still the same one. */
data class ProjectSound(val uri: String, val name: String, val size: Long, val durationUs: Long)

/** An audio track of the result. [sound] is the number of an added file, or null for the videos' own sound. */
data class ProjectTrack(val sound: Int?, val settings: SoundTrack)

/** What the user chose for exports. A null [container] or [name] leaves the choice to the main video. */
data class ExportChoices(
    val container: Container? = null, val sound: Sound = Sound.Original, val name: String? = null, val look: Look = Look(),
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
) {
    init {
        require(segments.isNotEmpty()) { "no segments" }
        for (s in segments) {
            require(s.source in sources.indices) { "no source ${s.source}" }
            require(s.first in 0..s.last && s.last < sources[s.source].frames) { "bad segment $s" }
        }
        val frames = segments.sumOf { it.last - it.first + 1L }
        require(markStart in 0..markEnd && markEnd <= frames && position in 0..<frames) { "bad markers or position" }
        require(named.fit(frames)) { "bad named markers" }
        for (t in tracks.orEmpty()) require(t.sound == null || t.sound in sounds.indices) { "no sound ${t.sound}" }
    }

    /** The edit, given the opened videos and audio files in the order of [sources] and [sounds]. */
    fun toDraft(videos: List<Footage>, files: List<AddedSound> = emptyList()): Draft {
        require(videos.size == sources.size && videos.indices.all { videos[it].index.count == sources[it].frames })
        require(files.size == sounds.size)
        val draft = Draft(Timeline.of(segments.map { Segment(videos[it.source], it.first..it.last) }), Markers(markStart, markEnd), position, named = named)
        val part = draft.exportSegments
        return draft.copy(sound = tracks?.map { t ->
            val s = t.settings
            val from = if (t.sound == null) s.from else SoundFrom.Added(files[t.sound], s.from.track)
            // Projects only hold peaks that were right when they were saved.
            val level = (s.level as? Level.Normalized)?.measured?.let { Level.Normalized(it.copy(part = part)) } ?: s.level
            s.copy(from = from, level = level)
        })
    }

    fun toJson(): String = JSONObject()
        .put("format", FORMAT)
        .put("version", VERSION)
        .put("sources", sources.toArray { put("uri", it.uri).put("name", it.name).put("size", it.size).put("frames", it.frames) })
        .put("segments", segments.toArray { put("source", it.source).put("first", it.first).put("last", it.last) })
        .put("markers", JSONObject().put("start", markStart).put("end", markEnd))
        .put("named", named.toArray { put("frame", it.frame).put("name", it.name) })
        .put("position", position)
        .put("export", JSONObject().put("container", export.container?.extension).put("sound", export.sound.id).put("name", export.name).put("look", export.look.takeUnless { it.isPlain }?.toJson()))
        .put("sounds", sounds.toArray { put("uri", it.uri).put("name", it.name).put("size", it.size).put("durationUs", it.durationUs) })
        .put("tracks", tracks?.toArray { write(it) })
        .toString(1)

    companion object {
        private const val FORMAT = "avidmuxport-project"
        private const val VERSION = 3

        /** [describe] and [describeSound] give the file of each video and added sound; [main] comes first if the edit uses it. */
        fun of(
            draft: Draft, main: Footage, export: ExportChoices,
            describeSound: (AddedSound) -> ProjectSound = { error("no added sound expected") },
            describe: (Footage) -> ProjectSource,
        ): Project {
            val segments = draft.timeline.segments
            val part = draft.exportSegments
            val files = draft.addedSounds
            val videos = (listOf(main) + segments.map { it.source }).distinct().filter { v -> segments.any { it.source == v } }
            return Project(
                videos.map(describe),
                segments.map { ProjectSegment(videos.indexOf(it.source), it.frames.first, it.frames.last) },
                draft.markers.start, draft.markers.end, draft.frame, export,
                files.map(describeSound),
                draft.sound?.map { t ->
                    val level = if (t.needsMeasuring(part)) Level.Normalized() else (t.level as? Level.Normalized)?.run { Level.Normalized(Peak(measured?.db, emptyList())) } ?: t.level
                    val file = (t.from as? SoundFrom.Added)?.file
                    // Without the file itself, so that equal projects are equal.
                    ProjectTrack(file?.let(files::indexOf), t.copy(from = SoundFrom.Videos(t.from.track), level = level))
                },
                draft.named,
            )
        }

        /** Throws [EngineException] when this is not a project this version can read. */
        fun fromJson(text: String): Project {
            try {
                val json = JSONObject(text)
                if (json.optString("format") != FORMAT) throw EngineException("This is not an AvidmuxPort project.")
                val version = json.getInt("version")
                if (version > VERSION)
                    throw EngineException("This project was saved by a newer version of the app. Update the app to open it.")
                val markers = json.getJSONObject("markers").run {
                    if (version >= 3) Markers(getInt("start"), getInt("end"))
                    // Up to version 2, the end marker belonged to the marked part.
                    else (getInt("first")..getInt("last")).let { require(!it.isEmpty()); Markers(it.first, it.last + 1) }
                }
                val export = json.optJSONObject("export") ?: JSONObject()
                return Project(
                    json.getJSONArray("sources").map { ProjectSource(getString("uri"), getString("name"), getLong("size"), getInt("frames")) },
                    json.getJSONArray("segments").map { ProjectSegment(getInt("source"), getInt("first"), getInt("last")) },
                    markers.start, markers.end, json.getInt("position"),
                    ExportChoices(
                        Container.entries.find { it.extension == export.optString("container") },
                        Sound.entries.find { it.id == export.optString("sound") } ?: Sound.Original,
                        if (export.isNull("name")) null else export.getString("name"),
                        export.optJSONObject("look")?.run { Look(getInt("turn"), getInt("wide"), getInt("high")) } ?: Look(),
                    ),
                    json.optJSONArray("sounds")?.map { ProjectSound(getString("uri"), getString("name"), getLong("size"), getLong("durationUs")) }.orEmpty(),
                    json.optJSONArray("tracks")?.map { readTrack() },
                    json.optJSONArray("named")?.map { NamedMarker(getInt("frame"), getString("name")) }.orEmpty(),
                )
            } catch (_: JSONException) {
                throw EngineException("This project file is damaged.")
            } catch (_: IllegalArgumentException) {
                throw EngineException("This project file is damaged.")
            }
        }

        /** Whether a file that starts like this may be a project. No video starts with a brace. */
        fun startsLikeOne(text: String) = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t').startsWith("{")

        private fun JSONObject.write(track: ProjectTrack) {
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
            s.encoding?.let { put("convert", JSONObject().put("codec", it.codec.name.lowercase()).put("kbps", it.kbps).put("bits", it.bits)) }
        }

        private fun JSONObject.readTrack(): ProjectTrack {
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
            return ProjectTrack(
                number("sound"),
                SoundTrack(
                    SoundFrom.Videos(getInt("track")), getString("language"), getBoolean("default"), getInt("shiftMs"), level,
                    number("rate"), channels, encoding,
                ),
            )
        }

        private fun Look.toJson() = JSONObject().put("turn", turn).put("wide", wide).put("high", high)

        // Converting once meant AAC only.
        private val Sound.id get() = if (this == Sound.Converted) "aac" else "original"

        private fun <T> List<T>.toArray(write: JSONObject.(T) -> Unit) =
            JSONArray().also { array -> forEach { array.put(JSONObject().apply { write(it) }) } }

        private fun <T> JSONArray.map(read: JSONObject.() -> T): List<T> = List(length()) { getJSONObject(it).read() }
    }
}
