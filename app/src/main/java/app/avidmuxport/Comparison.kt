// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.graphics.Bitmap
import android.graphics.Matrix
import app.avidmuxport.engine.Footage
import app.avidmuxport.engine.LayersOver
import app.avidmuxport.engine.Look
import app.avidmuxport.engine.OutputPicture
import app.avidmuxport.engine.SourceFrame
import app.avidmuxport.engine.Timeline
import app.avidmuxport.engine.VideoSource
import kotlin.coroutines.cancellation.CancellationException

/** One frame of an export and the one it was made from, which fills this part of the new picture in the middle. */
class ComparedFrame(val number: Int, val original: Bitmap, val width: Float, val height: Float, val new: Bitmap)

/** An export beside what it was made from: frame for frame the same, only encoded again. With an [output], both have the effects and [layers]. */
class Comparison(
    val original: Timeline, private val main: Footage, private val look: Look, val result: VideoSource, private val output: OutputPicture? = null,
    private val layers: LayersOver? = null,
) {
    val aspect: Float get() = result.info.displayAspect.toFloat()

    /** [isOpen] says whether the videos can still be asked, which can change while this waits. */
    suspend fun frame(number: Int, stills: Stills, detail: Boolean, isOpen: () -> Boolean): ComparedFrame {
        suspend fun render(frame: SourceFrame) = if (isOpen()) stills.render(frame, detail) else throw CancellationException()
        val from = original.sourceFrame(number, output).copy(layers = layers?.at(number))
        val old = render(from)
        val new = render(SourceFrame(result, number))
        val (width, height) = partOf(from.aspect, output?.size?.aspect ?: main.info.displayAspect, look.turn % 180 != 0)
        return ComparedFrame(number, old.turned(look.turn), width, height, new)
    }

    companion object {
        /** How much of a frame with the shape [whole] a picture with the shape [own] fills without cropping, if both are then turned [aside]. */
        fun partOf(own: Double, whole: Double, aside: Boolean): Pair<Float, Float> {
            val width = minOf(1.0, own / whole).toFloat()
            val height = minOf(1.0, whole / own).toFloat()
            return if (aside) height to width else width to height
        }

        private fun Bitmap.turned(by: Int): Bitmap =
            if (by == 0) this else Bitmap.createBitmap(this, 0, 0, width, height, Matrix().apply { postRotate(by.toFloat()) }, false)
    }
}
