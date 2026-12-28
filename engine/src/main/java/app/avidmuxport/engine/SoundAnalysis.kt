// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * What can be found in sound. All functions take one channel of samples in -1..1 and their [rate] per second; 8000 is
 * enough for all of them and keeps long recordings small. Times are in seconds. They take a while: not for the main thread.
 */

/**
 * How one recording lines up with another: what the other one has at time t is heard in the first one at
 * [offset] + t * (1 + [drift] / 1000000). [drift] is in parts per million. [sure] is between 0 and 1.
 */
data class Alignment(val offset: Double, val drift: Double, val sure: Double)

/** A steady tempo and where its beats fall. */
data class FoundBeats(val bpm: Double, val times: List<Double>)

/** From [from] to [to], in seconds. */
data class Speech(val from: Double, val to: Double)

/** Loudness values per second that lining up and beats work on. */
private const val STEPS = 200

/** Windows of the other recording that are looked for in the first one, at most. */
private const val WINDOWS = 40

/**
 * Where the sound of [other] is in [first], or null when nothing fits well enough: unrelated sound, silence, sound that
 * repeats itself so that several places fit, or less than a few seconds in common.
 */
fun lineUp(first: FloatArray, other: FloatArray, rate: Int): Alignment? {
    // Loudness without its slow changes, so that two microphones with different levels still compare.
    val a = highPass(loudness(first, rate), STEPS / 2)
    val b = highPass(loudness(other, rate), STEPS / 2)
    val length = minOf(20 * STEPS, a.size / 4, b.size / 4)
    if (length < STEPS) return null
    val count = minOf(WINDOWS, 2 * (b.size - length) / length + 1)

    var size = 1
    while (size < a.size + length) size *= 2
    val aRe = DoubleArray(size).also { a.copyInto(it) }
    val aIm = DoubleArray(size)
    fft(aRe, aIm)
    val sums = DoubleArray(a.size + 1)
    val squares = DoubleArray(a.size + 1)
    for (i in a.indices) {
        sums[i + 1] = sums[i] + a[i]
        squares[i + 1] = squares[i] + a[i] * a[i]
    }

    class Found(val at: Int, val lag: Double, val fit: Double)
    val found = ArrayList<Found>()
    val re = DoubleArray(size)
    val im = DoubleArray(size)
    val scores = DoubleArray(a.size - length + 1)
    for (n in 0 until count) {
        val at = (n.toLong() * (b.size - length) / (count - 1)).toInt()
        var mean = 0.0
        for (i in 0 until length) mean += b[at + i]
        mean /= length
        var energy = 0.0
        re.fill(0.0)
        im.fill(0.0)
        for (i in 0 until length) {
            re[i] = b[at + i] - mean
            energy += re[i] * re[i]
        }
        if (energy < 1e-3 * length) continue
        fft(re, im)
        // Correlation: the inverse transform of A times the conjugate of B, done as a forward one of the conjugate.
        for (i in 0 until size) {
            val x = aRe[i] * re[i] + aIm[i] * im[i]
            val y = aIm[i] * re[i] - aRe[i] * im[i]
            re[i] = x
            im[i] = -y
        }
        fft(re, im)
        var best = 0
        for (lag in scores.indices) {
            val sum = sums[lag + length] - sums[lag]
            val spread = squares[lag + length] - squares[lag] - sum * sum / length
            scores[lag] = if (spread > 1e-3 * length) re[lag] / size / sqrt(spread * energy) else 0.0
            if (scores[lag] > scores[best]) best = lag
        }
        var second = 0.0
        for (lag in scores.indices) if (abs(lag - best) > STEPS / 2) second = maxOf(second, scores[lag])
        // A window has a say only if its place clearly beats every other one.
        if (scores[best] < 0.2 || scores[best] - second < 0.05) continue
        found.add(Found(at, best + peakShift(scores, best) - at, scores[best].coerceAtMost(1.0)))
    }

    // The straight line lag = start + slope * at that most windows agree on.
    fun near(start: Double, slope: Double) = found.filter { abs(it.lag - start - slope * it.at) <= 0.025 * STEPS }
    var line = emptyList<Found>()
    var weight = 0.0
    for (one in found) for (two in found) {
        val slope = if (two.at == one.at) 0.0 else (two.lag - one.lag) / (two.at - one.at)
        if (abs(slope) > 0.001) continue
        val agree = near(one.lag - slope * one.at, slope)
        val sum = agree.sumOf { it.fit }
        if (sum > weight) {
            line = agree
            weight = sum
        }
    }
    if (line.size < 3) return null
    val meanAt = line.sumOf { it.at.toDouble() } / line.size
    val meanLag = line.sumOf { it.lag } / line.size
    val spread = line.sumOf { (it.at - meanAt) * (it.at - meanAt) }
    val slope = if (spread == 0.0) 0.0 else line.sumOf { (it.at - meanAt) * (it.lag - meanLag) } / spread
    val start = meanLag - slope * meanAt

    // Of the windows that should be found at this offset, how many are.
    val possible = (0 until count).count { n ->
        val at = (n.toLong() * (b.size - length) / (count - 1)).toInt()
        val lag = start + slope * at + at
        lag > -0.5 && lag < a.size - length + 0.5
    }
    val share = (line.size.toDouble() / maxOf(possible, line.size))
    if (share < 0.3) return null
    return Alignment(start / STEPS, slope * 1e6, share * sqrt(weight / line.size))
}

/**
 * The tempo of music between 60 and 200 beats a minute, or null when there is no clear beat.
 * shortcut: one tempo for the whole sound; follow it in parts if music with a changing tempo matters.
 */
fun findBeats(samples: FloatArray, rate: Int): FoundBeats? {
    val level = loudness(samples, rate)
    // Only where it gets louder, smoothed a little so that a beat between two steps still counts.
    val rise = DoubleArray(level.size) { if (it == 0) 0.0 else maxOf(0.0, level[it] - level[it - 1]) }
    val onsets = DoubleArray(level.size) { i ->
        (rise.getOrElse(i - 1) { 0.0 } + 2 * rise[i] + rise.getOrElse(i + 1) { 0.0 }) / 4
    }
    val mean = onsets.average()
    val shortest = STEPS * 60 / 200
    val longest = STEPS * 60 / 60
    if (onsets.size < 4 * longest) return null
    val own = onsets.sumOf { (it - mean) * (it - mean) } / onsets.size
    if (own < 1e-6) return null
    val same = DoubleArray(longest + 2)
    for (lag in shortest - 1..longest + 1) {
        var sum = 0.0
        for (i in lag until onsets.size) sum += (onsets[i] - mean) * (onsets[i - lag] - mean)
        same[lag] = sum / (onsets.size - lag) / own
    }
    // Twice and half a tempo repeat as well: prefer the one near 120.
    fun liked(lag: Int): Double {
        val octaves = ln(lag * 120.0 / (STEPS * 60)) / ln(2.0)
        return same[lag] * kotlin.math.exp(-0.5 * octaves * octaves)
    }
    var best = shortest
    for (lag in shortest..longest) if (liked(lag) > liked(best)) best = lag
    if (same[best] < 0.15) return null
    val rough = best + peakShift(same, best)

    // The exact length of a beat and where the first one is: the comb that collects the most.
    var period = rough
    var phase = 0.0
    var most = -1.0
    for (step in -100..100) {
        val length = rough * (1 + step * 0.0001)
        val bins = DoubleArray(length.toInt() + 1)
        for (i in onsets.indices) bins[(i % length).toInt()] += onsets[i]
        for (bin in bins.indices) if (bins[bin] > most) {
            most = bins[bin]
            period = length
            phase = bin.toDouble()
        }
    }
    val times = generateSequence(phase) { it + period }.takeWhile { it < onsets.size }.map { it / STEPS }.toList()
    return FoundBeats(60 * STEPS / period, times)
}

/**
 * Where someone speaks: sound clearly above the background that has the pitch of a voice. Pauses shorter than 0.3 s are
 * bridged.
 * shortcut: no model of speech, so singing and some instruments count too, and speech without any pause over loud noise
 * is missed; replace by a trained detector if ducking by itself picks wrong places.
 */
fun findSpeech(samples: FloatArray, rate: Int): List<Speech> {
    // About 8000 per second, each the mean of what it replaces.
    val every = maxOf(1, rate / 8000)
    val small = FloatArray(samples.size / every) { i ->
        var sum = 0f
        for (j in 0 until every) sum += samples[i * every + j]
        sum / every
    }
    val own = rate.toDouble() / every
    val hop = (own * 0.02).roundToInt()
    val width = 2 * hop
    if (hop == 0 || small.size < width) return emptyList()
    val frames = (small.size - width) / hop + 1
    val db = DoubleArray(frames) { n ->
        var sum = 0.0
        for (i in n * hop until n * hop + width) sum += small[i].toDouble() * small[i]
        10 * log10(sum / width + 1e-12)
    }
    val background = db.sortedArray()[frames / 10]
    val limit = maxOf(background + 9, -50.0)
    val lags = (own / 400).toInt()..minOf((own / 70).toInt(), width / 2)
    val voiced = BooleanArray(frames) { n -> db[n] > limit && hasPitch(small, n * hop, width, lags) }

    val spans = ArrayList<Speech>()
    var from = -1
    var last = -1
    var heard = 0
    fun close() {
        // Less than 0.1 s of voice is a click or a chance.
        if (heard >= 5) {
            val span = Speech(maxOf(0.0, from * hop / own - 0.1), minOf(samples.size.toDouble() / rate, (last * hop + width) / own + 0.1))
            spans.add(span)
        }
        heard = 0
    }
    for (n in 0 until frames) if (voiced[n]) {
        if (heard > 0 && (n - last) * hop / own > 0.3) close()
        if (heard == 0) from = n
        last = n
        heard++
    }
    close()
    return spans
}

private fun hasPitch(samples: FloatArray, start: Int, width: Int, lags: IntRange): Boolean {
    var dipped = false
    for (lag in 1..lags.last) {
        var product = 0.0
        var left = 0.0
        var right = 0.0
        for (i in start until start + width - lag) {
            val x = samples[i].toDouble()
            val y = samples[i + lag].toDouble()
            product += x * y
            left += x * x
            right += y * y
        }
        val same = if (left > 0 && right > 0) product / sqrt(left * right) else 0.0
        // A peak counts only after the sound stopped being like itself: hum and rumble stay alike at short lags.
        if (same < 0.3) dipped = true
        if (dipped && lag >= lags.first && same > 0.5) return true
    }
    return false
}

/** The level in Bel of each step of 1/[STEPS] s; silence and near silence are all -5. */
private fun loudness(samples: FloatArray, rate: Int): DoubleArray {
    val count = (samples.size.toLong() * STEPS / rate).toInt()
    return DoubleArray(count) { n ->
        val from = (n.toLong() * rate / STEPS).toInt()
        val to = ((n + 1L) * rate / STEPS).toInt()
        var sum = 0.0
        for (i in from until to) sum += samples[i].toDouble() * samples[i]
        log10(sum / maxOf(1, to - from) + 1e-5)
    }
}

/** Without the mean of the [around] values on each side. */
private fun highPass(values: DoubleArray, around: Int): DoubleArray {
    val sums = DoubleArray(values.size + 1)
    for (i in values.indices) sums[i + 1] = sums[i] + values[i]
    return DoubleArray(values.size) { i ->
        val from = maxOf(0, i - around)
        val to = minOf(values.size, i + around + 1)
        values[i] - (sums[to] - sums[from]) / (to - from)
    }
}

/** How far the true top lies from [at], from the values beside it: between -0.5 and 0.5. */
private fun peakShift(values: DoubleArray, at: Int): Double {
    if (at <= 0 || at >= values.size - 1) return 0.0
    val bend = values[at - 1] - 2 * values[at] + values[at + 1]
    return if (bend < 0) (0.5 * (values[at - 1] - values[at + 1]) / bend).coerceIn(-0.5, 0.5) else 0.0
}

/** Fourier transform in place; the size is a power of two. */
private fun fft(re: DoubleArray, im: DoubleArray) {
    val size = re.size
    var j = 0
    for (i in 1 until size) {
        var bit = size shr 1
        while (j and bit != 0) {
            j = j xor bit
            bit = bit shr 1
        }
        j = j or bit
        if (i < j) {
            re[i] = re[j].also { re[j] = re[i] }
            im[i] = im[j].also { im[j] = im[i] }
        }
    }
    var half = 1
    while (half < size) {
        for (k in 0 until half) {
            val angle = -Math.PI * k / half
            val c = cos(angle)
            val s = sin(angle)
            for (i in k until size step 2 * half) {
                val x = re[i + half] * c - im[i + half] * s
                val y = re[i + half] * s + im[i + half] * c
                re[i + half] = re[i] - x
                im[i + half] = im[i] - y
                re[i] += x
                im[i] += y
            }
        }
        half *= 2
    }
}
