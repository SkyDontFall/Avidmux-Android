// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.avidmuxport.engine.FrameIndex

/** Timeline of the whole video: chosen range, keyframe marks and the current frame. */
@Composable
fun Scrubber(index: FrameIndex, frame: Int, range: IntRange, onSeek: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val seek by rememberUpdatedState(onSeek)
    val inset = 10.dp
    Canvas(
        modifier
            .fillMaxWidth()
            .height(56.dp)
            .semantics {
                contentDescription = "Position"
                stateDescription = "Frame $frame, ${formatTime(index.startUs(frame))}"
                progressBarRangeInfo = ProgressBarRangeInfo(frame.toFloat(), 0f..index.lastFrame.toFloat())
                setProgress { seek(it.toInt()); true }
            }
            .pointerInput(index) {
                fun frameAt(x: Float): Int {
                    val part = ((x - inset.toPx()) / (size.width - 2 * inset.toPx())).coerceIn(0f, 1f)
                    return index.frameAt((part.toDouble() * index.durationUs).toLong())
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    seek(frameAt(down.position.x))
                    horizontalDrag(down.id) {
                        it.consume()
                        seek(frameAt(it.position.x))
                    }
                }
            },
    ) {
        val left = inset.toPx()
        val width = size.width - 2 * left
        fun x(us: Long) = left + width * (us.toDouble() / index.durationUs).toFloat()
        val top = size.height / 2 - 14.dp.toPx()
        val tall = 28.dp.toPx()
        val corner = CornerRadius(4.dp.toPx())
        drawRoundRect(colors.surfaceVariant, Offset(left, top), Size(width, tall), corner)
        val from = x(index.startUs(range.first))
        val to = x(index.endUs(range.last))
        drawRoundRect(colors.primaryContainer, Offset(from, top), Size((to - from).coerceAtLeast(2f), tall), corner)
        // Marks closer together than this would merge into a solid bar.
        if (index.keyframeCount * 5.dp.toPx() < width) {
            for (key in index.keyframesIn(0..index.lastFrame)) {
                val at = x(index.startUs(key))
                drawLine(colors.outline, Offset(at, top + tall * 0.6f), Offset(at, top + tall), 1.dp.toPx())
            }
        }
        drawLine(colors.primary, Offset(from, top), Offset(from, top + tall), 2.dp.toPx())
        drawLine(colors.primary, Offset(to, top), Offset(to, top + tall), 2.dp.toPx())
        val now = x(index.startUs(frame))
        drawRoundRect(
            colors.onSurface, Offset(now - 2.dp.toPx(), top - 8.dp.toPx()),
            Size(4.dp.toPx(), tall + 16.dp.toPx()), CornerRadius(2.dp.toPx()),
        )
    }
}
