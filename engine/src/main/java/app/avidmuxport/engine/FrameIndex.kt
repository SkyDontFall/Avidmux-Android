// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

/**
 * The frames of a video in display order.
 *
 * @param times start of each frame in microseconds after frame 0, then the end of the last frame
 * @param keyframes frames a decoder can start from
 * @param copyStarts frames a copy without re-encoding can start on
 * @param copyEnds last frames of copies that stop before a keyframe, or at the end of the file
 */
class FrameIndex(
    private val times: LongArray,
    private val keyframes: IntArray,
    private val copyStarts: IntArray,
    private val copyEnds: IntArray,
) {
    val count: Int = times.size - 1
    val lastFrame: Int = count - 1
    val durationUs: Long = times.last()

    init {
        require(count > 0) { "no frames" }
    }

    fun startUs(frame: Int): Long = times[frame]
    fun endUs(frame: Int): Long = times[frame + 1]

    /** The frame on screen at this time. */
    fun frameAt(timeUs: Long): Int {
        val i = times.binarySearch(timeUs)
        return (if (i >= 0) i else -i - 2).coerceIn(0, lastFrame)
    }

    fun isKeyframe(frame: Int): Boolean = keyframes.binarySearch(frame) >= 0
    fun keyframeBefore(frame: Int): Int? = keyframes.lastAtMost(frame - 1)
    fun keyframeAfter(frame: Int): Int? = keyframes.firstAtLeast(frame + 1)
    fun keyframesIn(range: IntRange): List<Int> = keyframes.filter { it in range }
    val keyframeCount: Int get() = keyframes.size

    /**
     * The smallest range that can be copied without re-encoding and still contains every frame of
     * [range]. If no clean start exists before the range, it begins at the first one inside or after
     * it. Null when the video has no usable cut points there.
     */
    fun snapForCopy(range: IntRange): IntRange? {
        val start = copyStarts.lastAtMost(range.first) ?: copyStarts.firstAtLeast(range.first)
        val end = copyEnds.firstAtLeast(maxOf(range.last, start ?: return null)) ?: return null
        return start..end
    }

    private fun IntArray.lastAtMost(value: Int): Int? {
        val i = binarySearch(value)
        return getOrNull(if (i >= 0) i else -i - 2)
    }

    private fun IntArray.firstAtLeast(value: Int): Int? {
        val i = binarySearch(value)
        return getOrNull(if (i >= 0) i else -i - 1)
    }
}
