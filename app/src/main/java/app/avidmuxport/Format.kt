// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import java.util.Locale

/** 1:02:03.456, or 02:03.456 when under an hour. */
fun formatTime(us: Long): String {
    val ms = (us + 500) / 1000
    val h = ms / 3_600_000
    val rest = String.format(Locale.ROOT, "%02d:%02d.%03d", ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)
    return if (h > 0) "$h:$rest" else rest
}
