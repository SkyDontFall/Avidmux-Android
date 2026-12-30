// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.net.Uri
import app.reelseam.engine.Container
import app.reelseam.engine.CopyPlan
import app.reelseam.engine.Draft
import app.reelseam.engine.EffectFile
import app.reelseam.engine.EngineException
import app.reelseam.engine.ExportChoices
import app.reelseam.engine.ExportMode
import app.reelseam.engine.Exporter
import app.reelseam.engine.Look
import app.reelseam.engine.Preset
import app.reelseam.engine.Project
import app.reelseam.engine.ProjectSource
import app.reelseam.engine.Template
import app.reelseam.engine.Timeline
import app.reelseam.engine.VideoSource
import app.reelseam.engine.lengthUs
import app.reelseam.engine.planSize
import app.reelseam.engine.problem
import app.reelseam.engine.whole
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One video of a batch: what its export would be. Without a [job] it is left out, for the reason [problem]. */
data class BatchItem(val name: String, val detail: String, val problem: String?, val job: QueuedJob?)

data class BatchState(
    val videos: List<Uri> = emptyList(),
    /** The names of the chosen template and preset. */
    val template: String? = null, val preset: String? = null,
    val pattern: String = "{name}",
    /** Without a preset: whether the picture is encoded anew. */
    val reencodes: Boolean = false,
    /** Which of the intro, outro and watermark each result gets. */
    val added: Set<Branding> = emptySet(),
    /** Null while the videos are looked at. */
    val items: List<BatchItem>? = emptyList(),
)

/**
 * A template and a preset for many videos. Each video is looked at before anything is queued, so that the user sees what
 * each export would be, and which are left out.
 */
class Batch(private val app: App) {
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val _state = MutableStateFlow(BatchState())
    val state: StateFlow<BatchState> = _state.asStateFlow()

    /** The videos that were opened, only used while [lock] is held. */
    private val opened = mutableMapOf<Uri, Result<OpenVideo>>()
    /** Those of them that the app may read only as long as they are held. */
    private val held = mutableSetOf<Uri>()
    private val lock = Mutex()
    private var check: Job? = null

    fun change(change: (BatchState) -> BatchState) {
        _state.update(change)
        check?.cancel()
        val wanted = _state.value
        if (wanted.videos.isEmpty()) return _state.update { it.copy(items = emptyList()) }
        _state.update { it.copy(items = null) }
        check = scope.launch {
            val items = lock.withLock {
                val files = app.brand.files.value.filterKeys { it in wanted.added }
                val joined = listOf(Branding.Intro, Branding.Outro).associateWith { kind -> files[kind]?.let { open(Uri.fromFile(it)) } }
                val watermark = files[Branding.Watermark]?.let { keep(it) }
                val broken = (joined.values + watermark).firstNotNullOfOrNull { it?.exceptionOrNull() }
                val added = Added(
                    joined[Branding.Intro]?.getOrNull(), joined[Branding.Outro]?.getOrNull(),
                    watermark?.getOrNull(),
                )
                wanted.videos.mapIndexed { i, uri ->
                    if (broken == null) look(uri, wanted, i + 1, added)
                    else BatchItem(VideoLoader(app).displayName(uri), "", broken.message, null)
                }
            }
            _state.update { it.copy(items = items) }
        }
    }

    private suspend fun keep(watermark: File): Result<EffectFile> = withContext(Dispatchers.IO) {
        try {
            Result.success(watermark.inputStream().use { EffectFile.store(it, watermark.name) })
        } catch (e: IOException) {
            app.log.error("Keeping the watermark of a batch", e)
            Result.failure(EngineException("The watermark could not be copied. Is the storage full?"))
        }
    }

    /** Only while [lock] is held. */
    private suspend fun open(uri: Uri): Result<OpenVideo> =
        opened[uri] ?: try {
            // Kept until the batch is over, then for as long as a job needs it, and given back otherwise.
            if (uri.scheme != "file" && held.add(uri)) app.grants.hold(uri)
            var found: OpenVideo? = null
            try {
                VideoLoader(app, claims = false).load(uri, {}) { found = it }
            } finally {
                // Kept even if the choice changed meanwhile, so that it is closed with the others.
                found?.let { opened[uri] = Result.success(it) }
            }
            opened.getValue(uri)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            app.log.error("Looking at a video of a batch", e)
            Result.failure<OpenVideo>(EngineException(explain(e))).also { opened[uri] = it }
        }

    private suspend fun look(uri: Uri, wanted: BatchState, index: Int, added: Added): BatchItem {
        val video = open(uri)
        val open = video.getOrElse { return BatchItem(VideoLoader(app).displayName(uri), "", it.message, null) }
        val presets = app.presets.all.value
        val templates = app.templates.all.value
        val usual = app.settings.settings.value
        return withContext(Dispatchers.IO) {
            ensureActive()
            batchItem(
                open, templates.find { it.name == wanted.template }, presets.find { it.name == wanted.preset },
                wanted, index, wanted.videos.size, usual, added,
            )
        }
    }

    /** Queues all that are not left out. */
    fun add() {
        val jobs = _state.value.items.orEmpty().mapNotNull { it.job }
        jobs.forEach { app.exports.enqueue(it) }
        clear()
    }

    /** Forgets the videos. The choices stay for the next time. */
    fun clear() {
        check?.cancel()
        _state.update { it.copy(videos = emptyList(), items = emptyList()) }
        scope.launch {
            lock.withLock {
                opened.values.forEach { it.getOrNull()?.source?.close() }
                opened.clear()
                held.forEach(app.grants::letGo)
                held.clear()
            }
            app.exports.releaseGrants()
        }
    }
}

/** The opened intro and outro, and the watermark, that each result of a batch gets. */
class Added(val intro: OpenVideo? = null, val outro: OpenVideo? = null, val watermark: EffectFile? = null)

/** The export of [video], cut by [template] and set by [preset], as the [index]th of [of] videos. */
fun batchItem(
    video: OpenVideo, template: Template?, preset: Preset?, wanted: BatchState, index: Int, of: Int, usual: Settings, added: Added = Added(),
): BatchItem {
    val source: VideoSource = video.source
    val length = formatTime(source.index.durationUs)
    return try {
        var draft = template?.applyTo(source) ?: Draft(Timeline.of(listOf(source.whole())))
        var export = ExportChoices()
        val notes = mutableListOf<String>()
        preset?.applyTo(draft, source)?.let {
            draft = it.draft
            export = it.export
            notes += it.problems
        }
        added.intro?.let { draft = draft.insert(listOf(it.source.whole())) }
        added.outro?.let { draft = draft.append(listOf(it.source.whole())) }
        added.watermark?.let { draft = draft.watermarked(it, source) ?: throw EngineException("There is no room for the watermark.") }
        val name = nameFrom(wanted.pattern, video.name.substringBeforeLast('.'), index, of)
        val container = export.container ?: Container.defaultFor(source.info)
        export = export.copy(name = name, container = container, video = export.video ?: usual.video, look = if (container.storesLook) export.look else Look())
        val reencodes = preset?.reencodes ?: wanted.reencodes
        val project = Project.of(draft, source, export) { footage ->
            val of = listOfNotNull(video, added.intro, added.outro).first { it.source == footage }
            ProjectSource(of.uri.toString(), of.name, of.size, of.source.index.count)
        }
        // shortcut: the phone's decoder is not tried in a batch, only the software one, which reads everything. When batches are too slow.
        val job = QueuedJob("$name.${container.extension}", project.toJson(), if (reencodes) ExportMode.Reencode else ExportMode.Copy)
        val segments = draft.exportSegments
        if (!reencodes) draft.effectsProblem?.let { throw EngineException(it) }
        val edit = (job.work(draft, source) as ExportJob.Video).edit
        if (reencodes) {
            val problem = Exporter.encodeProblem(edit, container)
                ?: edit.video.fileSize?.let { Exporter.planSize(edit, container)?.problem(it) }
            if (problem != null) throw EngineException(problem)
        } else Exporter.joinProblem(segments, container) { footage -> listOfNotNull(video, added.intro, added.outro).first { it.source == footage }.name }
            ?.let { throw EngineException(it) }
        Exporter.planSound(edit, container)
        var detail = "$length, exported ${formatTime(edit.segments.lengthUs)}, as ${job.title}"
        if (!reencodes) {
            val moved = CopyPlan.of(segments)?.moves?.size ?: 0
            if (moved > 0) detail += if (moved == 1) ". 1 cut moves to a clean place." else ". $moved cuts move to clean places."
        }
        BatchItem(video.name, detail, notes.joinToString(" ").ifEmpty { null }, job)
    } catch (e: EngineException) {
        BatchItem(video.name, length, e.message, null)
    }
}
