// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import app.avidmuxport.engine.OutputPicture
import app.avidmuxport.engine.Progress
import app.avidmuxport.engine.StillDecoder
import app.avidmuxport.engine.Timeline
import app.avidmuxport.engine.VideoSource
import java.util.concurrent.CancellationException
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One picture that shows exact frames of an edit in a grid, with their times if [times]. It is [width] pixels wide, unless that gets too large. */
data class ContactSheet(val columns: Int = 4, val rows: Int = 4, val width: Int = 1920, val times: Boolean = true) {
    /** Where everything goes if the frames have this shape. */
    inner class Layout(aspect: Double, count: Int) {
        private val usedRows = (count + columns - 1) / columns
        val width: Int
        val gap: Int
        val cellWidth: Int
        val cellHeight: Int
        /** The room for the time below each frame. */
        val strip: Int
        val height: Int

        init {
            fun heightFor(width: Int): List<Int> {
                val gap = maxOf(2, width / 240)
                val cell = maxOf(8, (width - gap * (columns + 1)) / columns)
                val high = maxOf(2, (cell / aspect).roundToInt())
                val strip = if (times) maxOf(12, minOf(cell / 8, width / 48)) else 0
                return listOf(gap, cell, high, strip, gap + usedRows * (high + strip + gap))
            }
            val area = this@ContactSheet.width.toDouble() * heightFor(this@ContactSheet.width)[4]
            width = if (area <= MOST_PIXELS) this@ContactSheet.width else (this@ContactSheet.width * sqrt(MOST_PIXELS / area)).toInt()
            val (g, w, h, s, all) = heightFor(width)
            gap = g; cellWidth = w; cellHeight = h; strip = s; height = all
        }

        fun left(cell: Int) = gap + cell % columns * (cellWidth + gap)
        fun top(cell: Int) = gap + cell / columns * (cellHeight + strip + gap)
    }

    /** The frames it shows: from the middle of parts that are equally long, or all if there are no more. */
    fun frames(timeline: Timeline, range: IntRange): List<Int> {
        val cells = columns * rows
        if (range.count() <= cells) return range.toList()
        val start = timeline.startUs(range.first)
        val length = timeline.endUs(range.last) - start
        // Where frames are missing, two places can have the same one.
        return List(cells) { timeline.frameAt(start + length * (2 * it + 1) / (2 * cells)) }.distinct()
    }

    /** Draws it in the shape of [aspect]. Other frames are fitted without cropping. With an [output], they have the effects of the edit. */
    fun draw(timeline: Timeline, range: IntRange, aspect: Double, progress: Progress, output: OutputPicture? = null): Bitmap {
        val frames = frames(timeline, range)
        val layout = Layout(aspect, frames.size)
        val sheet = Bitmap.createBitmap(layout.width, layout.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet).apply { drawColor(Color.rgb(16, 16, 16)) }
        val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
        val black = Paint().apply { color = Color.BLACK }
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.MONOSPACE
            textAlign = Paint.Align.CENTER
            textSize = layout.strip * 0.75f
            // The time of a long edit has to fit under a small frame.
            val widest = measureText(formatTime(timeline.durationUs))
            if (widest > layout.cellWidth) textSize *= layout.cellWidth / widest
        }
        var decoder: StillDecoder? = null
        var source: VideoSource? = null
        try {
            for ((i, frame) in frames.withIndex()) {
                if (!progress.onProgress(i.toDouble() / frames.size)) throw CancellationException()
                val place = timeline.sourceFrame(frame, output)
                if (place.source != source) {
                    decoder?.close()
                    decoder = null
                    source = place.source as VideoSource
                    decoder = StillDecoder(source)
                }
                val own = place.aspect
                val wide = minOf(layout.cellWidth.toDouble(), layout.cellHeight * own)
                val picture = decoder!!.render(place.frame, maxOf(wide, wide / own).roundToInt(), place.finish)
                val x = layout.left(i).toFloat()
                val y = layout.top(i).toFloat()
                canvas.drawRect(x, y, x + layout.cellWidth, y + layout.cellHeight, black)
                canvas.drawBitmap(picture, x + (layout.cellWidth - picture.width) / 2, y + (layout.cellHeight - picture.height) / 2, smooth)
                picture.recycle()
                if (times) canvas.drawText(formatTime(timeline.startUs(frame)), x + layout.cellWidth / 2f, y + layout.cellHeight + layout.strip * 0.8f, text)
            }
        } finally {
            decoder?.close()
        }
        return sheet
    }

    companion object {
        /** Takes 160 MB while it is made. */
        const val MOST_PIXELS = 40_000_000.0
        val WIDTHS = listOf(1280, 1920, 2560, 3840)
    }
}
