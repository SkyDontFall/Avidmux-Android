// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.avidmuxport.engine.EngineException
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest

/** The original on the left of a line that can be dragged, the export on its right. Both are enlarged and moved together. */
@Composable
fun CompareScreen(comparison: Comparison, load: suspend (Int, Boolean) -> ComparedFrame, onEnd: () -> Unit) {
    BackHandler { onEnd() }
    var frame by rememberSaveable { mutableIntStateOf(0) }
    val zoom = remember { mutableStateOf(PictureZoom()) }
    var shown by remember { mutableStateOf<ComparedFrame?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(comparison) {
        snapshotFlow { frame to zoom.value.isZoomed }.collectLatest { (number, detail) ->
            try {
                shown = load(number, detail)
                problem = null
            } catch (e: EngineException) {
                problem = e.message
            }
        }
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Original and new file", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                IconAction(R.drawable.ic_close, "Close the comparison") { onEnd() }
            }
            BoxWithConstraints(
                Modifier.fillMaxWidth().weight(1f).background(Color.Black).clipToBounds().zoomable(comparison.aspect, zoom), Alignment.Center,
            ) {
                val line = rememberSaveable { mutableFloatStateOf(0.5f) }
                shown?.let { both ->
                    Box(Modifier.aspectRatio(comparison.aspect).enlarged(zoom)) {
                        Image(both.new.asImageBitmap(), "The new file", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    }
                    // Cut off at the line, whatever part of the picture is there.
                    Box(Modifier.fillMaxSize().drawWithContent { clipRect(right = size.width * line.floatValue) { this@drawWithContent.drawContent() } }, Alignment.Center) {
                        Box(Modifier.aspectRatio(comparison.aspect).enlarged(zoom).background(Color.Black), Alignment.Center) {
                            Image(
                                both.original.asImageBitmap(), "The original", Modifier.fillMaxWidth(both.width).fillMaxHeight(both.height),
                                contentScale = ContentScale.FillBounds,
                            )
                        }
                    }
                    Side("Original", Alignment.BottomStart)
                    Side("New file", Alignment.BottomEnd)
                    Line(line, maxWidth)
                } ?: CircularProgressIndicator()
                problem?.let {
                    Box(Modifier.fillMaxSize().background(Color.Black), Alignment.Center) { Text(it, Modifier.padding(16.dp), Color.White, textAlign = TextAlign.Center) }
                }
                ZoomEnd(zoom)
            }
            val last = comparison.original.lastFrame
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 4.dp), Arrangement.SpaceBetween) {
                val style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
                Text("${formatTime(comparison.original.startUs(frame))} / ${formatTime(comparison.original.durationUs)}", style = style)
                Text("Frame $frame", style = style)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconAction(R.drawable.ic_prev_frame, "Previous frame", frame > 0) { frame-- }
                Slider(
                    frame.toFloat(), { frame = it.roundToInt().coerceIn(0, last) }, Modifier.weight(1f).semantics { contentDescription = "Frame" },
                    valueRange = 0f..last.coerceAtLeast(1).toFloat(), enabled = last > 0,
                )
                IconAction(R.drawable.ic_next_frame, "Next frame", frame < last) { frame++ }
            }
        }
    }
}

@Composable
private fun BoxScope.Side(name: String, where: Alignment) = Text(
    name, Modifier.align(where).padding(8.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
    Color.White, style = MaterialTheme.typography.labelMedium,
)

/** [place] goes from 0 to 1. It is not just a value, as several touches can come before the screen is drawn again. The line is much wider for fingers than it looks. */
@Composable
private fun BoxScope.Line(place: MutableFloatState, room: Dp) {
    fun move(to: Float) { place.floatValue = to.coerceIn(0f, 1f) }
    Box(
        Modifier.align(Alignment.CenterStart).offset { IntOffset((room * place.floatValue - 24.dp).roundToPx(), 0) }.width(48.dp).fillMaxHeight()
            .semantics {
                contentDescription = "Line between the original and the new file"
                progressBarRangeInfo = ProgressBarRangeInfo(place.floatValue, 0f..1f)
                setProgress { move(it); true }
            }
            .pointerInput(room) { detectHorizontalDragGestures { change, by -> change.consume(); move(place.floatValue + by / room.toPx()) } },
        Alignment.Center,
    ) {
        Box(Modifier.width(2.dp).fillMaxHeight().background(Color.White))
        Box(Modifier.size(36.dp).background(Color.White, CircleShape), Alignment.Center) {
            Icon(painterResource(R.drawable.ic_compare), null, tint = Color.Black)
        }
    }
}
