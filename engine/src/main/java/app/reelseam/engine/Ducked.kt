// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import java.util.concurrent.CancellationException
import kotlin.math.roundToLong

/** Speech needs no more than this. */
private const val SPEECH_RATE = 8000

/** What is looked at together, in seconds, so that memory does not grow with the length of the edit. */
private const val STRETCH_S = 300

/** The volume in dB at this time of a curve that is not empty. */
internal fun List<CurvePoint>.at(timeUs: Long): Double {
    val next = indexOfFirst { it.atUs > timeUs }
    if (next < 0) return last().db
    if (next == 0) return first().db
    val (a, b) = this[next - 1] to this[next]
    return a.db + (b.db - a.db) * (timeUs - a.atUs) / (b.atUs - a.atUs)
}

/**
 * This volume curve made quieter while someone speaks. It takes the whole attack or release to go all of the way, so if speech stops or starts in between,
 * the volume turns around where it is. [speech] is in order, in microseconds of the edit like the curve.
 */
internal fun List<CurvePoint>.ducked(speech: List<LongRange>, by: Ducking): List<CurvePoint> {
    if (speech.isEmpty()) return this
    val depth = by.depthDb.toDouble()
    val down = depth / (by.attackMs * 1000)
    val up = depth / (by.releaseMs * 1000)
    val way = mutableListOf<CurvePoint>()
    var end = 0L
    var low = 0.0
    for (s in speech) {
        // Back since the end of the one before.
        val back = end + (low / up).roundToLong()
        if (low > 0 && back <= s.first) way += CurvePoint(back, 0.0)
        val from = (low - up * (s.first - end)).coerceAtLeast(0.0)
        way += CurvePoint(s.first, -from)
        val reached = s.first + ((depth - from) / down).roundToLong()
        if (reached < s.last) way += CurvePoint(reached, -depth)
        low = (from + down * (s.last - s.first)).coerceAtMost(depth)
        end = s.last
        way += CurvePoint(end, -low)
    }
    way += CurvePoint(end + (low / up).roundToLong(), 0.0)
    val duck = way.distinctBy { it.atUs }
    if (isEmpty()) return duck
    // Both are straight between their points, so their sum is straight between the points of both.
    var i = 0
    var k = 0
    return (map { it.atUs } + duck.map { it.atUs }).distinct().sorted().map { at ->
        while (i < lastIndex && this[i + 1].atUs <= at) i++
        while (k < duck.lastIndex && duck[k + 1].atUs <= at) k++
        val sum = subList(i, minOf(i + 2, size)).at(at) + duck.subList(k, minOf(k + 2, duck.size)).at(at)
        CurvePoint(at, sum.coerceIn(CurvePoint.LOWEST_DB, CurvePoint.HIGHEST_DB))
    }
}

/** What was found last, with what it was found in: playing, seeking and each try of an export ask for the same. */
@Volatile private var lastFound: Pair<List<Any>, List<LongRange>>? = null

/** This mix of the edit with the volume of each of its tracks that has [SoundTrack.ducking] lowered while someone speaks in one of the others. */
internal fun Edit.ducked(mix: PlannedTrack, progress: Progress? = null): PlannedTrack {
    val others = mix.mixed.filter { it.track.ducking == null }
    if (others.isEmpty() || others.size == mix.mixed.size) return mix
    val key = listOf(others.map { it.track }, segments, startUs)
    val speech = lastFound?.takeIf { it.first == key }?.second ?: speechIn(others, progress).also { lastFound = key to it }
    return mix.copy(mixed = mix.mixed.map { p ->
        val by = p.track.ducking ?: return@map p
        p.copy(track = p.track.copy(curve = p.track.curve.ducked(speech, by)))
    })
}

/** Where someone speaks in this track, in microseconds of the edit. Takes a while: not for the main thread. */
fun Edit.speech(track: SoundTrack, progress: Progress? = null): List<LongRange> {
    val source = track.sourceTrack(main, segments)
    return speechIn(listOf(PlannedTrack(track.copy(mixed = false), source, track.formatFor(source ?: AudioTrack("", 1, SPEECH_RATE, "")))), progress)
}

/** Where someone speaks in the sum of these, in microseconds of the edit. */
private fun Edit.speechIn(tracks: List<PlannedTrack>, progress: Progress?): List<LongRange> {
    val format = SoundFormat(SoundCodec.Pcm, SPEECH_RATE, 1, 0, 16)
    val mix = PlannedTrack(tracks[0].track, tracks[0].source, format, mixed = tracks.map { it.copy(format = it.format!!.copy(rate = SPEECH_RATE)) })
    val length = durationUs * SPEECH_RATE / 1_000_000
    val found = mutableListOf<LongRange>()
    val stream = flat(listOf(mix)).run { Native.openStream(sources, ranges, start, longs, ints, gains, languages) }
    try {
        val block = ShortArray(10 * SPEECH_RATE)
        var at = 0L
        while (at < length) {
            val begin = at
            val samples = FloatArray(minOf(length - begin, STRETCH_S.toLong() * SPEECH_RATE).toInt())
            while (at - begin < samples.size) {
                if (progress?.onProgress(at.toDouble() / length) == false) throw CancellationException()
                val had = (at - begin).toInt()
                val count = minOf(block.size, samples.size - had)
                Native.readStream(stream, at, block, count)
                for (i in 0..<count) samples[had + i] = block[i] / 32768f
                at += count
            }
            val first = startUs + begin * 1_000_000 / SPEECH_RATE
            for (s in findSpeech(samples, SPEECH_RATE)) {
                val now = first + (s.from * 1e6).roundToLong()..first + (s.to * 1e6).roundToLong()
                val before = found.lastOrNull()
                // The edges of a stretch are no pauses, and what is found is a little longer than the speech, so that two can touch.
                if (before != null && now.first <= before.last) found[found.lastIndex] = before.first..maxOf(before.last, now.last) else found += now
            }
        }
    } finally {
        Native.closeStream(stream)
    }
    return found
}

/**
 * The sound of one [track] of this edit as the analysis in SoundAnalysis.kt takes it: one channel at [ANALYSIS_RATE], at most [most] samples.
 * Takes a while: not for the main thread.
 */
fun Edit.samples(track: SoundTrack, most: Int, progress: Progress? = null): FloatArray {
    val out = FloatArray(minOf(durationUs * SPEECH_RATE / 1_000_000, most.toLong()).toInt())
    var at = 0
    readSound(track, SPEECH_RATE, out.size.toLong()) { block, count ->
        for (i in 0..<count) out[at + i] = block[i] / 32768f
        at += count
        if (progress?.onProgress(at.toDouble() / out.size) == false) throw CancellationException()
    }
    return out
}

/** Gives [each] the first [length] samples of one [track] of this edit, one channel with [rate] a second, in blocks of at most ten seconds. */
fun Edit.readSound(track: SoundTrack, rate: Int, length: Long, each: (ShortArray, Int) -> Unit) {
    val plan = PlannedTrack(track.copy(mixed = false), track.sourceTrack(main, segments), SoundFormat(SoundCodec.Pcm, rate, 1, 0, 16))
    val stream = flat(listOf(plan)).run { Native.openStream(sources, ranges, start, longs, ints, gains, languages) }
    try {
        val block = ShortArray(10 * rate)
        var at = 0L
        while (at < length) {
            val count = minOf(block.size.toLong(), length - at).toInt()
            Native.readStream(stream, at, block, count)
            each(block, count)
            at += count
        }
    } finally {
        Native.closeStream(stream)
    }
}

/** Samples per second of [samples]. */
const val ANALYSIS_RATE = SPEECH_RATE
