// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.os.ParcelFileDescriptor
import kotlin.math.roundToInt

/** Image files that play by themselves, without sound. */
enum class AnimationType(val label: String, val extension: String, val mimeType: String) {
    Gif("GIF", "gif", "image/gif"),
    WebP("WebP", "webp", "image/webp"),
}

/**
 * How a part becomes such a file. [rate] is in frames per second; null takes every frame, but at most 50 per second, as
 * browsers slow down what is faster. It plays [plays] times, or for ever if that is 0. Only WebP has a [quality]: 0 to 100,
 * or [LOSSLESS].
 */
data class Animation(val type: AnimationType, val width: Int, val height: Int, val rate: Int? = null, val plays: Int = 0, val quality: Int = 75) {
    /** An edit with effects needs a [picture], see [Draft.output], and so do [layers], and HDR, see [withoutHdr]. */
    fun write(segments: List<Segment>, output: ParcelFileDescriptor, progress: Progress? = null, picture: OutputPicture? = null, layers: LayersOver? = null) = layers.opened { handle, times -> Native.writeAnimation(
        handles(segments), segments.nativeRanges(), segments.nativeEffects(), main(picture), picture?.size?.width ?: 0, picture?.size?.height ?: 0, picture?.conversion == Conversion.Picture,
        type == AnimationType.WebP, width, height, rate ?: 0, plays, quality, handle, times, output.fd, progress,
    ) }

    /** About how large the file will be, found out with a few of the frames. */
    fun expectedBytes(segments: List<Segment>, progress: Progress? = null, picture: OutputPicture? = null, layers: LayersOver? = null): Long = layers.opened { handle, times -> Native.animationSize(
        handles(segments), segments.nativeRanges(), segments.nativeEffects(), main(picture), picture?.size?.width ?: 0, picture?.size?.height ?: 0, picture?.conversion == Conversion.Picture,
        type == AnimationType.WebP, width, height, rate ?: 0, plays, quality, handle, times, progress,
    ) }

    private fun main(picture: OutputPicture?) = (picture?.main as VideoSource?)?.handle ?: 0

    private fun handles(segments: List<Segment>) = LongArray(segments.size) { (segments[it].source as VideoSource).handle }

    companion object {
        const val LOSSLESS = 101
        /** Longer ones get so large that a video serves better. */
        const val SUGGESTED_US = 10_000_000L
        val RATES = listOf(5, 8, 10, 12, 15, 20, 25)
        val SIDES = listOf(240, 320, 480, 640, 800, 1080)

        /** The size of this video as it is seen, with at most [longest] pixels on its longer side. */
        fun sizeOf(info: VideoInfo, longest: Int): Pair<Int, Int> {
            val high = (if (info.rotation % 180 == 0) info.height else info.width).toDouble()
            val wide = high * info.displayAspect
            val scale = minOf(1.0, longest / maxOf(wide, high))
            return (wide * scale).roundToInt().coerceAtLeast(1) to (high * scale).roundToInt().coerceAtLeast(1)
        }

        /** The same for finished pictures. */
        fun sizeOf(picture: PictureSize, longest: Int): Pair<Int, Int> {
            val scale = minOf(1.0, longest.toDouble() / maxOf(picture.width, picture.height))
            return (picture.width * scale).roundToInt().coerceAtLeast(1) to (picture.height * scale).roundToInt().coerceAtLeast(1)
        }
    }
}
