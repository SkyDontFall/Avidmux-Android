// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

/**
 * Finds the nearest frame after or before [frame] that is black, or null. Decodes every frame on the way,
 * so it can take long. Throws CancellationException when [progress] returns false.
 */
fun Timeline.findBlack(frame: Int, backward: Boolean, progress: Progress? = null): Int? =
    findIn(if (backward) 0..<frame else frame + 1..lastFrame, backward, progress) { source, frames, part ->
        Native.findBlack((source as VideoSource).handle, frames.first, frames.last, backward, part)
    }

/** Asks [search] about each segment in turn, for source frames. It returns -1 for none. */
internal fun Timeline.findIn(
    range: IntRange, backward: Boolean, progress: Progress?, search: (Footage, IntRange, Progress) -> Int,
): Int? {
    var done = 0
    val order = if (backward) segments.indices.reversed() else segments.indices
    for (i in order) {
        val own = framesOf(i)
        val frames = maxOf(own.first, range.first)..minOf(own.last, range.last)
        if (frames.isEmpty()) continue
        val shift = segments[i].frames.first - own.first
        val found = search(segments[i].source, frames.first + shift..frames.last + shift) { part ->
            progress?.onProgress((done + part * frames.count()) / range.count()) ?: true
        }
        if (found >= 0) return found - shift
        done += frames.count()
    }
    return null
}

/**
 * The part inside of the black borders of these frames of a video, after it is turned as [effects] say, or null if there are
 * none. Throws CancellationException when [progress] returns false.
 */
fun VideoSource.findBorders(frames: IntRange, effects: Effects = Effects.NONE, progress: Progress? = null): Crop? =
    Native.findBorders(handle, frames.first, frames.last, Effects(effects.turn, effects.mirrored, effects.flipped).toNative(), progress)
        ?.let { (left, top, width, height) -> Crop(left, top, width, height) }
