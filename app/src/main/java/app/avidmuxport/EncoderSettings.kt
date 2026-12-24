// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.avidmuxport.engine.Effort
import app.avidmuxport.engine.NewPicture
import app.avidmuxport.engine.OutputPicture
import app.avidmuxport.engine.Quality
import app.avidmuxport.engine.SIZE_TRIES
import app.avidmuxport.engine.SizePlan
import app.avidmuxport.engine.USUAL_SIDES
import app.avidmuxport.engine.VideoEncoder
import app.avidmuxport.engine.VideoInfo
import app.avidmuxport.engine.VideoSettings
import kotlin.math.min

private val KEYFRAMES = listOf(1, 2, 3, 5, 10)
private const val USUAL_KBPS = 8000
private const val USUAL_FILE_SIZE = 25_000_000L

/** What decides how many bits the picture gets. */
private enum class Rate { Quality, Bitrate, FileSize }

private val VideoEncoder.about: String
    get() = when (this) {
        VideoEncoder.Auto -> "The phone's encoder: fast, and right for most videos. HEVC and deep colors stay HEVC, everything else becomes H.264."
        VideoEncoder.PhoneH264 -> "Fast. Everything can play H.264."
        VideoEncoder.PhoneHevc -> "Fast. HEVC needs fewer bits than H.264 and can keep 10 bits, but some old devices cannot play it."
        VideoEncoder.PhoneAv1 -> "Fast. AV1 needs the fewest bits, but only new devices play it well."
        VideoEncoder.PhoneVp9 -> "Fast. VP9 needs fewer bits than H.264. Browsers play it, but not every other player does."
        VideoEncoder.X264 -> "Slower than the phone's encoder, but it makes better pictures from the same number of bits."
        VideoEncoder.X265 -> "Slow. Makes the best HEVC video, with up to 10 bits."
        VideoEncoder.SvtAv1 -> "Slow. Makes small AV1 files, with up to 10 bits. Only new devices play AV1 well."
        VideoEncoder.Vpx -> "Very slow. Makes VP9 video, with up to 10 bits."
    }

/** A line such as "x265 (HEVC), good quality, 720p". */
fun VideoSettings.summary(): String = listOfNotNull(
    encoder.label,
    when {
        fileSize != null -> "at most ${megabytes(fileSize!!)}"
        kbps != null -> bitrateLabel(kbps!!) + if (takesTwoPasses) " in two passes" else ""
        encoder.isPhones -> null
        else -> quality.label.replaceFirstChar { it.lowercase() } + if (quality == Quality.Small || quality == Quality.Highest) "" else " quality"
    },
    effort.label.lowercase().takeUnless { encoder.isPhones || effort == Effort.Medium },
    "${side}p".takeIf { side > 0 },
    "a keyframe every ${seconds(keyframes)}".takeIf { keyframes != VideoSettings().keyframes },
).joinToString(", ")

private fun seconds(n: Int) = if (n == 1) "second" else "$n seconds"

fun bitrateLabel(kbps: Int) = "${plain(kbps / 1000.0)} Mbit/s"

private fun megabytes(bytes: Long) = "${plain(bytes / 1000 / 1000.0)} MB"

/** Reads megabytes, which have 1,000,000 bytes. */
fun parseFileSize(text: String): Long? =
    text.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { (it * 1000).toLong() * 1000 }?.takeIf { it in VideoSettings.MIN_FILE_SIZE..VideoSettings.MAX_FILE_SIZE }

/** Reads a bitrate in Mbit/s. */
fun parseBitrate(text: String): Int? =
    text.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { (it * 1000).toLong() }?.takeIf { it in VideoSettings.MIN_KBPS..VideoSettings.MAX_KBPS }?.toInt()

/** Says so if the size of a file leaves little for the picture, and what would look better. */
fun sizeWarning(plan: SizePlan?, picture: NewPicture, encoder: VideoEncoder): String? {
    if (plan == null || !plan.isPossible || plan.looksGood) return null
    return "About ${bitrateLabel(plan.kbps / 10 * 10)} is little for ${picture.width}×${picture.height}, so the picture will look blocky or blurred. " +
        (plan.betterSide?.let { "${it}p suits this file size better: choose it under \"Size of the picture\"." } ?: "A shorter part or a larger file looks better.") +
        if (picture.codec == "h264" && encoder.isPhones) " The phone's H.264 encoder may not get that small at all. The export then stops without a file." else ""
}

fun freeMemory(context: Context): Long =
    ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.availMem

/** Android stops apps when the memory runs out, and with them the export. */
fun memoryWarning(encoder: VideoEncoder, picture: NewPicture, free: Long): String? {
    val needed = encoder.memoryFor(picture.width, picture.height)
    if (encoder.isPhones || needed < free) return null
    return "${encoder.label} needs about ${plain(needed / 100_000_000 / 10.0)} GB of memory for a picture of this size, but only " +
        "${plain(free / 100_000_000 / 10.0)} GB are free. Android may stop the app. A smaller picture or the phone's encoder needs less."
}

/** Whether the user wants the phone's decoder, and why it cannot be used for this edit. The app needs a moment to find that out. */
data class Decoding(val wanted: Boolean, val problem: String?, val isKnown: Boolean) {
    val byPhone get() = wanted && isKnown && problem == null
}

/** How the picture is encoded, folded away behind what is chosen now. [usual] is what the app does with every video. */
@Composable
fun EncoderSettings(
    now: VideoSettings, usual: VideoSettings, info: VideoInfo, output: OutputPicture?, decoding: Decoding,
    onChange: (VideoSettings) -> Unit, onUsual: (VideoSettings) -> Unit, onPhoneDecoder: (Boolean) -> Unit,
) =
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        var open by rememberSaveable { mutableStateOf(false) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Encoder settings", color = MaterialTheme.colorScheme.onSurface)
                if (!open) Small(now.summary() + if (decoding.byPhone) ", decoded by the phone" else "")
            }
            TextButton({ open = !open }) { Text(if (open) "Hide" else "Change") }
        }
        if (!open) return@Column
        val encoders = remember { VideoEncoder.usable() }
        Picker(now.encoder.label, encoders, { it.label }) { onChange(now.copy(encoder = it)) }
        Small(now.encoder.about)

        Text("Quality", style = MaterialTheme.typography.bodyMedium)
        val qualities = if (now.encoder.isPhones) listOf(null) else Quality.entries
        val rate = when { now.fileSize != null -> Rate.FileSize; now.kbps != null -> Rate.Bitrate; else -> Rate.Quality }
        Chips(
            qualities.map { Rate.Quality to it } + (Rate.Bitrate to null) + (Rate.FileSize to null),
            rate to now.quality.takeIf { rate == Rate.Quality && !now.encoder.isPhones },
            { (by, quality) -> when (by) { Rate.Quality -> quality?.label ?: "Automatic"; Rate.Bitrate -> "By bitrate"; Rate.FileSize -> "By file size" } },
        ) { (by, quality) ->
            onChange(
                now.copy(
                    kbps = if (by == Rate.Bitrate) now.kbps ?: USUAL_KBPS else null, fileSize = if (by == Rate.FileSize) now.fileSize ?: USUAL_FILE_SIZE else null,
                    quality = quality ?: now.quality,
                ),
            )
        }
        now.fileSize?.let { size ->
            NumberSetting("File size", "MB", plain(size / 1000 / 1000.0), "With the sound, the file gets no larger than this. 1 MB is 1,000,000 bytes.", ::parseFileSize) {
                onChange(now.copy(fileSize = it))
            }
            Small((if (now.takesTwoPasses) "It looks at the whole video first, so it encodes twice. " else "") + "If the file still gets too large, the app tries again, at most $SIZE_TRIES times in all.")
        }
        now.kbps?.let { kbps ->
            NumberSetting("Bitrate", "Mbit/s", plain(kbps / 1000.0), "This decides the size: 8 Mbit/s make 1 MB for each second.", ::parseBitrate) { onChange(now.copy(kbps = it)) }
            if (now.canChoosePasses) SwitchRow("Two passes", null, "Looks at the whole video first. Takes longer, and meets the bitrate better.", now.twoPasses) { onChange(now.copy(twoPasses = it)) }
            else if (now.takesTwoPasses) Small("It looks at the whole video first to meet the bitrate, so it encodes twice.")
        }

        if (!now.encoder.isPhones) {
            Text("Speed", style = MaterialTheme.typography.bodyMedium)
            Chips(Effort.entries, now.effort, { it.label }) { onChange(now.copy(effort = it)) }
            Small("Slower makes ${if (now.kbps == null) "smaller files" else "better pictures"}.")
        }

        val own = output?.size?.run { min(width, height) } ?: min(info.width, info.height)
        val sides = (USUAL_SIDES + now.side).filter { it in 1..<own }.distinct().sortedDescending()
        Setting("Size of the picture") {
            Picker(if (now.side in 1..<own) "${now.side}p" else "Unchanged", listOf(0) + sides, { if (it == 0) "Unchanged (${own}p)" else "${it}p" }) { onChange(now.copy(side = it)) }
        }
        Setting("Keyframe at least every") {
            Picker(seconds(now.keyframes), (KEYFRAMES + now.keyframes).distinct().sorted(), ::seconds) { onChange(now.copy(keyframes = it)) }
        }
        Small("Without re-encoding, a video can only be cut at keyframes. Fewer of them make smaller files.")
        Text("Decoder", style = MaterialTheme.typography.bodyMedium)
        Chips(
            listOf(false, true), decoding.byPhone, { if (it) "The phone's" else "Software" }, isPossible = { !it || decoding.isKnown && decoding.problem == null },
            onChoose = onPhoneDecoder,
        )
        Small("The phone's decoder saves battery, above all with 4K, but it can take longer. The pictures are the same: the app compares some of them before it begins. This choice counts for every video.")
        // Who wants it is told below.
        if (!decoding.wanted) decoding.problem?.let { Small("The phone's decoder cannot be used here. $it") }
        if (now != usual) Row {
            TextButton({ onChange(usual) }) { Text("Reset") }
            TextButton({ onUsual(now) }) { Text("Use for every video") }
        }
    }
