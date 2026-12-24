// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

/** Output file types. The order matches the native enum. */
enum class Container(val label: String, val extension: String, val mimeType: String) {
    Mp4("MP4", "mp4", "video/mp4"),
    Mkv("MKV", "mkv", "video/x-matroska"),
    Mov("MOV", "mov", "video/quicktime"),
    Ts("TS", "ts", "video/mp2ts"),
    Mpg("MPG", "mpg", "video/mpeg"),
    Flv("FLV", "flv", "video/x-flv"),
    RawH264("Raw H.264", "h264", "application/octet-stream"),
    RawHevc("Raw HEVC", "hevc", "application/octet-stream");

    /** Only a stream of video for other programs, without sound or the time of each frame. */
    val isRaw get() = this == RawH264 || this == RawHevc

    /** Whether such files can say that the picture is turned and which shape it has. */
    val storesLook get() = this == Mp4 || this == Mkv || this == Mov

    /** Whether Android's own reader heeds that the picture is turned. */
    val androidTurns get() = this == Mp4 || this == Mov

    /**
     * Whether Android's own reader finds video or sound of this kind, by FFmpeg's name for it, in such files. Many galleries
     * and players depend on it. OutputsTest holds this against what a phone does.
     */
    fun androidFinds(codec: String, channels: Int = 2): Boolean = !(this == Mov && codec.startsWith("pcm_") && channels > 2) && codec in when (this) {
        Mp4 -> setOf("h264", "hevc", "vp9", "av1", "mpeg4", "mpeg2video", "aac", "ac3", "eac3", "mp3", "opus", "vorbis", "flac", "alac")
        Mkv -> setOf(
            "h264", "hevc", "vp8", "vp9", "av1", "mpeg4", "mpeg1video", "mpeg2video", "mjpeg",
            "aac", "mp3", "mp2", "opus", "vorbis", "flac", "pcm_s16le", "pcm_s24le",
        )
        Mov -> setOf("h264", "hevc", "mpeg4", "aac", "mp3", "alac", "pcm_s16le", "pcm_s16be")
        Ts -> setOf("h264", "mpeg4", "mpeg1video", "mpeg2video", "aac", "ac3", "eac3", "mp3", "mp2")
        Mpg -> setOf("mpeg1video", "mpeg2video", "mp3", "mp2")
        Flv, RawH264, RawHevc -> emptySet()
    }

    companion object {
        /** MP4 and MOV stay in that family; everything else goes to MKV, which holds almost any codec. Pictures have to be encoded anyway. */
        fun defaultFor(info: VideoInfo): Container = if (info.isMp4Family || info.isImages) Mp4 else Mkv
    }
}
