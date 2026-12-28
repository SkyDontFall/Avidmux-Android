// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import app.reelseam.engine.ANALYSIS_RATE
import app.reelseam.engine.Alignment
import app.reelseam.engine.Edit
import app.reelseam.engine.ExportMode
import app.reelseam.engine.Progress
import app.reelseam.engine.Segment
import app.reelseam.engine.SoundFrom
import app.reelseam.engine.SoundTrack
import app.reelseam.engine.VideoSource
import app.reelseam.engine.samples
import kotlin.math.abs
import kotlin.math.roundToInt

// shortcut: only the first half hour is listened to, so that memory stays small; read in pieces if longer recordings need lining up.
private const val MOST_SAMPLES = 30 * 60 * ANALYSIS_RATE

/** The sound of the first audio track of these parts of videos, as they play one after the other. */
fun videoSound(main: VideoSource, segments: List<Segment>, progress: Progress): FloatArray =
    trackSound(main, segments, SoundTrack(SoundFrom.Videos(0)), progress)

/** What [track] sounds like over the whole of these [segments]. */
fun trackSound(main: VideoSource, segments: List<Segment>, track: SoundTrack, progress: Progress): FloatArray =
    Edit(main, segments, ExportMode.Reencode, tracks = listOf(track)).samples(track, MOST_SAMPLES, progress)

/** All of an added file, from its start, also what is longer than the edit. */
fun fileSound(main: VideoSource, segments: List<Segment>, track: SoundTrack, progress: Progress): FloatArray {
    val from = track.from as SoundFrom.Added
    val edit = Edit(main, segments, ExportMode.Reencode, tracks = listOf(track))
    // The edit is read in passes, each with the file moved that much earlier.
    val passMs = edit.durationUs / 1000
    val length = minOf(from.file.durationUs * 100 / track.tempo * ANALYSIS_RATE / 1_000_000, MOST_SAMPLES.toLong()).toInt()
    val out = FloatArray(length)
    var at = 0
    var pass = 0
    while (at < length && passMs > 0) {
        val moved = track.copy(shiftMs = -(pass * passMs).toInt())
        val part = edit.copy(tracks = listOf(moved)).samples(moved, (passMs * ANALYSIS_RATE / 1000).toInt(), progress)
        part.copyInto(out, at, 0, minOf(part.size, length - at))
        at += part.size
        pass++
    }
    return out
}

/** What the user reads after two recordings have been lined up. */
fun Alignment.describe(): String {
    val apart = (abs(drift) * 0.6).roundToInt() // Parts per million, as milliseconds in ten minutes.
    return "Lined up by sound, ${(sure * 100).roundToInt()} % sure." +
        if (apart >= 20) " The two drift apart by $apart ms in 10 minutes." else ""
}
