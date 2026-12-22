// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

/** The marked frames with the start marker moved. Set past the end marker, the two swap places. */
fun IntRange.withStart(frame: Int): IntRange = if (frame <= last) frame..last else last..frame

/** The marked frames with the end marker moved. Set before the start marker, the two swap places. */
fun IntRange.withEnd(frame: Int): IntRange = if (frame >= first) first..frame else frame..first
