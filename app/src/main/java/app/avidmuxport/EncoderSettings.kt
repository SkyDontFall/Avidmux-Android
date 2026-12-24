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
import app.avidmuxport.engine.Quality
import app.avidmuxport.engine.VideoEncoder
import app.avidmuxport.engine.VideoInfo
import app.avidmuxport.engine.VideoSettings
import kotlin.math.min

private val SIDES = listOf(2160, 1440, 1080, 720, 540, 480, 360, 240)
private val KEYFRAMES = listOf(1, 2, 3, 5, 10)
private const val USUAL_KBPS = 8000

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
        kbps != null -> bitrateLabel(kbps!!) + if (takesTwoPasses) " in two passes" else ""
        encoder.isPhones -> null
        else -> quality.label.replaceFirstChar { it.lowercase() } + if (quality == Quality.Small || quality == Quality.Highest) "" else " quality"
    },
    effort.label.lowercase().takeUnless { encoder.isPhones || effort == Effort.Medium },
    "${side}p".takeIf { side > 0 },
    "a keyframe every ${seconds(keyframes)}".takeIf { keyframes != VideoSettings().keyframes },
).joinToString(", ")

private fun seconds(n: Int) = if (n == 1) "second" else "$n seconds"

private fun bitrateLabel(kbps: Int) = "${plain(kbps / 1000.0)} Mbit/s"

/** Reads a bitrate in Mbit/s. */
fun parseBitrate(text: String): Int? =
    text.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { (it * 1000).toLong() }?.takeIf { it in VideoSettings.MIN_KBPS..VideoSettings.MAX_KBPS }?.toInt()

fun freeMemory(context: Context): Long =
    ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.availMem

/** Android stops apps when the memory runs out, and with them the export. */
fun memoryWarning(encoder: VideoEncoder, picture: NewPicture, free: Long): String? {
    val needed = encoder.memoryFor(picture.width, picture.height)
    if (encoder.isPhones || needed < free) return null
    return "${encoder.label} needs about ${plain(needed / 100_000_000 / 10.0)} GB of memory for a picture of this size, but only " +
        "${plain(free / 100_000_000 / 10.0)} GB are free. Android may stop the app. A smaller picture or the phone's encoder needs less."
}

/** How the picture is encoded, folded away behind what is chosen now. [usual] is what the app does with every video. */
@Composable
fun EncoderSettings(now: VideoSettings, usual: VideoSettings, info: VideoInfo, onChange: (VideoSettings) -> Unit, onUsual: (VideoSettings) -> Unit) =
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        var open by rememberSaveable { mutableStateOf(false) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Encoder settings", color = MaterialTheme.colorScheme.onSurface)
                if (!open) Small(now.summary())
            }
            TextButton({ open = !open }) { Text(if (open) "Hide" else "Change") }
        }
        if (!open) return@Column
        val encoders = remember { VideoEncoder.usable() }
        Picker(now.encoder.label, encoders, { it.label }) { onChange(now.copy(encoder = it)) }
        Small(now.encoder.about)

        Text(if (now.encoder.isPhones) "Bitrate" else "Quality", style = MaterialTheme.typography.bodyMedium)
        // Null stands for a bitrate that the user types.
        if (now.encoder.isPhones) Chips(listOf(false, true), now.kbps != null, { if (it) "Choose" else "Automatic" }) { onChange(now.copy(kbps = if (it) now.kbps ?: USUAL_KBPS else null)) }
        else Chips(Quality.entries + null, now.quality.takeIf { now.kbps == null }, { it?.label ?: "By bitrate" }) {
            onChange(if (it == null) now.copy(kbps = now.kbps ?: USUAL_KBPS) else now.copy(kbps = null, quality = it))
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

        val own = min(info.width, info.height)
        val sides = (SIDES + now.side).filter { it in 1..<own }.distinct().sortedDescending()
        Setting("Size of the picture") {
            Picker(if (now.side in 1..<own) "${now.side}p" else "Unchanged", listOf(0) + sides, { if (it == 0) "Unchanged (${own}p)" else "${it}p" }) { onChange(now.copy(side = it)) }
        }
        Setting("Keyframe at least every") {
            Picker(seconds(now.keyframes), (KEYFRAMES + now.keyframes).distinct().sorted(), ::seconds) { onChange(now.copy(keyframes = it)) }
        }
        Small("Without re-encoding, a video can only be cut at keyframes. Fewer of them make smaller files.")
        if (now != usual) Row {
            TextButton({ onChange(usual) }) { Text("Reset") }
            TextButton({ onUsual(now) }) { Text("Use for every video") }
        }
    }
