// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import app.reelseam.engine.Easing
import app.reelseam.engine.Layer
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.reelseam.engine.CurvePoint
import app.reelseam.engine.Draft
import app.reelseam.engine.Footage
import app.reelseam.engine.LoudnessReader
import app.reelseam.engine.Markers
import app.reelseam.engine.SoundTrack
import app.reelseam.engine.SourceFrame
import app.reelseam.engine.Timeline
import app.reelseam.engine.VideoSource
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log2
import kotlin.math.round
import kotlin.math.roundToInt

/** What part of the timeline is on screen, and what the user drags there. */
class TimelineZoom(timeline: Timeline) {
    var view by mutableStateOf(Viewport.of(timeline))

    /** What happens when the user drops the segment that they drag, or null. */
    var hint by mutableStateOf<String?>(null)

    fun closer(draft: Draft) = zoom(draft, 3.0)
    fun out(draft: Draft) = zoom(draft, 1 / 3.0)

    /** The current frame stays in its place on screen. */
    private fun zoom(draft: Draft, factor: Double) {
        view = view.zoomedBy(factor, draft.positionUs.toDouble())
    }
}

private val Inset = 16.dp
private val EdgeZone = 28.dp
/** Above and below the strip. Small flags and the ends of the position line are there. */
private val Rim = 8.dp
private val PicturesTall = 36.dp
private val SoundTall = 48.dp
/** How far from a point of the volume curve a finger still takes it. */
private val PointReach = 24.dp
private const val DB_SPAN = CurvePoint.HIGHEST_DB - CurvePoint.LOWEST_DB
/** What the user holds to drag a marker: outside of the marked part, at the lower end. */
private val Grip = DpSize(14.dp, 20.dp)
/** How far beside a grip a finger still finds it. */
private val GripRoom = 10.dp
/** How near something dragged comes to what it then snaps to. */
private val SnapNear = 10.dp
private val SourceColors = listOf(0xFF6FB7A8, 0xFFE0A458, 0xFF9D8DF1, 0xFFE07A8B, 0xFF7FB2E5).map { Color(it) }

/** What the finger on the timeline does. */
private enum class Doing { Seek, Pinch, HoldGrip, MoveMarker, MoveSegment }

/** A segment that the user drags to the front of frame [at]. */
private data class Dragged(val segment: Int, val at: Int)

/**
 * The segments with small pictures, the waveform, their keyframes, the marked part, the named markers and the current position.
 * A tap on a segment also chooses it while everything is marked. One finger moves the current frame, or a marker by its grip, or after a long press a segment. Two fingers zoom and pan. The
 * thin bar below shows and moves the visible part.
 */
@Composable
fun TimelineView(state: EditorState, draft: Draft, zoom: TimelineZoom, settings: Settings, model: EditorViewModel, pictures: Boolean = settings.smallPictures) {
    val timeline = draft.timeline
    val current by rememberUpdatedState(draft)
    val snap by rememberUpdatedState(settings.snap)
    val screen by rememberUpdatedState(LocalView.current)
    val colors = MaterialTheme.colorScheme
    var touched by remember { mutableStateOf(false) }
    var dragged by remember { mutableStateOf<Dragged?>(null) }
    val curving by rememberUpdatedState(state.curving && state.heardTrack != null)
    val silences = state.silences?.takeIf { it.timeline == draft.timeline }
    val curve by rememberUpdatedState(state.heardTrack?.curve.orEmpty())
    val withPictures by rememberUpdatedState(pictures)
    // The layer whose movement points are changed, and the new time of the point that the finger moves.
    val moves = state.layer?.takeIf { state.pointing && draft.placeOf(it) != null }
    val movesNow by rememberUpdatedState(moves)
    var movingPoint by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    // A point of the volume curve that the finger moves: its number, and where it is now.
    var moving by remember { mutableStateOf<Pair<Int, CurvePoint>?>(null) }
    LaunchedEffect(timeline) { zoom.view = zoom.view.on(timeline) }
    LaunchedEffect(timeline, draft.frame) {
        if (!touched) zoom.view = zoom.view.showing(
            timeline.startUs(draft.frame).toDouble(), timeline.endUs(draft.frame).toDouble(),
        )
    }
    val sound = state.heardTrack.takeIf { settings.waveform }
    /** The width of the strip, in dp. */
    var width by remember { mutableFloatStateOf(0f) }
    val inset = with(LocalDensity.current) { Inset.toPx() }
    WantArt(timeline, state.main!!.source, sound, zoom, width, pictures, model.art)
    val wave by model.art.wave.collectAsStateWithLifecycle()
    val made by model.art.pictures.collectAsStateWithLifecycle()
    Column {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(Rim * 2 + SoundTall + if (pictures) PicturesTall else 0.dp)
                .onSizeChanged { width = (it.width - 2 * inset) / (inset / Inset.value) }
                // Near the edge of the screen, Android would take a finger that drags a marker for its "back" gesture.
                .systemGestureExclusion()
                .semantics {
                    contentDescription = "Position"
                    stateDescription = "Frame ${draft.frame}, ${formatTime(draft.positionUs)}"
                    progressBarRangeInfo = ProgressBarRangeInfo(draft.frame.toFloat(), 0f..timeline.lastFrame.toFloat())
                    setProgress { model.goTo(it.toInt()); true }
                }
                .pointerInput(zoom) {
                    fun usPerPixel() = zoom.view.spanUs / (size.width - 2 * Inset.toPx())
                    fun timeAt(x: Float) = (zoom.view.startUs + (x - Inset.toPx()) * usPerPixel()).coerceIn(zoom.view.startUs, zoom.view.endUs)
                    fun placeOf(frame: Int) = Inset.toPx() + ((current.timeline.markerUs(frame) - zoom.view.startUs) / usPerPixel()).toFloat()
                    
                    /** In the second half of the last frame, to the end, as no frame starts there that would take the position. */
                    fun seekTo(x: Float) {
                        val us = timeAt(x).toLong()
                        val last = current.timeline.lastFrame
                        if (us > (current.timeline.startUs(last) + current.timeline.durationUs) / 2) model.goToEnd()
                        else model.goTo(current.timeline.frameAt(us))
                    }

                    /** The marker whose grip is here, or null. */
                    fun gripAt(at: Offset): Int? {
                        if (at.y < size.height - (Rim + Grip.height + GripRoom / 2).toPx()) return null
                        val half = Grip.width.toPx() / 2
                        val markers = current.markers
                        return listOf(markers.start to placeOf(markers.start) - half, markers.end to placeOf(markers.end) + half)
                            .minBy { abs(it.second - at.x) }.takeIf { abs(it.second - at.x) <= half + GripRoom.toPx() }?.first
                    }

                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        val soundTop = (Rim + if (withPictures) PicturesTall else 0.dp).toPx()
                        if (curving && down.position.y >= soundTop) {
                            // The volume curve: a tap adds a point or removes the one there, and a finger moves a point.
                            val soundTall = size.height - Rim.toPx() - soundTop
                            fun dbAt(y: Float) = (CurvePoint.HIGHEST_DB - (y - soundTop) / soundTall * DB_SPAN).coerceIn(CurvePoint.LOWEST_DB, CurvePoint.HIGHEST_DB).let { round(it * 2) / 2 }
                            fun yOf(db: Double) = soundTop + ((CurvePoint.HIGHEST_DB - db) / DB_SPAN * soundTall).toFloat()
                            fun xOf(us: Long) = Inset.toPx() + ((us - zoom.view.startUs) / usPerPixel()).toFloat()
                            val points = curve
                            fun away(i: Int) = hypot(xOf(points[i].atUs) - down.position.x, yOf(points[i].db) - down.position.y)
                            val held = points.indices.minByOrNull(::away)?.takeIf { away(it) <= PointReach.toPx() }
                            var at = down.position
                            var still = true
                            fun placed(): CurvePoint {
                                val lowest = if (held != null && held > 0) points[held - 1].atUs + 1 else 0
                                val highest = if (held != null && held < points.lastIndex) points[held + 1].atUs - 1 else current.timeline.durationUs
                                return CurvePoint(timeAt(at.x).toLong().coerceIn(lowest, maxOf(lowest, highest)), dbAt(at.y))
                            }
                            try {
                                do {
                                    val event = awaitPointerEvent()
                                    event.changes.firstOrNull { it.pressed }?.let { finger ->
                                        at = finger.position
                                        if ((at - down.position).getDistance() > viewConfiguration.touchSlop) still = false
                                    }
                                    if (held != null && !still) moving = held to placed()
                                    event.changes.forEach { it.consume() }
                                } while (event.changes.any { it.pressed })
                                when {
                                    held == null && still -> placed().let { p -> model.changeCurve((points.filter { it.atUs != p.atUs } + p).sortedBy { it.atUs }) }
                                    held != null && still -> model.changeCurve(points.filterIndexed { i, _ -> i != held })
                                    held != null -> model.changeCurve(points.toMutableList().also { it[held] = placed() })
                                }
                            } finally {
                                moving = null
                            }
                            return@awaitEachGesture
                        }
                        val layer = movesNow
                        if (layer != null && down.position.y >= soundTop) {
                            fun away(us: Long) = abs(Inset.toPx() + ((layer.startUs + us - zoom.view.startUs) / usPerPixel()).toFloat() - down.position.x)
                            val held = layer.pointTimes.minByOrNull(::away)?.takeIf { away(it) <= PointReach.toPx() }
                            if (held != null) {
                                var still = true
                                var x = down.position.x
                                // At the start of a frame, as points are set at frames.
                                fun placed() = current.timeline.run { startUs(frameAt(timeAt(x).toLong())) } - layer.startUs
                                try {
                                    do {
                                        val event = awaitPointerEvent()
                                        event.changes.firstOrNull { it.pressed }?.let { finger ->
                                            x = finger.position.x
                                            if (abs(x - down.position.x) > viewConfiguration.touchSlop) still = false
                                        }
                                        if (!still) movingPoint = held to placed()
                                        event.changes.forEach { it.consume() }
                                    } while (event.changes.any { it.pressed })
                                    if (still) model.goTo(current.timeline.frameAt(layer.startUs + held))
                                    else model.changePoints { it.withPointMoved(held, placed()) }
                                } finally {
                                    movingPoint = null
                                }
                                return@awaitEachGesture
                            }
                        }
                        touched = true
                        val before = current
                        fun goBack() = if (before.atEnd) model.goToEnd() else model.goTo(before.frame)
                        val held = gripAt(down.position)
                        var doing = if (held == null) Doing.Seek else Doing.HoldGrip
                        // The other marker stays where it is. The finger rarely holds the grip exactly at the marker.
                        val other = current.markers.run { if (held == start) end else start }
                        val beside = if (held == null) 0f else placeOf(held) - down.position.x
                        var snappedTo = held
                        var x = down.position.x
                        var still = true

                        /** Where the finger drops what it drags. */
                        fun place(x: Float): Int {
                            // A marker does not snap to itself.
                            val others = if (doing == Doing.MoveMarker) current.copy(markers = Markers(other, other)) else current
                            val targets = if (snap) others.snapTargets() else emptySet()
                            val place = current.timeline.placeAt(timeAt(x), targets, SnapNear.toPx() * usPerPixel())
                            val now = place.at.takeIf { place.snapped }
                            if (now != null && now != snappedTo) screen.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            snappedTo = now
                            return place.at
                        }

                        fun moved() {
                            when (doing) {
                                Doing.Seek -> seekTo(x)
                                Doing.MoveMarker -> place(x + beside).let { model.mark(Markers(minOf(it, other), maxOf(it, other))) }
                                Doing.MoveSegment -> dragged?.let { d ->
                                    val at = place(x)
                                    dragged = d.copy(at = at)
                                    zoom.hint = current.timeline.describeMove(d.segment, at)
                                }
                                Doing.Pinch, Doing.HoldGrip -> {}
                            }
                        }

                        try {
                            moved()
                            do {
                                // How far the finger is into the zone at either edge, where the view keeps moving.
                                val edge = EdgeZone.toPx()
                                val push = if (doing == Doing.Pinch || doing == Doing.HoldGrip || zoom.view.isWhole) 0f
                                    else (x - (size.width - edge)).coerceAtLeast(0f) - (edge - x).coerceAtLeast(0f)
                                val holding = doing == Doing.Seek && still && current.timeline.segments.size > 1
                                val event: PointerEvent? = when {
                                    push != 0f -> withTimeoutOrNull(16) { awaitPointerEvent() }
                                    holding -> withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { awaitPointerEvent() }
                                    else -> awaitPointerEvent()
                                }
                                if (event == null) {
                                    if (push != 0f) {
                                        zoom.view = zoom.view.movedBy(push * 0.4 * usPerPixel())
                                    } else {
                                        // The finger was not meant to move the current frame.
                                        val segment = current.timeline.segmentAt(current.frame)
                                        goBack()
                                        doing = Doing.MoveSegment
                                        dragged = Dragged(segment, current.timeline.framesOf(segment).first)
                                        screen.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                    }
                                    moved()
                                    continue
                                }
                                val fingers = event.changes.filter { it.pressed }
                                if (fingers.size >= 2 && (doing == Doing.Seek || doing == Doing.Pinch)) {
                                    if (doing == Doing.Seek) goBack()
                                    doing = Doing.Pinch
                                    val center = event.calculateCentroid(useCurrent = false)
                                    if (center != Offset.Unspecified) {
                                        zoom.view = zoom.view.zoomedBy(event.calculateZoom().toDouble(), timeAt(center.x))
                                        zoom.view = zoom.view.movedBy(-event.calculatePan().x * usPerPixel())
                                    }
                                } else if (fingers.isNotEmpty() && fingers[0].position.x != x) {
                                    x = fingers[0].position.x
                                    if (abs(x - down.position.x) > viewConfiguration.touchSlop) {
                                        still = false
                                        if (doing == Doing.HoldGrip) doing = Doing.MoveMarker
                                    }
                                    moved()
                                }
                                event.changes.forEach { it.consume() }
                            } while (event == null || event.changes.any { it.pressed })
                            // Only touching a grip is like touching the timeline elsewhere.
                            if (doing == Doing.HoldGrip) seekTo(x)
                            dragged?.let { model.moveSegment(it.segment, it.at) }
                        } finally {
                            touched = false
                            dragged = null
                            zoom.hint = null
                        }
                    }
                },
        ) {
            val shown = moving?.let { (i, p) -> curve.toMutableList().also { if (i in it.indices) it[i] = p } } ?: curve
            drawTimeline(
                draft, state.videos.keys, zoom.view, colors, pictures, made, wave?.takeIf { it.window.timeline == timeline && it.window.track == sound }, dragged, shown, curving,
                silences?.parts.orEmpty(), moves?.let { l -> movingPoint?.let { (from, to) -> l.withPointMoved(from, to) } ?: l },
            )
        }
        silences?.let { SilencesFound(it, model, Modifier.padding(horizontal = Inset)) }
        if (curving) Row(Modifier.padding(horizontal = Inset), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Volume curve of track ${state.heardNumber + 1}: tap the waveform to add a point, drag a point to move it, tap a point to remove it.",
                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
            )
            TextButton({ model.editCurve(null) }) { Text("Done") }
        }
        if (moves != null) MovementBar(draft, moves, model)
        if (state.recording) Row(Modifier.padding(horizontal = Inset), verticalAlignment = Alignment.CenterVertically) {
            Text("Recording voice…", Modifier.weight(1f), color = colors.error, style = MaterialTheme.typography.bodyMedium)
            TextButton({ model.pause() }) { Text("Stop recording") }
        }
        Overview(draft, zoom)
    }
}

/** Adds, removes and eases the movement points of a layer at the current frame. */
@Composable
private fun MovementBar(draft: Draft, layer: Layer, model: EditorViewModel) {
    val time = draft.positionUs - layer.startUs
    val inside = time >= 0 && time < layer.content.lengthUs
    val times = layer.pointTimes
    val here = times.find { draft.timeline.frameAt(layer.startUs + it) == draft.frame }
    Column(Modifier.padding(horizontal = Inset)) {
        Text(
            if (!inside) "The current frame is outside the layer."
            else "Movement: add a point, go to another frame and place the layer there. Drag a point to move it in time.",
            style = MaterialTheme.typography.bodySmall,
        )
        FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            RayTertiaryButton({ model.changePoints { it.withPoint(time) } }, enabled = here == null && inside && (times.isNotEmpty() || time > 0)) {
                Text("Add point")
            }
            RayTertiaryButton({ model.changePoints { it.withoutPoint(here!!) } }, enabled = here != null) { Text("Remove point") }
            if (here != null) Picker(layer.easingAt(here)!!.label, Easing.entries, { it.label }) { easing -> model.changePoints { it.eased(here, easing) } }
            TextButton({ model.editPoints(null) }) { Text("Done") }
        }
    }
}

/** Asks for the small pictures and the part of the waveform that are on screen, or will be soon. */
@Composable
private fun WantArt(
    timeline: Timeline, main: VideoSource, sound: SoundTrack?, zoom: TimelineZoom, width: Float, pictures: Boolean, art: TimelineArt,
) {
    LaunchedEffect(timeline, main, sound, width) {
        if (width > 0) snapshotFlow { sound?.let { zoom.view.wave(timeline, main, it, width) } }.collect { art.want(it) }
    }
    LaunchedEffect(timeline, width, pictures) {
        if (width > 0) snapshotFlow {
            if (!pictures) emptyList()
            else zoom.view.run { slots(timeline, startUs, endUs, spanUs / width * PicturesTall.value) }.map { it.picture }.distinct()
        }.collect { art.want(it) }
    }
}

/** With columns of a few dp, and with some room on both sides, so that moving the view a little needs nothing new. */
private fun Viewport.wave(timeline: Timeline, main: VideoSource, track: SoundTrack, width: Float): WaveWindow {
    val stretch = LoudnessReader.STRETCH / 1000
    val column = stretch shl log2(spanUs / width * COLUMN_DP / stretch).roundToInt().coerceIn(0, 40)
    val first = floor(startUs / column / COLUMNS).toLong() - 1
    val last = floor(endUs / column / COLUMNS).toLong() + 1
    return WaveWindow(timeline, main, track, column, first * COLUMNS, ((last - first + 1) * COLUMNS).toInt())
}

private const val COLUMN_DP = 2.5
private const val COLUMNS = 64

private fun DrawScope.drawTimeline(
    draft: Draft, sources: Collection<Footage>, view: Viewport, colors: ColorScheme,
    withPictures: Boolean, pictures: Map<SourceFrame, ImageBitmap>, wave: Wave?, dragged: Dragged?,
    curve: List<CurvePoint> = emptyList(), curving: Boolean = false, silences: List<IntRange> = emptyList(), moves: Layer? = null,
) {
    val timeline = draft.timeline
    val left = Inset.toPx()
    val width = size.width - 2 * left
    fun x(us: Long) = left + ((us - view.startUs) / view.spanUs * width).toFloat()
    val top = Rim.toPx()
    val tall = size.height - 2 * top
    // The small pictures are above this, the sound is below.
    val middle = if (withPictures) top + PicturesTall.toPx() else top
    val low = top + tall - middle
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
    box(ReelColors.Hairline, 0, timeline.durationUs, top, tall)
    val from = timeline.markerUs(draft.markers.start)
    val to = timeline.markerUs(draft.markers.end)
    if (!draft.markers.isEmpty) box(ReelColors.AccentBlue.copy(alpha = 0.15f), from, to, middle, low)

    if (withPictures) clipRect(0f, top, size.width, middle) {
        for (slot in slots(timeline, view.startUs, view.endUs, view.spanUs / width * PicturesTall.toPx()))
            pictures[slot.picture]?.let { drawCropped(it, x(slot.startUs), x(slot.endUs), top, middle) }
        val shade = colors.background.copy(alpha = 0.65f)
        if (from > 0) box(shade, 0, from, top, middle - top)
        if (to < timeline.durationUs) box(shade, to, timeline.durationUs, top, middle - top)
    }
    if (wave != null) drawWave(wave, ReelColors.Mute, middle, low, ::x)
    if (curve.isNotEmpty() || curving) {
        // +12 dB at the top, −40 dB at the bottom.
        fun y(db: Double) = middle + ((CurvePoint.HIGHEST_DB - db) / DB_SPAN * low).toFloat()
        val color = if (curving) colors.primary else colors.tertiary
        if (curving) drawLine(color.copy(alpha = 0.4f), Offset(left, y(0.0)), Offset(left + width, y(0.0)), 1.dp.toPx())
        if (curve.isNotEmpty()) {
            val path = Path()
            path.moveTo(x(0), y(curve.first().db))
            for (p in curve) path.lineTo(x(p.atUs), y(p.db))
            path.lineTo(x(timeline.durationUs), y(curve.last().db))
            drawPath(path, color, style = Stroke(1.5.dp.toPx()))
            for (p in curve) drawCircle(color, (if (curving) 5 else 3).dp.toPx(), Offset(x(p.atUs), y(p.db)))
        }
    }

    // Beats of the music at the bottom, unless they would merge into a bar.
    val beats = draft.beats?.within(timeline.durationUs).orEmpty().filter { it >= view.startUs && it <= view.endUs }
    if (beats.size * 4.dp.toPx() < width) for (beat in beats) mark(colors.secondary, beat, top + tall - 12.dp.toPx(), 12.dp.toPx(), 1.5.dp)

    // The chosen layer and its movement points.
    if (moves != null) {
        box(colors.primary.copy(alpha = 0.2f), moves.startUs, minOf(moves.endUs, timeline.durationUs), middle, low)
        for (time in moves.pointTimes) {
            val at = x(moves.startUs + time)
            if (at in left - 1..left + width + 1) drawCircle(colors.primary, 6.dp.toPx(), Offset(at, middle + low / 2))
        }
    }

    // Silent parts that would go.
    for (part in silences) box(colors.error.copy(alpha = 0.4f), timeline.startUs(part.first), timeline.endUs(part.last), top, tall)

    // Which file each part comes from, when there are several.
    if (sources.size > 1) for (i in shownSegments) {
        val color = SourceColors[sources.indexOf(timeline.segments[i].source).coerceAtLeast(0) % SourceColors.size]
        val start = timeline.startUsOf(i)
        box(color, start, start + timeline.segments[i].durationUs, top + tall - strip, strip)
    }

    // Parts with effects have a line above them.
    for (i in shownSegments) if (timeline.segments[i].run { !effects.isNone || !motion.isUsual }) {
        val start = timeline.startUsOf(i)
        box(colors.tertiary, start, start + timeline.segments[i].durationUs, top, 3.dp.toPx())
    }

    // Marks closer together than this would merge into a solid bar.
    if (visible.count() * 5.dp.toPx() < width) for (frame in visible)
        mark(ReelColors.Ash.copy(alpha = 0.5f), timeline.startUs(frame), middle + low * 0.8f, low * 0.2f, 1.dp)
    val keyframes = shownSegments.sumOf { i ->
        timeline.segments[i].run { source.index.keyframeCount.toDouble() * frames.count() / source.index.count }
    }
    val shownFrames = timeline.framesOf(shownSegments.last).last - timeline.framesOf(shownSegments.first).first + 1
    if (keyframes * visible.count() / shownFrames * 5.dp.toPx() < width) {
        for (i in shownSegments) for (key in timeline.segments[i].run { source.index.keyframesIn(frames) }) {
            val frame = timeline.frameOf(i, key)
            if (frame in visible) mark(ReelColors.Ash, timeline.startUs(frame), middle + low * 0.6f, low * 0.4f, 1.dp)
        }
    }

    // Where two parts are seen together.
    for (i in shownSegments) timeline.segments[i].transition?.let { t ->
        box(colors.secondary.copy(alpha = 0.55f), timeline.startUsOf(i), timeline.startUsOf(i) + t.lengthUs, top, tall / 2)
    }
    for (i in shownSegments) if (i > 0) mark(colors.background, timeline.startUsOf(i), top, tall, 3.dp)
    // The segment that "Delete" would remove.
    draft.chosenSegment?.let { i ->
        val line = 3.dp.toPx()
        val start = x(timeline.startUsOf(i)).coerceAtLeast(-line)
        val end = x(timeline.startUsOf(i) + timeline.segments[i].durationUs).coerceAtMost(size.width + line)
        if (end - start > line) drawRect(colors.tertiary, Offset(start + line / 2, top + line / 2), Size(end - start - line, tall - line), style = Stroke(line))
    }
    for ((us, side) in listOf(from to -1, to to 0)) {
        mark(ReelColors.AccentBlue, us, top, tall, 2.dp)
        val at = x(us)
        if (at in left - 1..left + width + 1) drawGrip(Offset(at + side * Grip.width.toPx(), size.height - Grip.height.toPx()))
    }

    // Small flags for the named markers.
    for (marker in draft.named) if (marker.frame in visible) {
        val at = x(timeline.startUs(marker.frame))
        mark(colors.tertiary, timeline.startUs(marker.frame), top, tall, 1.dp)
        drawPath(Path().apply { moveTo(at, 0f); lineTo(at + top, top / 2); lineTo(at, top); close() }, colors.tertiary)
    }

    val now = draft.positionUs
    if (x(now) in left - 1..left + width + 1) {
        drawRoundRect(ReelColors.Primary, Offset(x(now) - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height), CornerRadius(1.dp.toPx()))
        drawRoundRect(ReelColors.Primary, Offset(x(now) - 5.dp.toPx(), 0f), Size(10.dp.toPx(), 5.dp.toPx()), CornerRadius(2.5.dp.toPx()))
    }

    if (dragged != null) {
        val own = timeline.framesOf(dragged.segment)
        val start = timeline.startUsOf(dragged.segment)
        box(colors.tertiary.copy(alpha = 0.4f), start, start + timeline.segments[dragged.segment].durationUs, top, tall)
        if (dragged.at !in own.first..own.last + 1) mark(colors.tertiary, timeline.markerUs(dragged.at), 0f, size.height, 4.dp)
    }
}

/** As large as it has to be to fill the place, from its middle. */
private fun DrawScope.drawCropped(picture: ImageBitmap, left: Float, right: Float, top: Float, bottom: Float) {
    val room = Size(right - left, bottom - top)
    if (room.width < 1) return
    val scale = maxOf(room.width / picture.width, room.height / picture.height)
    val part = IntSize((room.width / scale).toInt().coerceIn(1, picture.width), (room.height / scale).toInt().coerceIn(1, picture.height))
    // Up to the next one, whatever is rounded.
    val at = IntOffset(floor(left).toInt(), top.toInt())
    drawImage(
        picture, IntOffset((picture.width - part.width) / 2, (picture.height - part.height) / 2), part,
        at, IntSize(ceil(right).toInt() - at.x, ceil(bottom).toInt() - at.y),
    )
}

/** From the middle line up and down. */
private fun DrawScope.drawWave(wave: Wave, color: Color, top: Float, tall: Float, x: (Long) -> Float) {
    val (first, column) = wave.window.run { first to columnUs }
    val durationUs = wave.window.timeline.durationUs
    val middle = top + tall / 2
    val path = Path()
    for ((i, peak) in wave.peaks.withIndex()) {
        val start = (first + i) * column
        if (peak.isNaN() || start < 0 || start >= durationUs) continue
        val from = x(start)
        val to = x(minOf(start + column, durationUs))
        if (to < 0 || from > size.width) continue
        // Silence is a thin line.
        val high = (peak * tall / 2).coerceAtLeast(0.5.dp.toPx())
        path.addRect(Rect(from, middle - high, to, middle + high))
    }
    drawPath(path, color)
}

private fun DrawScope.drawGrip(at: Offset) {
    drawRoundRect(ReelColors.AccentBlue, at, Grip.toSize(), CornerRadius(4.dp.toPx()))
    for (i in -1..1 step 2) {
        val x = at.x + Grip.width.toPx() / 2 + i * 2.dp.toPx()
        drawLine(ReelColors.OnPrimary, Offset(x, at.y + 6.dp.toPx()), Offset(x, at.y + Grip.height.toPx() - 6.dp.toPx()), 1.5.dp.toPx())
    }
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
        drawRoundRect(ReelColors.Hairline, Offset(left, y), Size(width, tall), round)
        val from = x(zoom.view.startUs)
        drawRoundRect(
            ReelColors.Ash, Offset(from, y - 1.dp.toPx()),
            Size((x(zoom.view.endUs) - from).coerceAtLeast(6.dp.toPx()), tall + 2.dp.toPx()), round,
        )
        val now = x(draft.positionUs.toDouble())
        drawLine(colors.onSurface, Offset(now, y - 3.dp.toPx()), Offset(now, y + tall + 3.dp.toPx()), 2.dp.toPx())
    }
}
