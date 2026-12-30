// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import org.json.JSONObject

/** What a file says about itself, or about its track number [track]. */
data class Tag(val key: String, val value: String, val track: Int? = null)

/** What tags tell about the user. The app asks for each kind whether it may go into new files. */
enum class Fact { Place, Date, Title, Comment, Person, Device, Other }

/** The place in a video where a chapter begins, in microseconds after its first frame. */
data class Chapter(val startUs: Long, val name: String)

enum class TrackKind { Subtitles, Data, Picture, File, Video, Sound }

/**
 * A track that is neither the video nor sound this app can use. [mark] is the four letters some files have for its kind.
 * Only subtitles that this app can read have a [text].
 */
data class OtherTrack(
    val kind: TrackKind, val codec: String, val mark: String = "", val text: SubtitleInfo? = null, val language: String = "", val name: String = "",
    val isDefault: Boolean = false,
) {
    /** Whether cameras are known to note in such tracks where they are. */
    val mayHoldPlace: Boolean get() = kind == TrackKind.Data && mark.lowercase() in PLACES || text?.tellsPlace == true

    private companion object {
        /** GoPro, Google, Apple, Sony, DJI and others. */
        val PLACES = setOf("gpmd", "camm", "mebx", "rtmd", "djmd", "dbgi", "gps", "gps0", "nmea", "fdsc", "3gf")
    }
}

/** FFmpeg's names for what apps for QuickTime and Android call otherwise, or for what files keep in several languages. */
internal val Tag.plainKey: String
    get() {
        val key = key.lowercase().removePrefix("com.apple.quicktime.").removePrefix("com.android.")
        return when (key) {
            "location.iso6709", "recording_location" -> "location"
            "creationdate", "date_recorded", "date_released", "year" -> "date"
            "manufacturer" -> "make"
            "information" -> "comment"
            "author" -> "artist"
            "name" -> "title"
            else -> key.replace(LANGUAGE, "")
        }
    }

private val LANGUAGE = Regex("-[a-z]{3}$")

/** Which kind of fact this is, or null if it only says how the file was made. */
val Tag.fact: Fact?
    get() {
        val key = plainKey
        return when {
            key in TECHNICAL || value in MADE_UP || key.startsWith("video.") || key.startsWith("_statistics") || key.startsWith("number_of_") || key.startsWith("id3v2_priv") -> null
            // Tracks repeat what the file says, or name their maker.
            track != null && key != "title" && !PLACE.containsMatchIn(key) -> null
            PLACE.containsMatchIn(key) -> Fact.Place
            "date" in key || key == "creation_time" -> Fact.Date
            key in setOf("title", "album", "show", "service_name", "sort_name", "sort_album", "sort_show") -> Fact.Title
            key in setOf("comment", "description", "synopsis", "lyrics", "keywords", "summary") -> Fact.Comment
            key.removePrefix("sort_").removePrefix("original_") in PEOPLE -> Fact.Person
            key in setOf("make", "model", "software", "firmware", "version", "host_computer", "serial_number") || key.startsWith("camera") || key.startsWith("lens") -> Fact.Device
            else -> Fact.Other
        }
    }

private val PLACE = Regex("location|gps|latitude|longitude|altitude|geotag")
private val PEOPLE = setOf(
    "artist", "album_artist", "composer", "performer", "performers", "director", "producer", "writer", "publisher", "copyright", "encoded_by", "service_provider", "account_id",
)
private val TECHNICAL = setOf(
    "major_brand", "minor_version", "compatible_brands", "encoder", "encoding_tool", "handler_name", "vendor_id", "duration", "bps", "rotate", "timecode", "language",
    "variant_bitrate", "capture.fps", "stereo_mode", "alpha_mode", "mimetype", "filename", "creation_tool", "metadatacreator", "hasvideo", "hasaudio", "hasmetadata",
    "haskeyframes", "cansseektoend", "canseektoend", "lasttimestamp", "lastkeyframetimestamp", "datasize", "videosize", "audiosize",
)

/** What FFmpeg writes into TS files if nobody gives a name. */
private val MADE_UP = setOf("Service01", "FFmpeg")

/** Every fact of a kind that a video tells, each once. */
fun VideoInfo.tagsOf(fact: Fact): List<Tag> = tags.filter { it.fact == fact }.distinctBy { it.plainKey to it.value }

/** What a new file of this type can keep, by FFmpeg's names. extras_test in the engine proves it. */
fun Container.stores(tag: Tag): Boolean {
    val key = tag.plainKey
    if (tag.track != null) return key == "title" && storesLook
    return when (this) {
        Container.Mp4 -> key in COMMON || key in setOf(
            "album_artist", "composer", "grouping", "lyrics", "description", "synopsis", "show", "episode_id", "network", "keywords",
        )
        Container.Mov -> key in COMMON || key == "make" || key == "model"
        Container.Mkv -> true
        Container.Flv -> key != "creation_time"
        Container.Ts -> key == "title"
        Container.Mpg, Container.RawH264, Container.RawHevc -> false
    }
}

private val COMMON = setOf("title", "artist", "album", "date", "comment", "genre", "copyright", "location", "creation_time")

/** Whether files of this type can hold chapters. */
val Container.storesChapters: Boolean get() = storesLook

/** The tags of a new file made from this video, without these facts and what this type of file cannot store. What the user [wrote] counts first. */
internal fun VideoInfo.tagsFor(container: Container, without: Set<Fact>, wrote: Map<String, String> = emptyMap()): Map<String, String> {
    val kept = tags.filter { it.track == null && it.fact != null && it.fact !in without && container.stores(it) }
    // The first of several, but the usual name before all others.
    return kept.sortedBy { it.key.lowercase() != it.plainKey }.associateByFirst({ it.plainKey }) { it.value } +
        wrote.filter { (key, value) -> value.isNotBlank() && container.stores(Tag(key, value)) }
}

private fun <T> List<T>.associateByFirst(key: (T) -> String, value: (T) -> String): Map<String, String> =
    LinkedHashMap<String, String>().also { map -> forEach { map.putIfAbsent(key(it), value(it)) } }

/** What only people want to know about a video. Empty texts and nulls stand for what it does not say. */
data class VideoDetails(
    val format: String, val profile: String, val level: String, val pixels: String,
    val range: String, val primaries: String, val transfer: String, val matrix: String, val interlaced: Boolean,
    val hdr10Plus: Boolean, val screenNits: ClosedFloatingPointRange<Double>?, val brightestNits: Int?, val averageNits: Int?,
    /** The profile, with what the video looks like without it. */
    val dolbyVision: Pair<Int, Int>?,
    /** The profile of each audio track. */
    val sounds: List<String>,
)

/** Reads and decodes a little, so not for the main thread. */
fun VideoSource.details(): VideoDetails = JSONObject(Native.describeDetails(handle)).run {
    VideoDetails(
        getString("format"), getString("profile"), getString("level"), getString("pixels"),
        getString("range"), getString("primaries"), getString("transfer"), getString("matrix"), getBoolean("interlaced"),
        getBoolean("hdr10plus"), if (has("screenMax")) getDouble("screenMin")..getDouble("screenMax") else null,
        if (has("brightest")) getInt("brightest") else null, if (has("average")) getInt("average").takeIf { it > 0 } else null,
        if (has("dolbyVision")) getInt("dolbyVision") to getInt("dolbyBase") else null,
        getJSONArray("sounds").let { list -> List(list.length()) { list.getString(it) } },
    )
}
