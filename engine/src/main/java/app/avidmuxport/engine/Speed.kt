// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import kotlin.math.sqrt

/** The speed goes evenly to [toPercent] between two times of the source. After that, it stays. */
data class Ramp(val toPercent: Int, val startUs: Long, val endUs: Long) {
    init {
        require(toPercent in Speed.RANGE && startUs in 0..<endUs) { "bad ramp $this" }
    }

    val lengthUs get() = endUs - startUs
}

/**
 * How fast a part is played, in [percent] of its own speed, with its picture and its sound. Its sound keeps its pitch, or it
 * gets higher when it is faster, as from a tape. With a [ramp], this is the speed before it. Added audio files are not part of the video and keep their speed.
 */
data class Speed(val percent: Int = 100, val keepsPitch: Boolean = true, val ramp: Ramp? = null) {
    init {
        require(percent in RANGE) { "bad speed $this" }
    }

    val isNormal get() = percent == 100 && ramp == null

    /** Whether any part of it is faster than the original. */
    val isFast get() = percent > 100 || ramp != null && ramp.toPercent > 100

    /**
     * How long it takes from a fixed place in the source to this one, in microseconds of the edited video, and the other way
     * round. The speed of a ramp changes evenly with the time that is seen. The same as Motion::timeOf() in C++.
     */
    fun timeOf(place: Double): Double {
        if (ramp == null) return place * 100 / percent
        val x = place - ramp.startUs
        return when {
            x <= 0 -> x / from
            x >= ramp.lengthUs -> rampTime + (x - ramp.lengthUs) / to
            else -> 2 * x / (from + sqrt(from * from + 2 * (to - from) / rampTime * x))
        }
    }

    fun placeOf(time: Double): Double {
        if (ramp == null) return time * percent / 100
        return when {
            time <= 0 -> ramp.startUs + time * from
            time >= rampTime -> ramp.endUs + (time - rampTime) * to
            else -> ramp.startUs + time * (from + (to - from) / rampTime * time / 2)
        }
    }

    private val from get() = percent / 100.0
    private val to get() = ramp!!.toPercent / 100.0
    private val rampTime get() = 2 * ramp!!.lengthUs / (from + to)

    /** Such as 1.5×. */
    val label: String get() = labelOf(percent) + if (ramp == null) "" else " to ${labelOf(ramp.toPercent)}"

    companion object {
        val RANGE = 25..400
        val NORMAL = Speed()

        fun labelOf(percent: Int) = (if (percent % 100 == 0) "${percent / 100}" else "${percent / 100}.${(percent % 100).toString().padStart(2, '0').trimEnd('0')}") + "×"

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

/**
 * How the frames of a segment follow each other. [reversed] goes from the last one to the first one, while a ramp stays where it is
 * in the source. [silent] is without its own sound. With [still], the picture of this frame of the source stays while the sound goes
 * on. A segment with a single frame can show it for [holdUs] microseconds, without sound.
 */
data class Motion(val speed: Speed = Speed.NORMAL, val reversed: Boolean = false, val silent: Boolean = false, val still: Int? = null, val holdUs: Long = 0) {
    init {
        require(holdUs in 0..LONGEST_US && (still == null || still >= 0)) { "bad motion $this" }
    }

    val isUsual get() = this == USUAL

    /** Whether the frames are played one after the other from the first to the last. */
    val isForward get() = !reversed && still == null && holdUs == 0L

    /** What is unusual about it, for the user. */
    val names: List<String>
        get() = listOfNotNull("speed".takeIf { !speed.isNormal }, "backwards".takeIf { reversed }, "no sound".takeIf { silent }, "frozen picture".takeIf { still != null || holdUs > 0 })

    companion object {
        val USUAL = Motion()
        const val LONGEST_US = 600_000_000L
    }
}

/** What the native side takes for each segment: see segmentsFrom() there. */
internal fun List<Segment>.nativeRanges(): LongArray {
    val timeline = if (overlaps) Timeline.ofExport(this) else null
    return flatMapIndexed { i, s ->
        val (alone, mixed) = timeline?.nativeFrames(i) ?: (0..<s.count to emptyList())
        s.motion.numbers(s) + listOf(
            alone.first.toLong(), alone.last.toLong(), s.skipUs * 1000, s.dropUs * 1000,
            (s.transition?.kind?.ordinal ?: 0).toLong(), (s.transition?.lengthUs ?: 0) * 1000, mixed.size / 3L,
        ) + mixed
    }.toLongArray()
}

private fun Motion.numbers(s: Segment): List<Long> = listOf(
    s.frames.first.toLong(), s.frames.last.toLong(), speed.percent.toLong(), if (speed.keepsPitch) 1L else 0L,
    (speed.ramp?.startUs ?: 0) * 1000, (speed.ramp?.endUs ?: 0) * 1000, (speed.ramp?.toPercent ?: 100).toLong(),
    if (reversed) 1L else 0L, if (silent) 1L else 0L, (still ?: -1).toLong(), holdUs * 1000,
)
