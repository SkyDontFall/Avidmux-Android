// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import app.avidmuxport.engine.AudioTrack
import app.avidmuxport.engine.Channels
import app.avidmuxport.engine.SoundFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/** Reads 1:02:03.456, 02:03 or 83.5 as microseconds. Null if it is not a time. */
fun parseTime(text: String): Long? {
    val parts = text.trim().replace(',', '.').split(':')
    if (parts.size > 3 || parts.dropLast(1).any { p -> p.isEmpty() || p.length > 6 || !p.all { it in '0'..'9' } }) return null
    if (!Regex("[0-9]{1,6}(\\.[0-9]*)?").matches(parts.last())) return null
    return (parts.fold(0.0) { sum, p -> sum * 60 + p.toDouble() } * 1_000_000).roundToLong()
}

/** 1:02:03.456, or 02:03.456 when under an hour. */
fun formatTime(us: Long): String {
    val ms = (us + 500) / 1000
    val h = ms / 3_600_000
    val rest = String.format(Locale.ROOT, "%02d:%02d.%03d", ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)
    return if (h > 0) "$h:$rest" else rest
}

/** Such as "+3.5 dB". */
fun decibels(db: Double): String =
    (if (db > 0.05) "+" else if (db < -0.05) "−" else "") + String.format(Locale.ROOT, "%.1f dB", abs(db))

/** Such as 48, 44.1 or -6.5. */
fun plain(number: Double): String = if (number % 1 == 0.0) number.toInt().toString() else number.toString()

/** Such as "MP4, TS or FLV". */
fun listOfNames(names: List<String>, last: String): String =
    if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString() + " $last " + names.last()

/** Such as "44.1 kHz". */
fun kilohertz(rate: Int): String = "${plain(rate / 1000.0)} kHz"

/** Such as "AAC, stereo, 48 kHz". */
val AudioTrack.label: String
    get() = "${codecLabel(codec)}, ${if (channels == 6 && !layout.startsWith("5.1")) layout else Channels.label(channels)}, ${kilohertz(sampleRate)}"

val SoundFormat.label: String
    get() = "${codec.label}, ${Channels.label(channels)}, ${kilohertz(rate)}, " + if (codec.isLossless) "$bits-bit" else "$kbps kbit/s"

/** What people call FFmpeg's codecs. */
fun codecLabel(codec: String): String = when {
    codec.startsWith("pcm_") -> "PCM"
    codec == "eac3" -> "E-AC3"
    codec == "h264" -> "H.264"
    codec == "mpeg1video" || codec == "mpeg2video" -> "MPEG-${codec[4]}"
    codec == "mpeg4" -> "MPEG-4"
    codec == "mjpeg" -> "Motion JPEG"
    codec == "prores" -> "ProRes"
    codec == "opus" || codec == "vorbis" -> codec.replaceFirstChar { it.uppercase() }
    else -> codec.uppercase()
}

/** Leaves room for an ending, a frame number and what Android adds to a name that is taken, as names have up to 255 bytes. */
private const val MAX_NAME_BYTES = 200

/** This text as the name of a file. Android itself would replace the same characters and shorten the name, but not say so. */
fun fileName(text: String): String {
    val name = StringBuilder()
    var bytes = 0
    for (c in text.codePoints()) {
        val free = if (c < 32 || c == 127 || c < 128 && c.toChar() in "\"*/:<>?\\|" || name.isEmpty() && c == '.'.code) '_'.code else c
        bytes += String(Character.toChars(free)).toByteArray().size
        if (bytes > MAX_NAME_BYTES) break
        name.appendCodePoint(free)
    }
    return name.toString()
}

/** Such as "0.3 s" or "12.5 s", to a tenth of a second. */
fun formatSeconds(us: Long): String = "${plain((us + 50_000) / 100_000 / 10.0)} s"
