// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

/**
 * Finds the nearest frame after or before [frame] that is black, or null. Decodes every frame on the way,
 * so it can take long. Throws CancellationException when [progress] returns false.
 */
fun Timeline.findBlack(frame: Int, backward: Boolean, progress: Progress? = null): Int? =
    findIn(if (backward) 0..<frame else frame + 1..lastFrame, backward, progress) { segment, frames, part ->
        // A part that runs backwards meets the frames of its source the other way round.
        Native.findBlack((segment.source as VideoSource).handle, frames.first, frames.last, backward != segment.motion.reversed, part)
    }

/** Asks [search] about each segment in turn, for source frames. It returns -1 for none. */
internal fun Timeline.findIn(
    range: IntRange, backward: Boolean, progress: Progress?, search: (Segment, IntRange, Progress) -> Int,
): Int? {
    var done = 0
    val order = if (backward) segments.indices.reversed() else segments.indices
    for (i in order) {
        val own = framesOf(i)
        val frames = maxOf(own.first, range.first)..minOf(own.last, range.last)
        if (frames.isEmpty()) continue
        val ends = listOf(frames.first, frames.last).map { sourceFrame(it).frame }
        val found = search(segments[i], ends.min()..ends.max()) { part ->
            progress?.onProgress((done + part * frames.count()) / range.count()) ?: true
        }
        if (found >= 0) return frameOf(i, found).coerceIn(frames)
        done += frames.count()
    }
    return null
}

/** Where an area went that followed something: its [path], and the time where it lost it, or null. */
data class Following(val path: List<PathStep>, val lostUs: Long?)

/**
 * Follows what lies in [area] in the first of these frames, as far as the filter is sure where it is (F7: MOSSE, our own code).
 * Throws CancellationException when [progress] returns false.
 */
fun VideoSource.follow(frames: IntRange, area: Area, progress: Progress? = null): Following {
    val v = Native.followArea(handle, frames.first, frames.last, area.left, area.top, area.width, area.height, progress)
    return Following(List((v.size - 1) / 3) { PathStep(v[1 + 3 * it].toLong(), v[2 + 3 * it], v[3 + 3 * it]) }, v[0].takeIf { it >= 0 }?.toLong())
}

/**
 * How to stabilize: [shakiness] is how far to look for what moved, [smoothing] how many frames before and after each one make the path of the
 * camera smooth. If it [zooms], the picture is enlarged so that no edge shows; else edges are repeated.
 */
data class Steadying(val shakiness: Int = 5, val smoothing: Int = 15, val zooms: Boolean = true) {
    init {
        require(shakiness in SHAKINESS && smoothing in SMOOTHING) { "bad $this" }
    }

    companion object {
        val SHAKINESS = 1..10
        val SMOOTHING = 1..30
    }
}

/**
 * Examines how the camera shakes in these frames and keeps how each one moves so that the picture stays steady (G2: vid.stab), in a
 * file for [Effects.steady]. Throws CancellationException when [progress] returns false.
 */
fun VideoSource.examineShake(frames: IntRange, how: Steadying = Steadying(), progress: Progress? = null): EffectFile {
    val v = Native.examineShake(handle, frames.first, frames.last, how.shakiness, how.smoothing, how.zooms, progress)
    val text = buildString { for (i in 0 until v.size / 5) append("${v[5 * i].toLong()} ${v[5 * i + 1]} ${v[5 * i + 2]} ${v[5 * i + 3]} ${v[5 * i + 4]}\n") }
    return EffectFile.store(text.toByteArray().inputStream(), "stabilized.stab")
}

/**
 * The part inside of the black borders of these frames of a video, after it is turned as [effects] say, or null if there are
 * none. Throws CancellationException when [progress] returns false.
 */
fun VideoSource.findBorders(frames: IntRange, effects: Effects = Effects.NONE, progress: Progress? = null): Crop? =
    Native.findBorders(handle, frames.first, frames.last, Effects(effects.turn, effects.mirrored, effects.flipped).toNative(), progress)
        ?.let { (left, top, width, height) -> Crop(left, top, width, height) }
