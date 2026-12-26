// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.avidmuxport.engine.Container
import app.avidmuxport.engine.Look
import kotlin.math.roundToInt

private val SHAPES = listOf(16 to 9, 4 to 3, 1 to 1, 9 to 16, 3 to 4)

private fun turnLabel(turn: Int) = when (turn) {
    90 -> "90° right"
    180 -> "180°"
    270 -> "90° left"
    else -> "Not turned"
}

private fun shapeLabel(shape: Pair<Int, Int>) = "${shape.first}:${shape.second}"

/** Reads a width and a height such as 16:9 or 2.39:1, as whole numbers. Null if it is not such a shape, or one that cannot be meant. */
fun parseShape(text: String): Pair<Int, Int>? {
    val parts = text.trim().replace(',', '.').split(':', '/', 'x', '×').map { it.trim() }
    if (parts.size != 2 || !parts.all { Regex("[0-9]{1,5}(\\.[0-9]{1,3})?").matches(it) }) return null
    var (wide, high) = parts.map { (it.toDouble() * 1000).roundToInt() }
    if (wide == 0 || high == 0 || wide.toDouble() / high !in 0.1..10.0) return null
    fun common(a: Int, b: Int): Int = if (b == 0) a else common(b, a % b)
    common(wide, high).let { wide /= it; high /= it }
    return (wide to high).takeIf { wide <= Look.MOST && high <= Look.MOST }
}

/** How players shall turn and shape the picture, folded away until someone wants it. [picture] is any frame, upright. */
@Composable
fun LookSettings(look: Look, container: Container, picture: Bitmap?, onLook: (Look) -> Unit) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
    var open by rememberSaveable { mutableStateOf(!look.isPlain) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Rotation and shape", Modifier.weight(1f))
        TextButton({ open = !open }) { Text(if (open) "Hide" else "Change") }
    }
    if (!open) return@Column
    val small = MaterialTheme.typography.bodyMedium
    if (!container.storesLook) {
        Text("${container.label} files cannot store another rotation or shape. MP4, MOV and MKV can.", style = small)
        return@Column
    }
    var typing by rememberSaveable { mutableStateOf(false) }
    Chips(listOf(0, 90, 180, 270), look.turn, ::turnLabel) { onLook(look.copy(turn = it)) }
    val chosen = (look.wide to look.high).takeIf { look.wide > 0 }
    val other = -1 to -1
    Chips(
        listOf(null) + SHAPES + listOfNotNull(chosen?.takeIf { it !in SHAPES }, other), chosen,
        { if (it == null) "Same shape" else if (it == other) "Other…" else shapeLabel(it) },
    ) { if (it == other) typing = true else onLook(look.copy(wide = it?.first ?: 0, high = it?.second ?: 0)) }
    if (!look.isPlain) {
        picture?.let { LookedAt(it, look) }
        Text("This is only written into the file, so it needs no re-encoding and loses nothing. Some players ignore it.", style = small)
    }
    if (typing) TypingDialog({ typing = false }) { tight ->
        ShapeEntry(tight, { typing = false }) { typing = false; onLook(look.copy(wide = it.first, high = it.second)) }
    }
}

/** What a player makes of it. */
@Composable
private fun LookedAt(picture: Bitmap, look: Look) {
    val image = remember(picture) { picture.asImageBitmap() }
    val side = look.turn % 180 != 0
    val own = image.width.toFloat() / image.height
    val shape = if (look.wide > 0) look.wide.toFloat() / look.high else if (side) 1 / own else own
    Canvas(Modifier.heightIn(max = 140.dp).aspectRatio(shape, matchHeightConstraintsFirst = shape < 2).semantics { contentDescription = "How players will show it" }) {
        val shown = IntSize(size.width.roundToInt(), size.height.roundToInt())
        val drawn = if (side) IntSize(shown.height, shown.width) else shown
        rotate(look.turn.toFloat()) {
            drawImage(image, dstOffset = IntOffset((shown.width - drawn.width) / 2, (shown.height - drawn.height) / 2), dstSize = drawn)
        }
    }
}

@Composable
private fun ShapeEntry(tight: Boolean, onDismiss: () -> Unit, onShape: (Pair<Int, Int>) -> Unit) = TextEntry(
    "Shape of the picture", "Width to height", "Set", tight, onDismiss, onShape, help = "As it is seen after turning, up to 10:1. For example 2.39:1.",
) { parseShape(it) }
