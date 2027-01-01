// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import app.reelseam.engine.CopyPlan
import app.reelseam.engine.Draft
import app.reelseam.engine.Edit
import app.reelseam.engine.EngineException
import app.reelseam.engine.ExportMode
import app.reelseam.engine.Extras
import app.reelseam.engine.Footage
import app.reelseam.engine.Segment
import app.reelseam.engine.VideoSettings
import app.reelseam.engine.VideoSource
import app.reelseam.engine.storesChapters

/** The video that sets size and colors of what [segments] make; [first] is the one the edit began with. */
fun mainVideo(segments: List<Segment>, first: Footage): Footage = segments.find { it.source == first }?.source ?: segments.first().source

/**
 * What this job exports, given the [draft] of its project, made of the opened files. The one place where an export from
 * the queue gets its parts, so that it is the same after a restart of the app.
 */
fun QueuedJob.work(draft: Draft, first: Footage): ExportJob {
    val export = parsed.export
    val segments = draft.exportSegments
    val main = mainVideo(segments, first) as VideoSource
    val whole = mainVideo(draft.timeline.segments, first)
    val name = export.name!!
    if (mode == null) {
        val edit = Edit(main, segments, ExportMode.Copy, tracks = draft.soundTracks(whole), startUs = draft.exportStartUs, layers = draft.exportLayers)
        return ExportJob.Audio(edit, track, sound!!, name)
    }
    val container = export.container!!
    val plan = if (mode != ExportMode.Copy) null
    else CopyPlan.of(segments) ?: throw EngineException("This part has no place where the video can be cut cleanly.")
    val extras = Extras(export.leaveOut, if (export.chapters && container.storesChapters) draft.exportChapters(plan) else emptyList(), draft.subtitles, export.tags)
    val edit = if (plan != null) Edit(
        main, plan.segments, ExportMode.Copy, export.sound, draft.sound, plan.startUs(draft.exportStartUs), export.look, extras, layers = draft.exportLayers,
    ) else Edit(
        main, segments, ExportMode.Reencode, export.sound, draft.sound, draft.exportStartUs, export.look, extras, export.video ?: VideoSettings(),
        phoneDecoder, draft.exportOutput(whole, main), draft.exportRate(whole), draft.exportLayers,
    )
    return ExportJob.Video(edit, container, name)
}
