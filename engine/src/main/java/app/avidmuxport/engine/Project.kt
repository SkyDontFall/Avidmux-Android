// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A video a project refers to. Size and frame count tell whether a file is still the same one. */
data class ProjectSource(val uri: String, val name: String, val size: Long, val frames: Int)

/** Frames [first] to [last] of the project's source number [source]. */
data class ProjectSegment(val source: Int, val first: Int, val last: Int)

/** What the user chose for exports. A null [container] leaves the choice to the main video. */
data class ExportChoices(val container: Container? = null, val sound: Sound = Sound.Original)

/**
 * A saved edit. The first source is the main video, as long as the edit uses it. Files hold JSON with a
 * version number, frames by number and videos by reference; never any video itself.
 */
data class Project(
    val sources: List<ProjectSource>, val segments: List<ProjectSegment>,
    val markStart: Int, val markEnd: Int, val position: Int, val export: ExportChoices = ExportChoices(),
) {
    init {
        require(segments.isNotEmpty()) { "no segments" }
        for (s in segments) {
            require(s.source in sources.indices) { "no source ${s.source}" }
            require(s.first in 0..s.last && s.last < sources[s.source].frames) { "bad segment $s" }
        }
        val frames = segments.sumOf { it.last - it.first + 1L }
        require(markStart in 0..markEnd && markEnd < frames && position in 0..<frames) { "bad markers or position" }
    }

    /** The edit, given the opened videos in the order of [sources]. */
    fun toDraft(videos: List<Footage>): Draft {
        require(videos.size == sources.size && videos.indices.all { videos[it].index.count == sources[it].frames })
        return Draft(Timeline.of(segments.map { Segment(videos[it.source], it.first..it.last) }), markStart..markEnd, position)
    }

    fun toJson(): String = JSONObject()
        .put("format", FORMAT)
        .put("version", VERSION)
        .put("sources", sources.toArray { put("uri", it.uri).put("name", it.name).put("size", it.size).put("frames", it.frames) })
        .put("segments", segments.toArray { put("source", it.source).put("first", it.first).put("last", it.last) })
        .put("markers", JSONObject().put("first", markStart).put("last", markEnd))
        .put("position", position)
        .put("export", JSONObject().put("container", export.container?.extension).put("sound", export.sound.id))
        .toString(1)

    companion object {
        private const val FORMAT = "avidmuxport-project"
        private const val VERSION = 1

        /** [describe] gives the file of each video; [main] comes first if the edit uses it. */
        fun of(draft: Draft, main: Footage, export: ExportChoices, describe: (Footage) -> ProjectSource): Project {
            val segments = draft.timeline.segments
            val videos = (listOf(main) + segments.map { it.source }).distinct().filter { v -> segments.any { it.source == v } }
            return Project(
                videos.map(describe),
                segments.map { ProjectSegment(videos.indexOf(it.source), it.frames.first, it.frames.last) },
                draft.marked.first, draft.marked.last, draft.frame, export,
            )
        }

        /** Throws [EngineException] when this is not a project this version can read. */
        fun fromJson(text: String): Project {
            try {
                val json = JSONObject(text)
                if (json.optString("format") != FORMAT) throw EngineException("This is not an AvidmuxPort project.")
                if (json.getInt("version") > VERSION)
                    throw EngineException("This project was saved by a newer version of the app. Update the app to open it.")
                val markers = json.getJSONObject("markers")
                val export = json.optJSONObject("export") ?: JSONObject()
                return Project(
                    json.getJSONArray("sources").map { ProjectSource(getString("uri"), getString("name"), getLong("size"), getInt("frames")) },
                    json.getJSONArray("segments").map { ProjectSegment(getInt("source"), getInt("first"), getInt("last")) },
                    markers.getInt("first"), markers.getInt("last"), json.getInt("position"),
                    ExportChoices(
                        Container.entries.find { it.extension == export.optString("container") },
                        Sound.entries.find { it.id == export.optString("sound") } ?: Sound.Original,
                    ),
                )
            } catch (_: JSONException) {
                throw EngineException("This project file is damaged.")
            } catch (_: IllegalArgumentException) {
                throw EngineException("This project file is damaged.")
            }
        }

        /** Whether a file that starts like this may be a project. No video starts with a brace. */
        fun startsLikeOne(text: String) = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t').startsWith("{")

        private val Sound.id get() = name.lowercase()

        private fun <T> List<T>.toArray(write: JSONObject.(T) -> Unit) =
            JSONArray().also { array -> forEach { array.put(JSONObject().apply { write(it) }) } }

        private fun <T> JSONArray.map(read: JSONObject.() -> T): List<T> = List(length()) { getJSONObject(it).read() }
    }
}
