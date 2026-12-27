// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

/** How much a picture must change to count as a new scene, as [limit] of [Scenes.scores]. */
enum class Sensitivity(val label: String, val limit: Float) { Low("Low", 20f), Normal("Normal", 10f), High("High", 5f) }

/** How much each frame from [first] on looks like the start of a new scene, from 0 to 100. */
class Scenes(private val first: Int, private val scores: FloatArray) {
    /** The first frame of each new scene. What is a cut in the edit already is not one of them. */
    fun starts(sensitivity: Sensitivity): List<Int> = scores.indices.filter { scores[it] >= sensitivity.limit }.map { first + it }
}

/** Looks for scene changes in these frames. Decodes all of them. Throws CancellationException when [progress] returns false. */
fun Timeline.findScenes(range: IntRange, progress: Progress? = null): Scenes = findScenes(range, progress) { source, frames, part ->
    Native.sceneScores((source as VideoSource).handle, frames.first, frames.last, part)
}

/** Asks [search] about the frames of each segment. */
internal fun Timeline.findScenes(range: IntRange, progress: Progress?, search: (Footage, IntRange, Progress) -> FloatArray): Scenes {
    val scores = FloatArray(range.count())
    for (i in segments.indices) {
        val frames = framesOf(i).run { maxOf(first, range.first)..minOf(last, range.last) }
        if (frames.isEmpty()) continue
        val shown = frames.map { sourceFrame(it).frame }
        val first = shown.min()
        val found = search(segments[i].source, first..shown.max()) { part -> progress?.onProgress((frames.first - range.first + part * frames.count()) / scores.size) ?: true }
        // The first one is a cut already, and one that stays in the picture starts nothing new.
        for (k in 1..<shown.size) if (shown[k] != shown[k - 1]) scores[frames.first - range.first + k] = found[shown[k] - first]
    }
    return Scenes(range.first, scores)
}
