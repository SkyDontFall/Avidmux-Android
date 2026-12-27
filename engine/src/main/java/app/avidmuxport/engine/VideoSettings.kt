// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.media.MediaCodecList
import org.json.JSONException
import org.json.JSONObject

/** What makes the video when it is re-encoded, with FFmpeg's name of the codec. The order matches the native enum. */
enum class VideoEncoder(val label: String, val codec: String?) {
    /** One of the phone's, by what the main video is. */
    Auto("Automatic", null),
    PhoneH264("The phone's H.264 encoder", "h264"),
    PhoneHevc("The phone's HEVC encoder", "hevc"),
    PhoneAv1("The phone's AV1 encoder", "av1"),
    PhoneVp9("The phone's VP9 encoder", "vp9"),
    X264("x264 (H.264)", "h264"),
    X265("x265 (HEVC)", "hevc"),
    SvtAv1("SVT-AV1 (AV1)", "av1"),
    Vpx("libvpx (VP9)", "vp9");

    val isPhones get() = this <= PhoneVp9

    /** About how many bytes of memory it needs for a picture of this size. Measured on a phone, at its slowest where that needs more. */
    fun memoryFor(width: Int, height: Int): Long = width.toLong() * height * when (this) {
        X264, X265 -> 230
        SvtAv1 -> 350
        Vpx -> 170
        else -> 40
    }

    companion object {
        /**
         * Those that work on this phone. For AV1 and VP9, many phones have only slow encoders without a chip for it, and
         * the app brings better ones.
         */
        fun usable(): List<VideoEncoder> {
            val fast = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { it.isEncoder && it.isHardwareAccelerated }.flatMap { it.supportedTypes.toList() }.map { it.lowercase() }.toSet()
            return entries.filter {
                when (it) {
                    PhoneHevc -> "video/hevc" in fast
                    PhoneAv1 -> "video/av01" in fast
                    PhoneVp9 -> "video/x-vnd.on2.vp9" in fast
                    else -> true
                }
            }
        }
    }
}

/** What decides how many bits a video gets from the encoders in the app, if it is not a bitrate. */
enum class Quality(val label: String) { Small("Small file"), Good("Good"), High("High"), Highest("Nearly like the original") }

/** How long an encoder in the app may think. */
enum class Effort(val label: String) { Fast("Fast"), Medium("Medium"), Slow("Slow") }

/** How the picture is re-encoded. */
data class VideoSettings(
    val encoder: VideoEncoder = VideoEncoder.Auto,
    /** Null lets the app choose the bitrate for the phone's encoders, and [quality] decide for the others. */
    val kbps: Int? = null,
    val quality: Quality = Quality.Good,
    val effort: Effort = Effort.Medium,
    /** Counts only where it [canChoosePasses]. */
    val twoPasses: Boolean = false,
    /** At most this many seconds from one keyframe to the next. */
    val keyframes: Int = 2,
    /** The shorter side of the picture, or 0 for that of the main video. Pictures never get larger. */
    val side: Int = 0,
    /** Instead of a bitrate: how many bytes the whole file may have at most. */
    val fileSize: Long? = null,
) {
    init {
        require(
            (kbps == null || kbps in MIN_KBPS..MAX_KBPS) && keyframes in 1..MAX_KEYFRAMES && (side == 0 || side in MIN_SIDE..MAX_SIDE) &&
                (fileSize == null || kbps == null && fileSize in MIN_FILE_SIZE..MAX_FILE_SIZE),
        ) { "bad settings $this" }
    }

    /** With a bitrate, x265 and libvpx always look at the whole video first. x264 does it to meet the size of a file. */
    val canChoosePasses get() = encoder == VideoEncoder.X264 && kbps != null
    val takesTwoPasses get() = when (encoder) {
        VideoEncoder.X264 -> fileSize != null || kbps != null && twoPasses
        VideoEncoder.X265, VideoEncoder.Vpx -> fileSize != null || kbps != null
        else -> false
    }

    fun toJson(): JSONObject = JSONObject().put("encoder", encoder.name.lowercase()).put("kbps", kbps).put("quality", quality.name.lowercase())
        .put("effort", effort.name.lowercase()).put("twoPasses", twoPasses).put("keyframes", keyframes).put("side", side).put("fileSize", fileSize)

    /** [size] is that of the edited picture, or null if the main video decides about it. */
    internal fun toNative(phoneDecoder: Boolean, size: PictureSize?, rate: FrameRate? = null, sdr: Boolean = false) = longArrayOf(
        encoder.ordinal.toLong(), (kbps ?: 0) * 1000L, quality.ordinal.toLong(), effort.ordinal.toLong(),
        if (canChoosePasses && twoPasses) 1 else 0, keyframes.toLong(), side.toLong(), if (phoneDecoder) 1 else 0,
        (size?.width ?: 0).toLong(), (size?.height ?: 0).toLong(), (rate?.pictures ?: 0).toLong(), (rate?.seconds ?: 1).toLong(), if (sdr) 1 else 0,
    )

    companion object {
        const val MIN_KBPS = 50
        const val MAX_KBPS = 400_000
        const val MAX_KEYFRAMES = 60
        const val MIN_SIDE = 64
        const val MAX_SIDE = 8192
        const val MIN_FILE_SIZE = 100_000L
        const val MAX_FILE_SIZE = 100_000_000_000L

        /** Throws [JSONException] or [IllegalArgumentException] if that is no such text. An encoder it does not know becomes [VideoEncoder.Auto]. */
        fun fromJson(json: JSONObject) = VideoSettings(
            VideoEncoder.entries.find { it.name.lowercase() == json.getString("encoder") } ?: VideoEncoder.Auto,
            if (json.isNull("kbps")) null else json.getInt("kbps"),
            Quality.entries.find { it.name.lowercase() == json.getString("quality") } ?: throw JSONException("unknown quality"),
            Effort.entries.find { it.name.lowercase() == json.getString("effort") } ?: throw JSONException("unknown effort"),
            json.getBoolean("twoPasses"), json.getInt("keyframes"), json.getInt("side"),
            if (json.isNull("fileSize")) null else json.getLong("fileSize"),
        )
    }
}

/** The picture that re-encoding makes. The size is as it is seen. */
data class NewPicture(val codec: String, val width: Int, val height: Int)
