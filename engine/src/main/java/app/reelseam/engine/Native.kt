// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import android.graphics.Bitmap

/** Raw JNI entry points. App code uses the typed wrappers in this package instead. */
internal object Native {
    init {
        System.loadLibrary("reelseam_engine")
    }

    external fun version(): String

    external fun openSource(fd: Int, progress: Progress?): Long
    /** [rate] pictures are shown in [per] seconds. */
    external fun openImages(names: Array<String>, sizes: LongArray, rate: Int, per: Int, open: ImageOpener): Long
    external fun openSound(fd: Int, progress: Progress?): Long
    /** Of a video or an audio file. */
    external fun closeFile(file: Long)
    external fun describeSource(source: Long): String
    external fun describeDetails(source: Long): String
    external fun describeSound(file: Long): String
    external fun describeSubtitles(text: String): String
    external fun frameTimes(source: Long): LongArray
    external fun keyframes(source: Long): IntArray
    external fun copyStarts(source: Long): IntArray
    external fun copyEnds(source: Long): IntArray
    external fun joinStarts(source: Long): IntArray

    external fun openDecoder(source: Long, rough: Boolean, phones: Boolean): Long
    external fun closeDecoder(decoder: Long)
    /** From now on, this decoder gives finished pictures: with these effects, in this size and with the colors of [main] after this [Conversion]. With no size, the frames as they are. */
    external fun finishFrames(decoder: Long, main: Long, effects: String, width: Int, height: Int, conversion: Int)
    /** In a transition, [other] is a second decoder for [otherFrame], and [kind] and [share] say how both are mixed. Otherwise it is 0. */
    external fun renderFrame(decoder: Long, frame: Int, other: Long, otherFrame: Int, kind: Int, share: Double, layers: Long, timeUs: Long, bitmap: Bitmap)
    /** Why this file cannot be used as a LUT, or empty. */
    external fun lutProblem(path: String): String
    /** Width and height of a picture file, upright; throws if it cannot be used. */
    external fun pictureSize(path: String): IntArray
    /** The font that all text is drawn with: the bytes of a TrueType or OpenType file. */
    external fun useFont(data: ByteArray)
    /** The file with the model of the noise remover. */
    external fun useNoiseModel(path: String)

    external fun findBorders(source: Long, first: Int, last: Int, effects: String, progress: Progress?): IntArray?
    /** The time where the object was lost or -1, then the time and middle of the area in each frame from [first] on. */
    external fun followArea(source: Long, first: Int, last: Int, left: Double, top: Double, width: Double, height: Double, progress: Progress?): DoubleArray

    /** For each frame of [first]..[last]: time, x, y, angle and zoom, how it moves so that the picture stays steady (G2). */
    external fun examineShake(source: Long, first: Int, last: Int, shakiness: Int, smoothing: Int, zooms: Boolean, progress: Progress?): DoubleArray
    external fun sceneScores(source: Long, first: Int, last: Int, progress: Progress?): FloatArray
    external fun findBlack(source: Long, first: Int, last: Int, backward: Boolean, progress: Progress?): Int

    /** The first ones are those of [renderFrame]. */
    external fun grabFrame(decoder: Long, frame: Int, other: Long, otherFrame: Int, kind: Int, share: Double, layers: Long, timeUs: Long, fd: Int)
    /** Layers over an edit, from what [NativeLayers] writes. The segments are those of their videos. */
    external fun openLayers(sources: LongArray, ranges: LongArray, effects: Array<String>, text: String): Long
    external fun closeLayers(layers: Long)
    /** For [LayerPicture]. [text] is what [NativeLayers] writes for one layer without a video. */
    external fun openLayerPicture(text: String, width: Int, height: Int, scale: Double): Long
    external fun closeLayerPicture(picture: Long)
    /** Width, height, and how long an animation is, or 0. */
    external fun layerPictureFacts(picture: Long): LongArray
    external fun layerPictureAt(picture: Long, timeUs: Long): Int
    external fun drawLayerPicture(picture: Long, number: Int, bitmap: Bitmap)

    external fun joinProblem(first: Long, other: Long): String
    external fun needsSetsInStream(first: Long, other: Long): Boolean
    external fun pictureProblem(source: Long, container: Int): String
    external fun soundFileFor(codec: String): Int
    external fun containerProblem(container: Int): String
    // The array called encoding comes from VideoSettings.
    external fun encodeProblem(main: Long, container: Int, encoding: LongArray): String
    /** Codec, width and height, with spaces between them. */
    external fun newPicture(main: Long, container: Int, encoding: LongArray): String
    external fun reencodeWarnings(main: Long, sources: LongArray, ranges: LongArray, container: Int, encoding: LongArray): String
    /** Empty if the phone's decoder shows the same as software. */
    external fun phoneDecoderDifference(sources: LongArray, ranges: LongArray, progress: Progress?): String
    external fun breakPhoneDecoder(failAt: Int, changeAt: Int)

    // Audio tracks are described by the arrays of Flat; start is in nanoseconds. What writes files returns the number of clipped samples and the lowest gain of a mix.
    external fun copyProblems(
        sources: LongArray, ranges: LongArray, start: Long,
        longs: LongArray, ints: IntArray, gains: DoubleArray, languages: Array<String>, container: Int, exact: Boolean,
    ): Array<String>
    external fun peak(
        sources: LongArray, ranges: LongArray, start: Long,
        longs: LongArray, ints: IntArray, gains: DoubleArray, languages: Array<String>, progress: Progress?,
    ): Double
    /** The silent parts of the first track as it is heard, in microseconds of the result: the start and the end of each. */
    external fun silences(
        sources: LongArray, ranges: LongArray, start: Long,
        longs: LongArray, ints: IntArray, gains: DoubleArray, languages: Array<String>, limit: Double, shortestUs: Long, keepUs: Long, progress: Progress?,
    ): LongArray
    /** What all these tracks have in packets if they are copied. */
    external fun soundBytes(sources: LongArray, ranges: LongArray, start: Long, longs: LongArray, ints: IntArray, gains: DoubleArray, languages: Array<String>): Long
    external fun exportCopy(
        sources: LongArray, ranges: LongArray, start: Long, longs: LongArray, ints: IntArray, gains: DoubleArray, languages: Array<String>,
        turn: Int, wide: Int, high: Int, tags: Array<String>, trackNames: Boolean, chapterStarts: LongArray, chapterNames: Array<String>,
        subtitleVideos: LongArray, subtitleInts: IntArray, subtitleTexts: Array<String>, container: Int, fd: Int, progress: Progress?,
    ): DoubleArray
    /** [notes] is an empty folder that two passes may write to. [layers] is 0 without any, or else [times] has the time of the edit for each frame. */
    external fun exportReencode(
        main: Long, sources: LongArray, ranges: LongArray, start: Long, longs: LongArray, ints: IntArray, gains: DoubleArray, languages: Array<String>,
        turn: Int, wide: Int, high: Int, tags: Array<String>, trackNames: Boolean, chapterStarts: LongArray, chapterNames: Array<String>,
        subtitleVideos: LongArray, subtitleInts: IntArray, subtitleTexts: Array<String>, container: Int, encoding: LongArray, effects: Array<String>, notes: String, layers: Long, times: LongArray,
        fd: Int, progress: Progress?,
    ): DoubleArray
    external fun saveSound(
        sources: LongArray, ranges: LongArray, start: Long,
        longs: LongArray, ints: IntArray, gains: DoubleArray, languages: Array<String>, container: Int, fd: Int, progress: Progress?,
    ): DoubleArray
    /** For [ranges], see [nativeRanges]. The size of the finished pictures is 0 without effects. With [sdr], an HDR main video gets normal colors. */
    external fun writeAnimation(
        sources: LongArray, ranges: LongArray, effects: Array<String>, main: Long, pictureWidth: Int, pictureHeight: Int, sdr: Boolean, webp: Boolean, width: Int, height: Int, rate: Int, plays: Int, quality: Int, layers: Long, times: LongArray, fd: Int, progress: Progress?,
    )
    external fun animationSize(
        sources: LongArray, ranges: LongArray, effects: Array<String>, main: Long, pictureWidth: Int, pictureHeight: Int, sdr: Boolean, webp: Boolean, width: Int, height: Int, rate: Int, plays: Int, quality: Int, layers: Long, times: LongArray, progress: Progress?,
    ): Long
    external fun openStream(
        sources: LongArray, ranges: LongArray, start: Long,
        longs: LongArray, ints: IntArray, gains: DoubleArray, languages: Array<String>,
    ): Long
    external fun closeStream(stream: Long)
    external fun readStream(stream: Long, first: Long, out: ShortArray, count: Int)

    external fun soundPieces(
        sources: LongArray, ranges: LongArray, start: Long,
        longs: LongArray, ints: IntArray, gains: DoubleArray, languages: Array<String>,
    ): LongArray
    external fun openLoudness(file: Long, track: Int, channels: Int, inputs: Int, map: IntArray): Long
    external fun closeLoudness(handle: Long)
    external fun readLoudness(handle: Long, first: Long, out: ShortArray)

    external fun readAudio(source: Long, track: Int, rate: Int): FloatArray
    external fun audioPacketHashes(file: Long, track: Int): LongArray
    external fun videoPacketHashes(source: Long, first: Int, last: Int): LongArray
}

object Engine {
    /** FFmpeg version, license and the encoders this build relies on. */
    fun version(): String = Native.version()
}

/** A problem with a file or an export. The message is written for the user. */
open class EngineException(message: String) : Exception(message)

/** The phone's decoder failed or showed something wrong. The app can still decode the video in software. */
class PhoneDecoderException(message: String) : EngineException(message)

/** Receives 0..1 on the calling thread. Return false to cancel. */
fun interface Progress {
    fun onProgress(value: Double): Boolean
}
