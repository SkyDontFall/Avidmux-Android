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

/** A run of frames, first and last included. */
data class Segment(val source: VideoSource, val frames: IntRange) {
    init {
        require(frames.first >= 0 && frames.last < source.index.count && !frames.isEmpty()) { "bad range $frames" }
    }

    val durationUs: Long get() = source.index.endUs(frames.last) - source.index.startUs(frames.first)
}

/** What to export: segments played one after the other. The first segment's video sets the format. */
data class Edit(val segments: List<Segment>, val mode: ExportMode) {
    init {
        require(segments.isNotEmpty())
    }

    val main: VideoSource get() = segments.first().source
    val durationUs: Long get() = segments.sumOf { it.durationUs }

    companion object {
        /** Null when the range has no usable cut points. The result may be longer than [frames]. */
        fun losslessTrim(source: VideoSource, frames: IntRange): Edit? =
            source.index.snapForCopy(frames)?.let { Edit(listOf(Segment(source, it)), ExportMode.Copy) }
    }
}

object Exporter {
    /** Why this video cannot be copied into the container, or null if it can. */
    fun copyProblem(source: VideoSource, container: Container): String? =
        Native.copyProblem(source.handle, container.ordinal).ifEmpty { null }

    /**
     * Writes the edit to an empty file opened for reading and writing. Blocks until finished; throws
     * [EngineException] on failure and CancellationException when [progress] returns false.
     */
    fun export(edit: Edit, container: Container, output: ParcelFileDescriptor, progress: Progress? = null) {
        val sources = LongArray(edit.segments.size) { edit.segments[it].source.handle }
        val ranges = IntArray(2 * edit.segments.size) { i ->
            edit.segments[i / 2].frames.run { if (i % 2 == 0) first else last }
        }
        when (edit.mode) {
            ExportMode.Copy -> Native.exportCopy(sources, ranges, container.ordinal, output.fd, progress)
            ExportMode.Reencode -> throw EngineException("Not built yet.")
        }
    }
}
