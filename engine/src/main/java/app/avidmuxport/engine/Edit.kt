// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.os.ParcelFileDescriptor

/** Output file types. The order matches the native enum. */
enum class Container(val label: String, val extension: String, val mimeType: String) {
    Mp4("MP4", "mp4", "video/mp4"),
    Mkv("MKV", "mkv", "video/x-matroska");

    companion object {
        /** MP4 and MOV stay in that family; everything else goes to MKV, which holds almost any codec. */
        fun defaultFor(info: VideoInfo): Container = if (info.isMp4Family) Mp4 else Mkv
    }
}

enum class ExportMode { Copy, Reencode }

/** What happens to the sound when the picture is re-encoded. */
enum class Sound(val label: String) { Original("Keep original sound"), Aac("Convert to AAC") }

/** A run of frames, first and last included. */
data class Segment(val source: Footage, val frames: IntRange) {
    init {
        require(frames.first >= 0 && frames.last < source.index.count && !frames.isEmpty()) { "bad range $frames" }
    }

    val durationUs: Long get() = source.index.endUs(frames.last) - source.index.startUs(frames.first)
}

/**
 * What to export: segments played one after the other. [main] sets the format of the result. [sound] only
 * matters when re-encoding; a copy always keeps the sound.
 */
data class Edit(
    val main: VideoSource, val segments: List<Segment>, val mode: ExportMode, val sound: Sound = Sound.Aac,
) {
    init {
        require(segments.any { it.source == main })
    }

    val durationUs: Long get() = segments.sumOf { it.durationUs }

    companion object {
        /** Exactly [frames], re-encoded. */
        fun exactTrim(source: VideoSource, frames: IntRange) =
            Edit(source, listOf(Segment(source, frames)), ExportMode.Reencode)

        /** All of [main] with all of [clip] starting at frame [at]; the frame count means after the end. */
        fun insert(main: VideoSource, clip: VideoSource, at: Int): Edit {
            val last = main.index.lastFrame
            require(at in 0..last + 1) { "bad position $at" }
            return Edit(
                main,
                listOfNotNull(
                    if (at > 0) Segment(main, 0..<at) else null,
                    Segment(clip, 0..clip.index.lastFrame),
                    if (at <= last) Segment(main, at..last) else null,
                ),
                ExportMode.Reencode,
            )
        }

        /** Null when the range has no usable cut points. The result may be longer than [frames]. */
        fun losslessTrim(source: VideoSource, frames: IntRange): Edit? =
            source.index.snapForCopy(frames)?.let { Edit(source, listOf(Segment(source, it)), ExportMode.Copy) }
    }
}

object Exporter {
    /** Why this video cannot be copied into the container, or null if it can. */
    fun copyProblem(source: VideoSource, container: Container): String? =
        Native.copyProblem(source.handle, container.ordinal).ifEmpty { null }

    /**
     * Why copying cannot join these segments, or null if it can. Where they are cut is up to [CopyPlan].
     * [nameOf] names a video in the message. Reads from the files.
     */
    fun joinProblem(segments: List<Segment>, container: Container, nameOf: (Footage) -> String): String? {
        val sources = segments.map { it.source as VideoSource }.distinct()
        for (s in sources) {
            copyProblem(s, container)?.let { return if (sources.size == 1) it else "${nameOf(s)}: $it" }
            val difference = Native.joinProblem(sources[0].handle, s.handle)
            if (difference.isNotEmpty())
                return "${nameOf(s)} cannot follow ${nameOf(sources[0])} without re-encoding: $difference."
        }
        if (segments.size > 1) for (s in sources) if (s.info.audio.isNotEmpty())
            Native.soundProblem(s.handle, container.ordinal).ifEmpty { null }?.let { return it }
        return null
    }

    /** Whether the segments were encoded so differently that some players may fail at the cuts between them. */
    fun isRiskyJoin(segments: List<Segment>): Boolean {
        val sources = segments.map { it.source as VideoSource }.distinct()
        return sources.any { Native.needsSetsInStream(sources[0].handle, it.handle) }
    }

    /** Why re-encoding these segments cannot keep the original sound, or null if it can. Reads from the file. */
    fun originalSoundProblem(edit: Edit, container: Container): String? = when {
        edit.segments.any { it.source != edit.main } -> "The parts come from different videos, so their sound has to be converted to match."
        else -> Native.soundProblem(edit.main.handle, container.ordinal).ifEmpty { null }
    }

    /**
     * Writes the edit to an empty file opened for reading and writing. Blocks until finished; throws
     * [EngineException] on failure and CancellationException when [progress] returns false.
     */
    fun export(edit: Edit, container: Container, output: ParcelFileDescriptor, progress: Progress? = null) {
        val (sources, ranges) = edit.flatten()
        when (edit.mode) {
            ExportMode.Copy -> Native.exportCopy(sources, ranges, container.ordinal, output.fd, progress)
            ExportMode.Reencode -> Native.exportReencode(
                edit.main.handle, sources, ranges, edit.sound == Sound.Original, container.ordinal, output.fd, progress,
            )
        }
    }

    /** The video codec re-encoding uses. May try out the phone's encoder, so not for the main thread. */
    fun reencodedAs(main: VideoSource): String = if (Native.outputCodec(main.handle) == "hevc") "HEVC" else "H.264"

    /** What re-encoding this edit loses, written for the user. Ask before exporting unless empty. */
    fun reencodeWarnings(edit: Edit): List<String> {
        val (sources, ranges) = edit.flatten()
        return Native.reencodeWarnings(edit.main.handle, sources, ranges).lines().filter { it.isNotEmpty() }
    }

    /** Source handles, and the first and last frame of each segment in turn. */
    private fun Edit.flatten() = Pair(
        LongArray(segments.size) { (segments[it].source as VideoSource).handle },
        IntArray(2 * segments.size) { i -> segments[i / 2].frames.run { if (i % 2 == 0) first else last } },
    )
}
