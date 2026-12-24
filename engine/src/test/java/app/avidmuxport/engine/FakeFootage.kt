// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

/** A video that exists only as numbers. By default 25 frames per second and a keyframe every 10 frames. */
class FakeFootage(
    private val name: String,
    frames: Int,
    times: LongArray = LongArray(frames + 1) { it * 40_000L },
    keys: IntArray = IntArray((frames + 9) / 10) { it * 10 },
    joins: IntArray = keys,
    override val info: VideoInfo = info(),
) : Footage {
    override val index = FrameIndex(
        times, keys, keys, keys.drop(1).map { it - 1 }.plus(frames - 1).toIntArray(), joins,
    )

    override fun toString() = name

    companion object {
        fun info(width: Int = 640, codec: String = "h264", audio: Int = 1) = VideoInfo(
            "mov,mp4", codec, width, 360, 0, 1.0, 8, "bt709", 1_000_000, 0, 0,
            List(audio) { AudioTrack("aac", 2, 48000, "") },
        )
    }
}

/** With exactly these frames marked. */
fun Draft.mark(frames: IntRange): Draft = copy(markers = Markers(frames.first, frames.last + 1))
