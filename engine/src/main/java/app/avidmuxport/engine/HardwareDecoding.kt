// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.media.MediaFormat

/**
 * The phone's decoder for one kind of video, or why the app cannot use one: only one of [name] and [problem] is there.
 * Only re-encoding can use it. What is shown and saved as a picture is always decoded in software.
 */
data class PhoneDecoder(val codec: String, val bitDepth: Int, val name: String?, val problem: String?)

internal const val UNKNOWN_PROFILE = -99

/** Android's COLOR_FormatYUVP010, which came later than the oldest Android that runs this app. */
private const val P010 = 54

private class Kind(val label: String, val type: String)

private val kinds = mapOf(
    "h264" to Kind("H.264", MediaFormat.MIMETYPE_VIDEO_AVC), "hevc" to Kind("HEVC", MediaFormat.MIMETYPE_VIDEO_HEVC),
    "vp9" to Kind("VP9", MediaFormat.MIMETYPE_VIDEO_VP9), "av1" to Kind("AV1", MediaFormat.MIMETYPE_VIDEO_AV1),
    "mpeg2video" to Kind("MPEG-2", MediaFormat.MIMETYPE_VIDEO_MPEG2), "mpeg4" to Kind("MPEG-4", MediaFormat.MIMETYPE_VIDEO_MPEG4),
)

/** Android's numbers for FFmpeg's profiles, of those with 4:2:0 color and 8 or 10 bits. FFmpeg translates them the same way. */
private fun androidProfile(codec: String, profile: Int): Int? = when (codec) {
    "h264" -> when (profile) {
        66 -> CodecProfileLevel.AVCProfileBaseline
        66 or 512 -> CodecProfileLevel.AVCProfileConstrainedBaseline
        77 -> CodecProfileLevel.AVCProfileMain
        88 -> CodecProfileLevel.AVCProfileExtended
        100 -> CodecProfileLevel.AVCProfileHigh
        110, 110 or 2048 -> CodecProfileLevel.AVCProfileHigh10
        else -> null
    }
    "hevc" -> mapOf(1 to CodecProfileLevel.HEVCProfileMain, 2 to CodecProfileLevel.HEVCProfileMain10)[profile]
    "vp9" -> mapOf(0 to CodecProfileLevel.VP9Profile0, 2 to CodecProfileLevel.VP9Profile2)[profile]
    // This is one profile for 8 and 10 bits, and FFmpeg always takes the decoder for the one of Android's with 8.
    "av1" -> CodecProfileLevel.AV1ProfileMain8.takeIf { profile == 0 }
    "mpeg4" -> mapOf(0 to CodecProfileLevel.MPEG4ProfileSimple, 15 to CodecProfileLevel.MPEG4ProfileAdvancedSimple)[profile]
    else -> null
}

/** Finds the decoder that FFmpeg takes for videos like this one. Asks Android, so not for the main thread. */
fun phoneDecoder(video: VideoInfo): PhoneDecoder {
    fun none(why: String) = PhoneDecoder(video.codec, video.bitDepth, null, why)
    val kind = kinds[video.codec] ?: return none("The app cannot use the phone's decoder for this video format.")
    val name = (if (video.bitDepth > 8) "${video.bitDepth}-bit " else "") + kind.label
    if ("420" !in video.pixels || video.width % 2 != 0 || video.height % 2 != 0)
        return none("The app can use the phone's decoder only for videos with 4:2:0 color and an even size.")
    val profile = androidProfile(video.codec, video.profile)
    // MPEG-2 has no profile that FFmpeg asks for.
    val any = video.codec == "mpeg2video" || video.profile == UNKNOWN_PROFILE
    val (decoder, can) = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.asSequence()
        .filter { c -> !c.isEncoder && !c.isSoftwareOnly && c.supportedTypes.any { it.equals(kind.type, ignoreCase = true) } }
        .map { it to it.getCapabilitiesForType(kind.type) }
        .firstOrNull { (_, can) -> can.profileLevels.any { any || it.profile == profile } }
        ?.takeIf { (it, can) ->
            it.isHardwareAccelerated && video.bitDepth in listOf(8, 10) &&
                (video.codec != "av1" || video.bitDepth == 8 || can.profileLevels.any { it.profile == CodecProfileLevel.AV1ProfileMain10 })
        }
        ?: return none("This phone has no chip that decodes $name.")
    if (can.videoCapabilities?.isSizeSupported(video.width, video.height) != true)
        return none("The phone's ${kind.label} decoder does not take ${video.width}×${video.height}.")
    @Suppress("DEPRECATION")  // That is about which one to ask for, and this only looks for what it may give.
    val layouts = if (video.bitDepth == 10) listOf(P010) else listOf(CodecCapabilities.COLOR_FormatYUV420SemiPlanar, CodecCapabilities.COLOR_FormatYUV420Planar)
    if (can.colorFormats.none { it in layouts }) return none("The phone's decoder lays out $name pictures in a way that this app does not know.")
    return PhoneDecoder(video.codec, video.bitDepth, decoder.name, null)
}

/**
 * Decodes some frames of each video in the edit with the phone's decoder and in software: 24 from the first keyframe that is
 * needed, and 24 from the one nearest to the middle of what is used. Returns what is different, written for the user, or
 * null. Throws [PhoneDecoderException] if the decoder fails.
 */
fun phoneDecoderDifference(segments: List<Segment>, progress: Progress? = null): String? = Native.phoneDecoderDifference(
    LongArray(segments.size) { (segments[it].source as VideoSource).handle },
    segments.flatMap { listOf(it.frames.first, it.frames.last) }.toIntArray(), progress,
).ifEmpty { null }

/** For tests: from now on, the phone's decoder fails at one frame and shows another one wrong. */
fun breakPhoneDecoder(failAt: Int = -1, changeAt: Int = -1) = Native.breakPhoneDecoder(failAt, changeAt)
