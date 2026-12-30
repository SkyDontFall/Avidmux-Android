// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import org.json.JSONArray
import org.json.JSONObject

/** How much before a time a frame may begin and still count as at it, as other frame rates round times differently. */
private const val CUT_NEAR_US = 500L

/** A place to cut: a time after the start of a video, or before its end. */
data class CutPoint(val us: Long, val fromEnd: Boolean) {
    init {
        require(us >= 0) { "bad cut $this" }
    }
}

/** What stays of a video, from one cut to the next. */
data class Part(val start: CutPoint, val end: CutPoint)

/** Where one video was cut, to cut others the same way. */
data class Template(val name: String, val parts: List<Part>) {
    init {
        require(parts.isNotEmpty()) { "no parts" }
    }

    /**
     * [video] cut like this: each cut is at the first frame at or after its time. Throws an [EngineException] that says why
     * it cannot be done with this video.
     */
    fun applyTo(video: Footage): Draft {
        val index = video.index
        val length = index.durationUs
        fun frame(cut: CutPoint): Int {
            val time = if (cut.fromEnd) length - cut.us else cut.us
            if (time < -CUT_NEAR_US || time > length + CUT_NEAR_US) throw EngineException("It is too short for the template.")
            var low = 0
            var high = index.count
            while (low < high) {
                val middle = (low + high) / 2
                if (index.startUs(middle) < time - CUT_NEAR_US) low = middle + 1 else high = middle
            }
            return low
        }
        var before = 0
        val segments = parts.map { part ->
            val first = frame(part.start)
            val end = frame(part.end)
            if (first < before || end <= first) throw EngineException("It is too short: the template's cuts would overlap.")
            before = end
            Segment(video, first..<end)
        }
        return Draft(Timeline.of(segments))
    }

    fun toJson(): JSONObject {
        fun CutPoint.toJson() = JSONObject().put("us", us).put("fromEnd", fromEnd)
        return JSONObject().put("name", name)
            .put("parts", JSONArray(parts.map { JSONObject().put("start", it.start.toJson()).put("end", it.end.toJson()) }))
    }

    companion object {
        /** Why no template can be made of this edit, or null. */
        fun refusal(draft: Draft): String? {
            val segments = draft.timeline.segments
            return when {
                segments.any { it.source != segments[0].source } -> "A template is made of one video. This edit joins several."
                draft.layers.any { it.layers.isNotEmpty() } -> "A template cannot have layers."
                draft.sound.orEmpty().any { it.from !is SoundFrom.Videos } -> "A template cannot have added sound."
                segments.zipWithNext().any { (a, b) -> b.frames.first <= a.frames.last } ->
                    "A template keeps parts in the order of the video. This edit has them in another order."
                else -> null
            }
        }

        /** The times of the edit's cuts, two for each part: where it starts and where it ends. */
        fun times(draft: Draft): List<Long> =
            draft.timeline.segments.flatMap { listOf(it.source.index.startUs(it.frames.first), it.source.index.endUs(it.frames.last)) }

        /** Which cuts are counted from the end unless the user chooses otherwise: those in the second half. */
        fun usualFromEnd(draft: Draft): List<Boolean> {
            val length = draft.timeline.segments[0].source.index.durationUs
            return times(draft).map { it > length / 2 }
        }

        /** [fromEnd] says for each of [times] from where it counts. [refusal] must be null. */
        fun of(name: String, draft: Draft, fromEnd: List<Boolean> = usualFromEnd(draft)): Template {
            val length = draft.timeline.segments[0].source.index.durationUs
            val cuts = times(draft).zip(fromEnd) { time, end -> CutPoint(if (end) length - time else time, end) }
            return Template(name, cuts.chunked(2) { (start, end) -> Part(start, end) })
        }

        /** Throws [org.json.JSONException] or [IllegalArgumentException] if that is no template. */
        fun fromJson(json: JSONObject): Template {
            fun JSONObject.cut() = CutPoint(getLong("us"), getBoolean("fromEnd"))
            val parts = json.getJSONArray("parts")
            return Template(
                json.getString("name"),
                List(parts.length()) { parts.getJSONObject(it).run { Part(getJSONObject("start").cut(), getJSONObject("end").cut()) } },
            )
        }
    }
}
