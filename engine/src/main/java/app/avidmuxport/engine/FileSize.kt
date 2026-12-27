// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.os.ParcelFileDescriptor
import java.io.File
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** How the picture is made if the file must not be larger than [VideoSettings.fileSize]. */
data class SizePlan(
    /** What is left for the picture. Negative if the sound alone is too large. */
    val kbps: Int,
    val soundBytes: Long,
    /** Fewer look bad with this codec, size and frame rate. */
    val goodKbps: Int,
    /** The largest usual size of a picture that still looks good, or null if none does. */
    val betterSide: Int?,
) {
    val isPossible: Boolean get() = kbps >= VideoSettings.MIN_KBPS
    val looksGood: Boolean get() = kbps >= goodKbps
}

/** What a file needs beside the packets themselves. All of it is rather too much than too little. */
private class Around(val perFrame: Int, val perSecond: Int = 0, val factor: Double = 1.0)

private val Container.around: Around
    get() = when (this) {
        // For each frame: its size, its place, its time, and when it is shown if that is another.
        Container.Mp4, Container.Mov -> Around(24)
        Container.Mkv -> Around(16)
        Container.Flv -> Around(20)
        // Packets of 188 bytes with 4 of their own, the last one of each frame filled up. Tables ten times a second.
        Container.Ts, Container.Mpg -> Around(130, 6000, 1.03)
        Container.RawH264, Container.RawHevc -> Around(0)
    }

/** For the title, chapters and what else is there only once. */
private const val ONCE = 8000

/** How much of its room the picture gets in the first try, by how close each encoder comes to its bitrate. */
private val VideoEncoder.firstTry: Double
    get() = when {
        isPhones -> 0.97
        this == VideoEncoder.SvtAv1 -> 0.93
        else -> 0.98
    }

/** The most tries for one file. */
const val SIZE_TRIES = 3

/** The usual sizes of pictures, by their shorter side. */
val USUAL_SIDES = listOf(2160, 1440, 1080, 720, 540, 480, 360, 240)

/** For the picture alone, in bits per second. */
private fun roomFor(edit: Edit, container: Container, soundBytes: Long): Double {
    val seconds = edit.segments.sumOf { it.durationUs } / 1e6
    val frames = edit.rate?.let { (seconds * it.pictures / it.seconds).toInt() } ?: edit.segments.sumOf { it.frames.count() }
    val around = container.around
    val bytes = edit.video.fileSize!! / around.factor - soundBytes - ONCE - frames.toDouble() * around.perFrame - seconds * around.perSecond
    return bytes * 8 / seconds
}

/** About what these tracks take, from what the files say about them. */
private fun aboutBytes(edit: Edit, plan: List<PlannedTrack>): Long = plan.sumOf { p ->
    val f = p.format
    val bits = when {
        f == null -> p.source!!.bitrate.takeIf { it > 0 } ?: (96_000L * p.source.channels)
        !f.codec.isLossless -> f.kbps * 1000L
        f.codec == SoundCodec.Flac -> 7L * f.rate * f.channels * f.bits / 10
        else -> 1L * f.rate * f.channels * f.bits
    }
    (bits / 8.0 * edit.segments.sumOf { it.durationUs } / 1e6).toLong()
}

/** What they really take. Reads the packets of copies. Other tracks are made for that, in this folder, as nobody knows it before. */
private fun soundBytes(edit: Edit, plan: List<PlannedTrack>, folder: File, progress: Progress?): Long = plan.sumOf { p ->
    if (p.format == null) return@sumOf edit.flat(listOf(p)).run { Native.soundBytes(sources, ranges, start, longs, ints, gains, languages) }
    if (p.format.codec == SoundCodec.Pcm) return@sumOf aboutBytes(edit, listOf(p))
    val file = File(folder, "sound")
    try {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE).use {
            edit.flat(listOf(p)).run { Native.saveSound(sources, ranges, start, longs, ints, gains, languages, SoundContainer.Mka.number, it.fd, progress) }
        }
        file.length()
    } finally {
        file.delete()
    }
}

/** What the picture gets, or null if the settings name no size. Reads a little of the files, and may try out the phone's encoder. */
fun Exporter.planSize(edit: Edit, container: Container): SizePlan? {
    if (edit.video.fileSize == null) return null
    val sound = aboutBytes(edit, planSound(edit, container))
    val picture = newPicture(edit, container)
    val fps = edit.rate?.run { pictures.toDouble() / seconds } ?: (edit.segments.sumOf { it.frames.count() } * 1e6 / edit.segments.sumOf { it.durationUs })
    val perPixel = if (picture.codec == "h264") 0.04 else 0.025
    fun good(scale: Double) = (perPixel * picture.width * picture.height * scale.pow(2) * fps / 1000).roundToInt()
    val kbps = (roomFor(edit, container, sound) / 1000 * edit.video.encoder.firstTry).coerceIn(-1.0, VideoSettings.MAX_KBPS.toDouble()).toInt()
    val side = min(picture.width, picture.height)
    return SizePlan(kbps, sound, good(1.0), USUAL_SIDES.firstOrNull { it < side && good(it / side.toDouble()) <= kbps })
}

private fun megabytes(bytes: Long) = "%.1f MB".format(java.util.Locale.ROOT, bytes / 1e6)

/** Says why the sound leaves no room, for the user. */
fun SizePlan.problem(size: Long): String? =
    if (isPossible) null
    else "The sound takes about ${megabytes(soundBytes)}, so there is no room for the picture in a file of ${megabytes(size)}. Choose a larger size, a shorter part or less sound."

/**
 * Writes the edit so that the file gets no larger than its settings say. If the encoder makes too much, it starts again
 * with fewer bits, which [onTry] hears about.
 */
internal fun Exporter.exportToSize(
    edit: Edit, container: Container, output: ParcelFileDescriptor, progress: Progress?, notes: File, onTry: (Int) -> Unit,
): ExportReport {
    val size = edit.video.fileSize!!
    val sound = soundBytes(edit, planSound(edit, container), notes, progress?.let { p -> Progress { p.onProgress(0.0) } })
    val room = roomFor(edit, container, sound) / 1000
    var kbps = (room * edit.video.encoder.firstTry).coerceAtMost(VideoSettings.MAX_KBPS.toDouble()).toInt()
    if (kbps < VideoSettings.MIN_KBPS) throw EngineException(SizePlan(kbps, sound, 0, null).problem(size)!!)
    val seconds = edit.segments.sumOf { it.durationUs } / 1e6
    var made = 0L
    for (attempt in 1..SIZE_TRIES) {
        if (attempt > 1) onTry(attempt)
        val video = edit.video.copy(kbps = kbps, fileSize = null, twoPasses = true)
        val report = export(edit.copy(video = video), container, output, progress, notes)
        val before = made
        made = output.statSize
        if (made <= size) return report
        // What was there beside the picture was as expected, so the picture has to lose all that is too much.
        val got = room + (made - size) * 8 / 1000 / seconds
        kbps = (kbps * room / got * 0.98).toInt()
        // Some encoders have a limit that no bitrate gets them below.
        if (kbps < VideoSettings.MIN_KBPS || attempt > 1 && made > before * 0.995) break
    }
    throw EngineException(
        "The encoder makes ${megabytes(made)} of this, also with the fewest bits it takes, and not the ${megabytes(size)} you chose. " +
            "Nothing was saved. Choose a smaller picture, another encoder such as HEVC or x264, or a larger size.",
    )
}
