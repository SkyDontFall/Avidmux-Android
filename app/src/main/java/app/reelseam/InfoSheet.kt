// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.text.format.Formatter
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.reelseam.engine.EngineException
import app.reelseam.engine.Fact
import app.reelseam.engine.FrameIndex
import app.reelseam.engine.Languages
import app.reelseam.engine.OtherTrack
import app.reelseam.engine.TrackKind
import app.reelseam.engine.VideoDetails
import app.reelseam.engine.VideoInfo
import app.reelseam.engine.details
import app.reelseam.engine.tagsOf
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A heading with lines of a name and a value. */
class InfoPart(val title: String, val lines: List<Pair<String, String>>)

/** Everything that this app knows about one of the videos. */
@Composable
fun InfoSheet(video: OpenVideo, onDismiss: () -> Unit) = Sheet("About this video", onDismiss) {
    val context = LocalContext.current
    val details by produceState<VideoDetails?>(null, video) {
        value = withContext(Dispatchers.Default) {
            try {
                video.source.details()
            } catch (_: EngineException) {
                null
            }
        }
    }
    val file = listOf("Name" to video.name, "Size" to Formatter.formatFileSize(context, video.size))
    SelectionContainer {
        Column {
            for (part in infoParts(video.source.info, video.source.index, details, file)) {
                Text(
                    part.title, Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall,
                )
                for ((name, value) in part.lines) Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text(name, Modifier.weight(2f).padding(end = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    Text(value, Modifier.weight(3f), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** [file] is what the engine does not know. The [details] come a little later. */
fun infoParts(info: VideoInfo, index: FrameIndex, details: VideoDetails?, file: List<Pair<String, String>>): List<InfoPart> = buildList {
    fun part(title: String, vararg lines: Pair<String, String?>) {
        val said = lines.mapNotNull { (name, value) -> value?.ifEmpty { null }?.let { name to it } }
        if (said.isNotEmpty()) add(InfoPart(title, said))
    }
    part("File", *file.toTypedArray(), "Type" to details?.format, "Length" to formatTime(index.durationUs))
    part(
        "Picture",
        "Codec" to listOfNotNull(codecLabel(info.codec), details?.profile?.ifEmpty { null }, details?.level?.ifEmpty { null }?.let { "level $it" }).joinToString(),
        "Size" to "${info.width}×${info.height}",
        "Rotation" to "${info.rotation}°".takeIf { info.rotation != 0 },
        "Shape of the pixels" to String.format(Locale.ROOT, "%.3f to 1", info.pixelAspect).takeIf { abs(info.pixelAspect - 1) > 0.004 },
        "Frame rate" to index.rateText,
        "Frames" to "${index.count}",
        "Keyframes" to if (index.keyframeCount == 0) "none" else "${index.keyframeCount}, every ${formatTime(index.durationUs / index.keyframeCount)} on average",
        "Bit rate" to bitrate(info.videoBitrate),
        "Pixels" to listOfNotNull("${info.bitDepth} bits per channel", details?.pixels?.let(::sampling), "interlaced".takeIf { details?.interlaced == true }).joinToString(),
        "Colors" to details?.run { listOf(primaries, transfer, matrix).distinct().filter { it.isNotEmpty() }.joinToString(transform = ::colorLabel) },
        "Range" to when (details?.range) { "tv" -> "limited"; "pc" -> "full"; else -> null },
        "HDR" to hdrText(info, details),
    )
    info.audio.forEachIndexed { i, t ->
        part(
            if (info.audio.size == 1) "Sound" else "Sound, track ${i + 1}",
            "Codec" to codecLabel(t.codec) + details?.sounds?.getOrNull(i)?.ifEmpty { null }?.let { ", $it" }.orEmpty(),
            "Name" to t.name,
            "Language" to t.language.takeIf { it.isNotEmpty() && it != "und" }?.let(Languages::nameOf),
            "Channels" to t.layout.ifEmpty { "${t.channels}" },
            "Sample rate" to kilohertz(t.sampleRate) + if (t.bits > 0) ", ${t.bits} bits" else "",
            "Bit rate" to t.bitrate.takeIf { it > 0 }?.let(::bitrate),
        )
    }
    part("Other tracks", *info.others.map { it.label to listOfNotNull(it.name.ifEmpty { null }, it.note).joinToString().ifEmpty { "—" } }.toTypedArray())
    part("Chapters", *info.chapters.mapIndexed { i, c -> formatTime(c.startUs.coerceAtLeast(0)) to c.name.ifBlank { "Chapter ${i + 1}" } }.toTypedArray())
    part("What the file tells", *Fact.entries.flatMap { fact -> info.tagsOf(fact).map { it.readable }.distinct().map { fact.label to it } }.toTypedArray())
}

/** Such as "25 frames per second". */
private val FrameIndex.rateText: String
    get() {
        val first = endUs(0) - startUs(0)
        val rate = plain(Math.round(count * 1e9 / durationUs) / 1000.0)
        return if ((0..lastFrame).all { abs(endUs(it) - startUs(it) - first) < 2_000 }) "$rate per second" else "changes, $rate per second on average"
    }

private fun bitrate(bits: Long) = if (bits < 1_000_000) "${(bits + 500) / 1000} kbit/s" else String.format(Locale.ROOT, "%.1f Mbit/s", bits / 1e6)

/** How often the color of the picture is stored, from FFmpeg's name for the layout of the pixels. */
private fun sampling(pixels: String): String? = when {
    pixels.startsWith("gray") -> "without color"
    "444" in pixels || pixels.startsWith("gbr") || pixels.startsWith("rgb") || pixels.startsWith("bgr") -> "4:4:4"
    "422" in pixels -> "4:2:2"
    "420" in pixels || pixels.startsWith("nv12") || pixels.startsWith("p01") -> "4:2:0"
    else -> null
}

private fun colorLabel(name: String): String = when (name) {
    "bt709" -> "BT.709"
    "bt2020", "bt2020nc", "bt2020c", "bt2020-10", "bt2020-12" -> "BT.2020"
    "smpte2084" -> "PQ"
    "arib-std-b67" -> "HLG"
    "smpte170m", "bt470bg" -> "BT.601"
    "smpte432" -> "Display P3"
    "iec61966-2-1" -> "sRGB"
    else -> name
}

private fun hdrText(info: VideoInfo, details: VideoDetails?): String? {
    val kinds = listOfNotNull(
        details?.dolbyVision?.let { (profile, base) -> "Dolby Vision, profile $profile" + if (base > 0) ".$base" else "" },
        "HDR10+".takeIf { details?.hdr10Plus == true },
        "HLG".takeIf { info.transfer == "arib-std-b67" },
        "HDR10".takeIf { info.transfer == "smpte2084" && details?.screenNits != null },
        "PQ".takeIf { info.transfer == "smpte2084" && details?.screenNits == null },
    )
    val light = listOfNotNull(
        details?.screenNits?.let { "made on a screen with up to ${plain(Math.round(it.endInclusive).toDouble())} nits" },
        details?.brightestNits?.let { "brightest point $it nits" },
        details?.averageNits?.let { "brightest frame $it nits on average" },
    )
    return (kinds + light).joinToString().ifEmpty { null }
}

/** What kind of track this is. */
val OtherTrack.label: String
    get() {
        val spoken = language.takeIf { it.isNotEmpty() && it != "und" }?.let { ", " + Languages.nameOf(it) }.orEmpty()
        return when (kind) {
            TrackKind.Subtitles -> (if (text != null) "Subtitles" else "Subtitles as pictures") + spoken
            TrackKind.Picture -> "Picture"
            TrackKind.File -> "Attached file"
            TrackKind.Video -> "Another video"
            TrackKind.Sound -> "Sound that cannot be read"
            TrackKind.Data -> when (mark.lowercase()) {
                "tmcd" -> "Time code"
                "gpmd", "camm", "mebx", "rtmd", "djmd", "dbgi" -> "Notes of the camera"
                else -> "Data"
            }
        }
    }

/** What there is in it, and what the user may not expect in such a track. */
private val OtherTrack.note: String?
    get() = listOfNotNull(text?.let { "${it.label}, ${texts(it.count)}" }, "may say where the camera was".takeIf { mayHoldPlace }).joinToString().ifEmpty { null }

/** Says which tracks no export can keep, or null if there are none. */
fun leftOutText(all: List<OtherTrack>): String? {
    val others = all.filter { it.text == null }
    if (others.isEmpty()) return null
    val names = others.groupingBy { it.label.replaceFirstChar { c -> c.lowercase() } }.eachCount().map { (name, n) -> if (n > 1) "$name ($n)" else name }
    return "Not exported: ${names.joinToString("; ")}." + if (others.any { it.mayHoldPlace }) " So the place that the camera may have noted there is gone, too." else ""
}
