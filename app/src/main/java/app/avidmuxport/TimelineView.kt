// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.avidmuxport.engine.Draft
import app.avidmuxport.engine.Footage
import app.avidmuxport.engine.Timeline

/** What part of the timeline is on screen. */
class TimelineZoom(timeline: Timeline) {
    var view by mutableStateOf(Viewport.of(timeline))

    fun closer(draft: Draft) = zoom(draft, 3.0)
    fun out(draft: Draft) = zoom(draft, 1 / 3.0)

    /** The current frame stays in its place on screen. */
    private fun zoom(draft: Draft, factor: Double) {
        view = view.zoomedBy(factor, draft.timeline.startUs(draft.frame).toDouble())
    }
}

private val Inset = 10.dp
private val EdgeZone = 28.dp
private val SourceColors = listOf(0xFF6FB7A8, 0xFFE0A458, 0xFF9D8DF1, 0xFFE07A8B, 0xFF7FB2E5).map { Color(it) }

/**
 * The segments with their keyframes, the marked part, the named markers and the current position. One finger moves the current
 * frame, two fingers zoom and pan. The thin bar below shows and moves the visible part.
 */
@Composable
fun TimelineView(draft: Draft, sources: Collection<Footage>, zoom: TimelineZoom, onSeek: (Int) -> Unit) {
    val timeline = draft.timeline
    val seek by rememberUpdatedState(onSeek)
    val current by rememberUpdatedState(draft)
    val colors = MaterialTheme.colorScheme
    var touched by remember { mutableStateOf(false) }
    LaunchedEffect(timeline) { zoom.view = zoom.view.on(timeline) }
    LaunchedEffect(timeline, draft.frame) {
        if (!touched) zoom.view = zoom.view.showing(
            timeline.startUs(draft.frame).toDouble(), timeline.endUs(draft.frame).toDouble(),
        )
    }
    Column {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(64.dp)
                .semantics {
                    contentDescription = "Position"
                    stateDescription = "Frame ${draft.frame}, ${formatTime(timeline.startUs(draft.frame))}"
                    progressBarRangeInfo = ProgressBarRangeInfo(draft.frame.toFloat(), 0f..timeline.lastFrame.toFloat())
                    setProgress { seek(it.toInt()); true }
                }
                .pointerInput(Unit) {
                    fun usPerPixel() = zoom.view.spanUs / (size.width - 2 * Inset.toPx())
                    fun timeAt(x: Float) = zoom.view.startUs + (x - Inset.toPx()) * usPerPixel()
                    fun seekTo(x: Float) = seek(
                        current.timeline.frameAt(timeAt(x).coerceIn(zoom.view.startUs, zoom.view.endUs).toLong()),
                    )
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        touched = true
                        val before = current.frame
                        var x = down.position.x
                        var pinching = false
                        seekTo(x)
                        do {
                            // How far the finger is into the zone at either edge, where the view keeps moving.
                            val edge = EdgeZone.toPx()
                            val push = if (pinching || zoom.view.isWhole) 0f
                                else (x - (size.width - edge)).coerceAtLeast(0f) - (edge - x).coerceAtLeast(0f)
                            val event: PointerEvent? =
                                if (push == 0f) awaitPointerEvent() else withTimeoutOrNull(16) { awaitPointerEvent() }
                            if (event == null) {
                                zoom.view = zoom.view.movedBy(push * 0.4 * usPerPixel())
                                seekTo(x)
                                continue
                            }
                            val fingers = event.changes.filter { it.pressed }
                            if (fingers.size >= 2) {
                                // The first finger was not meant to move the current frame.
                                if (!pinching) seek(before)
                                pinching = true
                                val center = event.calculateCentroid(useCurrent = false)
                                if (center != Offset.Unspecified) {
                                    zoom.view = zoom.view.zoomedBy(event.calculateZoom().toDouble(), timeAt(center.x))
                                    zoom.view = zoom.view.movedBy(-event.calculatePan().x * usPerPixel())
                                }
                            } else if (!pinching && fingers.isNotEmpty() && fingers[0].position.x != x) {
                                x = fingers[0].position.x
                                seekTo(x)
                            }
                            event.changes.forEach { it.consume() }
                        } while (event == null || event.changes.any { it.pressed })
                        touched = false
                    }
                },
        ) { drawTimeline(draft, sources, zoom.view, colors) }
        Overview(draft, zoom)
    }
}

private fun DrawScope.drawTimeline(draft: Draft, sources: Collection<Footage>, view: Viewport, colors: ColorScheme) {
    val timeline = draft.timeline
    val left = Inset.toPx()
    val width = size.width - 2 * left
    fun x(us: Long) = left + ((us - view.startUs) / view.spanUs * width).toFloat()
    val top = 8.dp.toPx()
    val tall = size.height - 2 * top
    val strip = 5.dp.toPx()

    /** A box from one time to another, cut off at the borders of the view. */
    fun box(color: Color, fromUs: Long, toUs: Long, y: Float, height: Float) {
        val from = x(fromUs).coerceAtLeast(0f)
        val to = x(toUs).coerceAtMost(size.width)
        if (to >= from) drawRect(color, Offset(from, y), Size((to - from).coerceAtLeast(1f), height))
    }

    fun mark(color: Color, us: Long, y: Float, height: Float, thickness: Dp) {
        val at = x(us)
        if (at in left - 1..left + width + 1) drawLine(color, Offset(at, y), Offset(at, y + height), thickness.toPx())
    }

    val visible = timeline.frameAt(view.startUs.toLong())..timeline.frameAt(view.endUs.toLong())
    val shownSegments = timeline.segmentAt(visible.first)..timeline.segmentAt(visible.last)
    box(colors.surfaceVariant, 0, timeline.durationUs, top, tall)
    val from = timeline.markerUs(draft.markers.start)
    val to = timeline.markerUs(draft.markers.end)
    if (!draft.markers.isEmpty) box(colors.primaryContainer, from, to, top, tall)

    // Which file each part comes from, when there are several.
    if (sources.size > 1) for (i in shownSegments) {
        val color = SourceColors[sources.indexOf(timeline.segments[i].source).coerceAtLeast(0) % SourceColors.size]
        val start = timeline.startUsOf(i)
        box(color, start, start + timeline.segments[i].durationUs, top + tall - strip, strip)
    }

    // Marks closer together than this would merge into a solid bar.
    if (visible.count() * 5.dp.toPx() < width) for (frame in visible)
        mark(colors.outline.copy(alpha = 0.5f), timeline.startUs(frame), top + tall * 0.8f, tall * 0.2f, 1.dp)
    val keyframes = shownSegments.sumOf { i ->
        timeline.segments[i].run { source.index.keyframeCount.toDouble() * frames.count() / source.index.count }
    }
    val shownFrames = timeline.framesOf(shownSegments.last).last - timeline.framesOf(shownSegments.first).first + 1
    if (keyframes * visible.count() / shownFrames * 5.dp.toPx() < width) {
        for (i in shownSegments) for (key in timeline.segments[i].run { source.index.keyframesIn(frames) }) {
            val frame = timeline.frameOf(i, key)
            if (frame in visible) mark(colors.outline, timeline.startUs(frame), top + tall * 0.6f, tall * 0.4f, 1.dp)
        }
    }

    for (i in shownSegments) if (i > 0) mark(colors.background, timeline.startUsOf(i), top, tall, 3.dp)
    mark(colors.primary, from, top, tall, 2.dp)
    mark(colors.primary, to, top, tall, 2.dp)

    // Small flags for the named markers.
    for (marker in draft.named) if (marker.frame in visible) {
        val at = x(timeline.startUs(marker.frame))
        mark(colors.tertiary, timeline.startUs(marker.frame), top, tall, 1.dp)
        drawPath(Path().apply { moveTo(at, 0f); lineTo(at + top, top / 2); lineTo(at, top); close() }, colors.tertiary)
    }

    val now = timeline.startUs(draft.frame)
    if (x(now) in left - 1..left + width + 1) drawRoundRect(
        colors.onSurface, Offset(x(now) - 2.dp.toPx(), 0f), Size(4.dp.toPx(), size.height), CornerRadius(2.dp.toPx()),
    )
}

/** Where the visible part lies in the whole timeline. Empty while everything is visible. */
@Composable
private fun Overview(draft: Draft, zoom: TimelineZoom) {
    val colors = MaterialTheme.colorScheme
    val durationUs = draft.timeline.durationUs
    val duration by rememberUpdatedState(durationUs)
    Canvas(
        Modifier.fillMaxWidth().height(20.dp).pointerInput(Unit) {
            fun show(x: Float) {
                if (zoom.view.isWhole) return
                val at = (x - Inset.toPx()) / (size.width - 2 * Inset.toPx()) * duration
                zoom.view = zoom.view.movedBy(at - (zoom.view.startUs + zoom.view.endUs) / 2)
            }
            awaitEachGesture {
                val down = awaitFirstDown()
                show(down.position.x)
                horizontalDrag(down.id) { it.consume(); show(it.position.x) }
            }
        },
    ) {
        if (zoom.view.isWhole) return@Canvas
        val left = Inset.toPx()
        val width = size.width - 2 * left
        val tall = 4.dp.toPx()
        val y = (size.height - tall) / 2
        fun x(us: Double) = left + (us / durationUs * width).toFloat()
        val round = CornerRadius(tall / 2)
        drawRoundRect(colors.surfaceVariant, Offset(left, y), Size(width, tall), round)
        val from = x(zoom.view.startUs)
        drawRoundRect(
            colors.outline, Offset(from, y - 1.dp.toPx()),
            Size((x(zoom.view.endUs) - from).coerceAtLeast(6.dp.toPx()), tall + 2.dp.toPx()), round,
        )
        val now = x(draft.timeline.startUs(draft.frame).toDouble())
        drawLine(colors.onSurface, Offset(now, y - 3.dp.toPx()), Offset(now, y + tall + 3.dp.toPx()), 2.dp.toPx())
    }
}
