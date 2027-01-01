// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.reelseam.engine.Draft
import kotlin.math.roundToInt

/** Only the video, with the timeline and a movable bar over it. A tap on the picture hides both, or shows them again. */
@Composable
fun FullScreen(
    state: EditorState, draft: Draft, settings: Settings, timelineZoom: TimelineZoom, model: EditorViewModel, onEnd: () -> Unit,
    picture: @Composable (Modifier, onTap: () -> Unit) -> Unit,
) {
    BackHandler { onEnd() }
    Turned(state.output?.size?.aspect ?: state.main!!.source.info.displayAspect)
    var controls by remember { mutableStateOf(true) }
    Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = MaterialTheme.colorScheme.onSurface) {
        picture(Modifier.fillMaxSize()) { controls = !controls }
        if (controls) Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Box(Modifier.fillMaxWidth().weight(1f)) { Bar(state, draft, settings, model, onEnd) }
            Column(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 4.dp)) {
                state.playbackProblem?.let { Text("This phone cannot play ${it.name}.", Modifier.padding(horizontal = 10.dp), MaterialTheme.colorScheme.error) }
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), Arrangement.SpaceBetween) {
                    val style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
                    Text("${formatTime(draft.positionUs)} / ${formatTime(draft.timeline.durationUs)}", style = style)
                    Text(timelineZoom.hint ?: "Frame ${draft.frame}", style = style)
                }
                // The picture itself needs the room.
                TimelineView(state, draft, timelineZoom, settings, model, pictures = false)
            }
        }
    }
}

/** Hides Android's bars, and turns the screen if the video then gets larger. Undoes both at the end. */
@Composable
private fun Turned(aspect: Double) {
    val activity = LocalActivity.current ?: return
    // Decided once: turning the phone by hand must not turn the picture back.
    val turn = remember {
        when {
            aspect > 1.05 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            aspect < 0.95 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else -> null
        }
    }
    DisposableEffect(activity) {
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        if (turn != null) activity.requestedOrientation = turn
        onDispose {
            bars.show(WindowInsetsCompat.Type.systemBars())
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
}

/** The buttons, at the place the user moved them to with the handle. */
@Composable
private fun Bar(state: EditorState, draft: Draft, settings: Settings, model: EditorViewModel, onEnd: () -> Unit) {
    // While it is moved. After that the settings hold the place.
    var moving by remember { mutableStateOf<Offset?>(null) }
    val kept by rememberUpdatedState(Offset(settings.barX, settings.barY))
    val place = moving ?: kept
    /** The room around the bar, in pixels. */
    var free by remember { mutableStateOf(Offset.Zero) }
    fun keep(at: Offset) = model.change { it.copy(barX = at.x, barY = at.y) }
    Surface(
        Modifier.layout { bar, room ->
            val placed = bar.measure(room.copy(minWidth = 0, minHeight = 0))
            free = Offset((room.maxWidth - placed.width).toFloat(), (room.maxHeight - placed.height).toFloat())
            layout(room.maxWidth, room.maxHeight) { placed.place((free.x * place.x).roundToInt(), (free.y * place.y).roundToInt()) }
        },
        RoundedCornerShape(28.dp), Color.Black.copy(alpha = 0.6f), MaterialTheme.colorScheme.onSurface,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(32.dp, 48.dp).semantics {
                    contentDescription = "Move these buttons"
                    customActions = listOf(
                        CustomAccessibilityAction("To the top") { keep(Offset(0.5f, 0f)); true },
                        CustomAccessibilityAction("To the bottom") { keep(Offset(0.5f, 1f)); true },
                    )
                }.pointerInput(Unit) {
                    detectDragGestures(
                        onDragEnd = { moving?.let(::keep); moving = null }, onDragCancel = { moving = null },
                    ) { change, by ->
                        change.consume()
                        fun part(at: Float, by: Float, free: Float) = if (free <= 0) at else (at + by / free).coerceIn(0f, 1f)
                        val at = moving ?: kept
                        moving = Offset(part(at.x, by.x, free.x), part(at.y, by.y, free.y))
                    }
                },
                Alignment.Center,
            ) { Icon(painterResource(R.drawable.ic_move), null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            val frame = draft.frame
            IconAction(R.drawable.ic_mark_start, "Set start") { model.setStart() }
            IconAction(R.drawable.ic_prev_frame, "Previous frame", frame > 0) { model.step(-1) }
            IconAction(if (state.playing) R.drawable.ic_pause else R.drawable.ic_play, if (state.playing) "Pause" else "Play") {
                model.togglePlay()
            }
            IconAction(R.drawable.ic_next_frame, "Next frame", frame < draft.timeline.lastFrame) { model.step(1) }
            IconAction(R.drawable.ic_mark_end, "Set end") { model.setEnd() }
            IconAction(R.drawable.ic_full_screen_end, "Leave full screen") { onEnd() }
        }
    }
}
