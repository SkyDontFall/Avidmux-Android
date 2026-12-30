// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.abs

/** What the handle between picture and controls takes away from both. */
val HandleRoom = 10.dp

/** How much of the screen the picture gets. The handle changes it freely; let go, it snaps to one of a few sizes. */
@Stable
class PictureSize(private val sizes: List<Float>, private val limits: ClosedFloatingPointRange<Float>, private val chosen: Float, private val own: Float, private val onChoose: (Float) -> Unit) {
    private var moving by mutableStateOf<Float?>(null)

    val share: Float get() = moving ?: if (chosen > 0) chosen.coerceIn(limits) else own
    val isMoving: Boolean get() = moving != null
    /** Whether the controls decide, as nobody chose a size. */
    val isOwn: Boolean get() = moving == null && chosen <= 0

    fun move(by: Float) {
        moving = (share + by).coerceIn(limits)
    }

    fun letGo() {
        moving?.let(::snap)
        moving = null
    }

    fun snap(to: Float) {
        // One of the fixed sizes may be nearly the same as the picture's own.
        val nearest = (sizes.filter { it in limits && abs(it - own) > 0.05f } + own).minBy { abs(it - to) }
        onChoose(if (nearest == own) 0f else nearest)
    }
}

@Composable
fun rememberPictureSize(chosen: Float, own: Float, sizes: List<Float>, limits: ClosedFloatingPointRange<Float>, onChoose: (Float) -> Unit): PictureSize =
    remember(chosen, own, limits) { PictureSize(sizes, limits, chosen, own, onChoose) }

/** The small bar between the picture and the controls. A finger can take it from a little further away. */
@Composable
fun SizeHandle(size: PictureSize, wide: Boolean, room: Dp) = Box(
    Modifier.zIndex(1f).background(ReelColors.Surface).layout { handle, constraints ->
        val thin = HandleRoom.roundToPx()
        val reach = 40.dp.roundToPx()
        val long = 120.dp.roundToPx()
        val placed = handle.measure(if (wide) Constraints.fixed(reach, long) else Constraints.fixed(long, reach))
        if (wide) layout(thin, constraints.maxHeight) { placed.place((thin - reach) / 2, (constraints.maxHeight - long) / 2) }
        else layout(constraints.maxWidth, thin) { placed.place((constraints.maxWidth - long) / 2, (thin - reach) / 2) }
    }.semantics {
        contentDescription = "Size of the picture"
        progressBarRangeInfo = ProgressBarRangeInfo(size.share, 0f..1f, 9)
        setProgress { size.snap(it); true }
    }.pointerInput(size, wide) {
        detectDragGestures(onDragEnd = size::letGo, onDragCancel = size::letGo) { change, by ->
            change.consume()
            size.move((if (wide) by.x else by.y) / room.toPx())
        }
    },
    Alignment.Center,
) {
    Box(Modifier.size(if (wide) 3.dp else 32.dp, if (wide) 32.dp else 3.dp).clip(CircleShape).background(if (size.isMoving) ReelColors.Primary else ReelColors.Stone))
}
