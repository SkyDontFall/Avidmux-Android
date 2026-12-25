// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

/**
 * How fast a part is played, in [percent] of its own speed, with its picture and its sound. Its sound keeps its pitch, or it
 * gets higher when it is faster, as from a tape. Added audio files are not part of the video and keep their speed.
 */
data class Speed(val percent: Int = 100, val keepsPitch: Boolean = true) {
    init {
        require(percent in RANGE) { "bad speed $this" }
    }

    val isNormal get() = percent == 100

    /** How long this time of the source takes in the edited video. */
    fun inResult(us: Long): Long = if (isNormal) us else Math.floorDiv(us * 100 + percent / 2, percent.toLong())

    /** How much of the source this time of the edited video takes. */
    fun inSource(us: Long): Long = if (isNormal) us else Math.floorDiv(us * percent + 50, 100L)

    /** The same for a place: never before the one that [inResult] puts here, so that a frame is found at its start. */
    fun placeInSource(us: Long): Long = if (isNormal) us else -Math.floorDiv(-(2 * us + 1) * percent, 200L)

    /** Such as 1.5×. */
    val label: String get() = (if (percent % 100 == 0) "${percent / 100}" else "${percent / 100}.${(percent % 100).toString().padStart(2, '0').trimEnd('0')}") + "×"

    companion object {
        val RANGE = 25..400
        val NORMAL = Speed()

        /** At its own speed, there is only one kind of sound. */
        fun of(percent: Int, keepsPitch: Boolean) = if (percent == 100) NORMAL else Speed(percent, keepsPitch)

        /** What the user typed, such as 1.5 or 0,75×, or null. */
        fun parse(text: String): Int? {
            val clean = text.trim().trimEnd('×', 'x').trim().replace(',', '.')
            if (!Regex("[0-9](\\.[0-9]{0,2})?").matches(clean)) return null
            return (clean.substringBefore('.') + clean.substringAfter('.', "").padEnd(2, '0')).toInt().takeIf { it in RANGE }
        }
    }
}

/** For each segment its first and last frame, its speed and whether that keeps the pitch, as the native side takes them. */
internal fun List<Segment>.nativeRanges(): IntArray =
    flatMap { listOf(it.frames.first, it.frames.last, it.speed.percent, if (it.speed.keepsPitch) 1 else 0) }.toIntArray()
