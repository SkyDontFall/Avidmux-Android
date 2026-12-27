// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlin.math.max

/**
 * How the picture is enlarged on screen; exports know nothing of it. [x] and [y] say how far its middle is from the
 * middle of the view, in widths and heights of the picture before it was enlarged. So a view of another size shows the
 * same part.
 */
data class PictureZoom(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f) {
    val isZoomed: Boolean get() = scale > 1f

    /**
     * After fingers around [center], counted from the middle of the view, have moved by [pan] and spread by [zoom]. What
     * was under them stays there. [picture] is the size before it is enlarged. It never leaves a gap that it could fill.
     */
    fun after(center: Offset, pan: Offset, zoom: Float, picture: Size, view: Size): PictureZoom {
        val new = (scale * zoom).coerceIn(1f, MAX)
        val grown = new / scale
        fun moved(at: Float, center: Float, pan: Float, picture: Float, view: Float): Float {
            val free = max(0f, (picture * new - view) / 2)
            return ((at * picture - center) * grown + center + pan).coerceIn(-free, free) / picture
        }
        return PictureZoom(new, moved(x, center.x, pan.x, picture.width, view.width), moved(y, center.y, pan.y, picture.height, view.height))
    }

    companion object {
        const val MAX = 10f
        /** What two quick taps enlarge to. */
        const val TAPPED = 2.5f

        /** The size of a picture that fits into the view. */
        fun fit(aspect: Float, view: Size): Size =
            if (view.width / aspect <= view.height) Size(view.width, view.width / aspect) else Size(view.height * aspect, view.height)
    }
}
