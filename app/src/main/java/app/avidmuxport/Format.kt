// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import java.util.Locale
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
