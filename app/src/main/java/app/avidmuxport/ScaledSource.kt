// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.LoadingInfo
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.ForwardingTimeline
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SampleStream
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import kotlin.math.ceil
import kotlin.math.roundToLong

/** Turns the times of a file into those the player goes by, and back. Time 0 stays, and none goes back. */
class ClockChange(private val change: (Double) -> Double, private val back: (Double) -> Double, val average: Double) {
    fun toPlayer(us: Long): Long = if (isTime(us)) change(us.toDouble()).roundToLong() else us

    /** Never before a time that becomes this one, so that a frame is found at its start. */
    fun toFile(us: Long): Long = if (isTime(us) && us != 0L) ceil(back(us + 0.5)).toLong() else us
}

/**
 * A video whose pictures are shown faster or slower. All its times are changed here, so the player itself goes on at its usual
 * speed, and the sound beside it, which the engine makes at the right speed, stays as exports have it.
 */
@OptIn(UnstableApi::class)
class ScaledSource(source: MediaSource, private val speed: ClockChange) : WrappingMediaSource(source) {
    override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod =
        ScaledPeriod(mediaSource.createPeriod(id, allocator, speed.toFile(startPositionUs)), speed)

    override fun releasePeriod(mediaPeriod: MediaPeriod) = mediaSource.releasePeriod((mediaPeriod as ScaledPeriod).inner)
    override fun getInitialTimeline(): Timeline? = super.getInitialTimeline()?.let { ScaledTimeline(it, speed) }
    override fun onChildSourceInfoRefreshed(newTimeline: Timeline) = refreshSourceInfo(ScaledTimeline(newTimeline, speed))
    override fun getMediaTimeForChildMediaTime(childTimeUs: Long, childPeriodId: MediaSource.MediaPeriodId?): Long = speed.toPlayer(childTimeUs)
}

/** Some values are no times but say that there is none, or that it is the end. */
@OptIn(UnstableApi::class)
private fun isTime(us: Long) = us != C.TIME_UNSET && us != C.TIME_END_OF_SOURCE && us != Long.MAX_VALUE

@OptIn(UnstableApi::class)
private class ScaledTimeline(inner: Timeline, private val speed: ClockChange) : ForwardingTimeline(inner) {
    override fun getWindow(windowIndex: Int, window: Window, defaultPositionProjectionUs: Long): Window =
        super.getWindow(windowIndex, window, speed.toFile(defaultPositionProjectionUs)).apply {
            durationUs = speed.toPlayer(durationUs)
            defaultPositionUs = speed.toPlayer(defaultPositionUs)
            positionInFirstPeriodUs = speed.toPlayer(positionInFirstPeriodUs)
        }

    override fun getPeriod(periodIndex: Int, period: Period, setIds: Boolean): Period = super.getPeriod(periodIndex, period, setIds).apply {
        durationUs = speed.toPlayer(durationUs)
        positionInWindowUs = speed.toPlayer(positionInWindowUs)
    }
}

@OptIn(UnstableApi::class)
private class ScaledPeriod(val inner: MediaPeriod, private val speed: ClockChange) : MediaPeriod, MediaPeriod.Callback {
    private var callback: MediaPeriod.Callback? = null

    override fun prepare(callback: MediaPeriod.Callback, positionUs: Long) {
        this.callback = callback
        inner.prepare(this, speed.toFile(positionUs))
    }

    override fun onPrepared(mediaPeriod: MediaPeriod) = callback!!.onPrepared(this)
    override fun onContinueLoadingRequested(source: MediaPeriod) = callback!!.onContinueLoadingRequested(this)
    override fun maybeThrowPrepareError() = inner.maybeThrowPrepareError()
    override fun getTrackGroups() = inner.trackGroups

    override fun selectTracks(
        selections: Array<ExoTrackSelection?>, mayRetainStreamFlags: BooleanArray, streams: Array<SampleStream?>, streamResetFlags: BooleanArray, positionUs: Long,
    ): Long {
        val own = Array(streams.size) { (streams[it] as ScaledStream?)?.inner }
        val at = moved(positionUs) { inner.selectTracks(selections, mayRetainStreamFlags, own, streamResetFlags, it) }
        for (i in streams.indices) {
            val now = own[i]
            if (now == null) streams[i] = null
            else if ((streams[i] as ScaledStream?)?.inner !== now) streams[i] = ScaledStream(now, speed)
        }
        return at
    }

    /** Where the player is after [go] went to this place. The same place stays the same number. */
    private inline fun moved(positionUs: Long, go: (Long) -> Long): Long {
        val wanted = speed.toFile(positionUs)
        val at = go(wanted)
        return if (at == wanted) positionUs else speed.toPlayer(at)
    }

    override fun seekToUs(positionUs: Long) = moved(positionUs, inner::seekToUs)
    override fun getAdjustedSeekPositionUs(positionUs: Long, seekParameters: SeekParameters) = moved(positionUs) { inner.getAdjustedSeekPositionUs(it, seekParameters) }
    override fun discardBuffer(positionUs: Long, toKeyframe: Boolean) = inner.discardBuffer(speed.toFile(positionUs), toKeyframe)
    override fun readDiscontinuity() = speed.toPlayer(inner.readDiscontinuity())
    override fun getBufferedPositionUs() = speed.toPlayer(inner.bufferedPositionUs)
    override fun getNextLoadPositionUs() = speed.toPlayer(inner.nextLoadPositionUs)
    override fun reevaluateBuffer(positionUs: Long) = inner.reevaluateBuffer(speed.toFile(positionUs))
    override fun isLoading() = inner.isLoading
    override fun continueLoading(loadingInfo: LoadingInfo) =
        inner.continueLoading(loadingInfo.buildUpon().setPlaybackPositionUs(speed.toFile(loadingInfo.playbackPositionUs)).build())
}

@OptIn(UnstableApi::class)
private class ScaledStream(val inner: SampleStream, private val speed: ClockChange) : SampleStream {
    override fun isReady() = inner.isReady
    override fun maybeThrowError() = inner.maybeThrowError()
    override fun skipData(positionUs: Long) = inner.skipData(speed.toFile(positionUs))
    override fun getFlags() = inner.flags

    override fun readData(formatHolder: FormatHolder, buffer: DecoderInputBuffer, readFlags: Int): Int {
        val result = inner.readData(formatHolder, buffer, readFlags)
        if (result == C.RESULT_BUFFER_READ && !buffer.isEndOfStream) buffer.timeUs = speed.toPlayer(buffer.timeUs)
        // Decoders are told how fast they have to be.
        if (result == C.RESULT_FORMAT_READ) formatHolder.format = formatHolder.format?.run {
            if (frameRate > 0) buildUpon().setFrameRate((frameRate * speed.average).toFloat()).build() else this
        }
        return result
    }
}
