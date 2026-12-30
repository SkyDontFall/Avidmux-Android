// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import org.json.JSONObject

/** What is known about subtitles made of text. [begin] is the first of them. ASS files with the same [styles] can be joined. */
data class SubtitleInfo(val codec: String, val count: Int, val begin: String, val tellsPlace: Boolean = false, val styles: String = "") {
    /** Whether it says how the text looks and where it stands, which only MKV files keep. */
    val hasStyles get() = codec == "ass"
}

/** A subtitle file that the user added. Edits and projects hold the text itself, as it is small. */
data class SubtitleFile(val name: String, val text: String) {
    /** Throws [EngineException] if this is no subtitle file. */
    val info: SubtitleInfo by lazy {
        JSONObject(Native.describeSubtitles(text)).toSubtitleInfo()
    }

    override fun toString() = name

    companion object {
        /** Larger files are something else, or have fonts and drawings in them. */
        const val MOST_BYTES = 4_000_000

        /** The usual codings of old files, the most usual first. */
        val CODINGS: List<Pair<String, String>> = listOf(
            "windows-1252" to "Western", "windows-1250" to "Central European", "windows-1251" to "Cyrillic", "windows-1253" to "Greek", "windows-1254" to "Turkish",
            "windows-1255" to "Hebrew", "windows-1256" to "Arabic", "windows-1257" to "Baltic", "windows-1258" to "Vietnamese", "windows-874" to "Thai",
            "Shift_JIS" to "Japanese", "GB18030" to "Chinese, simplified", "Big5" to "Chinese, traditional", "EUC-KR" to "Korean", "KOI8-R" to "Russian (KOI8-R)",
        ).filter { Charset.isSupported(it.first) }

        /** The text, if the file says or shows how it is coded: any kind of Unicode. Else null, and only the user can tell. */
        fun decode(bytes: ByteArray): String? {
            fun starts(vararg mark: Int) = bytes.size >= mark.size && mark.indices.all { bytes[it] == mark[it].toByte() }
            return when {
                starts(0xEF, 0xBB, 0xBF) -> String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
                starts(0xFF, 0xFE) -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
                starts(0xFE, 0xFF) -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
                // Only UTF-16 has zeros in text: every other byte of the letters A to Z.
                0 in bytes -> String(bytes, if (bytes.indexOf(0) % 2 == 1) Charsets.UTF_16LE else Charsets.UTF_16BE)
                else -> try {
                    Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
                } catch (_: CharacterCodingException) {
                    null
                }
            }
        }

        fun decode(bytes: ByteArray, coding: String): String = String(bytes, Charset.forName(coding))
    }
}

internal fun JSONObject.toSubtitleInfo() =
    SubtitleInfo(getString("codec"), getInt("cues"), getString("begin"), getBoolean("place"), getString("styles"))

/** Where a subtitle track of the result comes from. */
sealed interface SubtitlesFrom {
    /** Each part's own video. Those with fewer subtitle tracks have none there. */
    data class Videos(val track: Int) : SubtitlesFrom

    /** Files that each belong to a video and follow its cuts. The one under null has the times of the edit, as an added sound has. */
    data class Added(val files: Map<Footage?, SubtitleFile>) : SubtitlesFrom {
        constructor(file: SubtitleFile, video: Footage) : this(mapOf(video to file))
    }
}

/** A subtitle track of the result. Viewers can turn it on and off; if it is [isDefault], it is on at first. */
data class SubtitleTrack(val from: SubtitlesFrom, val language: String = SoundTrack.UNKNOWN_LANGUAGE, val name: String = "", val isDefault: Boolean = false) {
    /** What this track has in each of these videos that has some. */
    fun infoIn(videos: List<Footage>): Map<Footage, SubtitleInfo> = when (from) {
        is SubtitlesFrom.Videos -> videos.mapNotNull { v -> v.info.subtitles.getOrNull(from.track)?.text?.let { v to it } }.toMap()
        // Every edit has a first video, which stands for the edit itself.
        is SubtitlesFrom.Added -> filesIn(from, videos).mapValues { it.value.info }
    }

    private fun filesIn(from: SubtitlesFrom.Added, videos: List<Footage>): Map<Footage, SubtitleFile> =
        videos.mapIndexedNotNull { i, v -> (from.files[v] ?: from.files[null].takeIf { i == 0 })?.let { v to it } }.toMap()

    companion object {
        /** Every subtitle track that these parts have, described as in the first video with one of that number. */
        fun allOf(parts: List<Segment>): List<SubtitleTrack> {
            val videos = parts.map { it.source }.distinct()
            return List(videos.maxOfOrNull { it.info.subtitles.size } ?: 0) { n ->
                val like = videos.firstNotNullOf { it.info.subtitles.getOrNull(n) }
                SubtitleTrack(SubtitlesFrom.Videos(n), like.language.ifEmpty { SoundTrack.UNKNOWN_LANGUAGE }, like.name, like.isDefault)
            }
        }
    }
}

/** The subtitles made of text. Exports can keep them. */
val VideoInfo.subtitles: List<OtherTrack> get() = others.filter { it.text != null }

/** Whether files of this type can hold subtitles made of text. */
val Container.storesSubtitles: Boolean get() = storesLook

/** Whether they also keep how the text looks. */
val Container.storesStyles: Boolean get() = this == Container.Mkv

/** The tracks with text in these parts. With the place left out, those that tell it are gone; with the title, their names. */
fun List<SubtitleTrack>.kept(parts: List<Segment>, leaveOut: Set<Fact>): List<SubtitleTrack> {
    val videos = parts.map { it.source }.distinct()
    return filter { track ->
        val infos = track.infoIn(videos).values
        infos.isNotEmpty() && (Fact.Place !in leaveOut || infos.none { it.tellsPlace })
    }.map { if (Fact.Title in leaveOut) it.copy(name = "") else it }
}
