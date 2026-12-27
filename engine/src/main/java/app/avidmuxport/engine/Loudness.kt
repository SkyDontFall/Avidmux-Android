// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import kotlin.math.roundToLong

/**
 * A run of sound without a cut, in nanoseconds: what [track] of [file] has from [from] on is heard from [out] on in the
 * edited video. [file] is a [VideoSource] or a [SoundSource], or null for silence.
 */
class SoundPiece(
    val out: Long, val length: Long, val from: Long, val track: Int, val file: AutoCloseable?, private val segment: Segment? = null, private val tempo: Int = 100,
) {
    private val start = segment?.placeAt(0.0) ?: 0.0

    /** From the clock of the edited video to that of the file, and back. With a [segment], its speed and direction count, else the [tempo] in percent. */
    fun inFile(time: Long): Long = if (segment == null) from + (time - out) * tempo / 100 else from + ((segment.placeAt((time - out) / 1000.0) - start) * 1000).roundToLong()
    fun inEdit(time: Long): Long = if (segment == null) out + (time - from) * 100 / tempo else {
        val at = segment.timeAt(start + (time - from) / 1000.0) * 1000
        out + at.roundToLong()
    }
}

/** Where the sound of this track comes from in an edit, in order. Reads a little of the files. */
fun SoundTrack.pieces(main: VideoSource, segments: List<Segment>): List<SoundPiece> {
    val source = sourceTrack(main, segments)
    val planned = PlannedTrack(this, source, SoundReader.formatOf(this, source))
    val numbers = Edit(main, segments, ExportMode.Reencode, tracks = listOf(this)).flat(listOf(planned))
        .run { Native.soundPieces(sources, ranges, start, longs, ints, gains, languages) }
    return List(numbers.size / 5) { i ->
        val which = numbers[5 * i + 4].toInt()
        SoundPiece(
            numbers[5 * i], numbers[5 * i + 1], numbers[5 * i + 2], numbers[5 * i + 3].toInt(),
            when (which) {
                -2 -> null
                -1 -> (from as SoundFrom.Added).file as SoundSource
                else -> segments[which].source as VideoSource
            }, segments.getOrNull(i).takeIf { from is SoundFrom.Videos }, tempo,
        )
    }
}

/** How a track mixes the channels of its files: into [channels], from [inputs], in the way [map] says if it is not empty. */
data class Mixing(val channels: Int, val inputs: Int, val map: List<Int>) {
    companion object {
        fun of(track: SoundTrack, source: AudioTrack?) = Mixing(
            SoundReader.formatOf(track, source).channels, source?.channels ?: 0,
            (track.channels as? Channels.Map)?.inputs.orEmpty().map { it ?: -1 },
        )
    }
}

/**
 * How loud a track of a file is from moment to moment, for drawing it: the highest sample value of all channels in each
 * stretch of [STRETCH] nanoseconds, before any gain. Stretch 0 begins at time 0 of the file's clock. Use from one thread
 * at a time.
 */
class LoudnessReader(file: AutoCloseable, track: Int, mixing: Mixing) : AutoCloseable {
    private var handle = Native.openLoudness(
        when (file) {
            is VideoSource -> file.handle
            is SoundSource -> file.handle
            else -> throw IllegalArgumentException("not a file with sound")
        },
        track, mixing.channels, mixing.inputs, mixing.map.toIntArray(),
    )

    /**
     * [count] stretches from number [first] on, as numbers without a sign, of which [FULL] is full scale. Going on where
     * the last call ended is fast.
     */
    fun read(first: Long, count: Int): ShortArray = ShortArray(count).also { Native.readLoudness(handle, first, it) }

    override fun close() {
        Native.closeLoudness(handle)
        handle = 0
    }

    companion object {
        const val STRETCH = 5_000_000L
        const val FULL = 16384
    }
}
