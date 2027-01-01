// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import app.reelseam.addon.AddOnException
import app.reelseam.engine.Animation
import app.reelseam.engine.Container
import app.reelseam.engine.Edit
import app.reelseam.engine.EditStills
import app.reelseam.engine.EngineException
import app.reelseam.engine.ExportMode
import app.reelseam.engine.ExportReport
import app.reelseam.engine.Exporter
import app.reelseam.engine.Project
import app.reelseam.engine.SoundSource
import app.reelseam.engine.VideoSource
import app.reelseam.engine.LayerTrack
import app.reelseam.engine.LayersOver
import app.reelseam.engine.PhoneDecoderException
import app.reelseam.engine.OutputPicture
import app.reelseam.engine.Progress
import app.reelseam.engine.SIZE_TRIES
import app.reelseam.engine.Segment
import app.reelseam.engine.SoundContainer
import app.reelseam.engine.SourceFrame
import app.reelseam.engine.Timeline
import app.reelseam.engine.phoneDecoder
import app.reelseam.engine.phoneDecoderDifference
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Something to write to the phone's shared storage. */
sealed interface ExportJob {
    val title: String
    /** For the log, so without names. */
    val summary: String

    data class Video(val edit: Edit, val container: Container, val name: String) : ExportJob {
        override val title = "$name.${container.extension}"
        override val summary = "${edit.mode} of ${edit.segments.size} segments from ${edit.segments.distinctBy { it.source }.size} videos to $container" +
            if (edit.mode == ExportMode.Reencode) " with ${edit.video}" + (if (edit.phoneDecoder) ", decoded by the phone" else "") else ""
    }

    /** Only the audio track number [track] of the edit. */
    data class Audio(val edit: Edit, val track: Int, val container: SoundContainer, val name: String) : ExportJob {
        override val title = "$name.${container.extension}"
        override val summary = "sound of ${edit.segments.size} segments to $container"
    }

    /** One picture per frame, numbered from [first] on. */
    data class Pictures(
        val frames: List<SourceFrame>, val first: Int, val name: String, val format: PictureFormat = PictureFormat.Png,
    ) : ExportJob {
        override val title = if (frames.size == 1) "frame $first" else "frames $first–${first + frames.size - 1}"
        override val summary = "${frames.size} pictures as $format"
    }

    /** An image file that plays. */
    data class Moving(val segments: List<Segment>, val animation: Animation, val name: String, val output: OutputPicture? = null, val layers: LayersOver? = null) : ExportJob {
        override val title = "$name.${animation.type.extension}"
        override val summary = "${segments.size} segments as $animation"
    }

    /** [aspect] is the shape of its frames. */
    data class Sheet(
        val sheet: ContactSheet, val timeline: Timeline, val frames: IntRange, val aspect: Double, val format: PictureFormat, val name: String,
        val output: OutputPicture? = null, val layers: List<LayerTrack> = emptyList(),
    ) : ExportJob {
        override val title = "${name}_sheet.${format.extension}"
        override val summary = "$sheet as $format"
    }
}

enum class PictureFormat(val label: String, val extension: String, val mimeType: String) {
    Png("PNG", "png", "image/png"),
    Jpeg("JPEG", "jpg", "image/jpeg"),
}

sealed interface ExportState {
    data object Idle : ExportState
    /**
     * [attempt] counts from 1. More than one is needed only to meet the size of a file. [waiting] jobs follow. With [paused],
     * nothing runs for that reason, and the queue goes on by itself once it is over.
     */
    data class Running(
        val title: String, val progress: Float, val attempt: Int = 1, val waiting: Int = 0, val paused: String? = null,
        /** Whether it is a job of the queue, to which more can be added. */
        val queued: Boolean = false,
        /** What is done to [title]. */
        val doing: String = "Exporting",
    ) : ExportState
    /** [note] says anything the user should know about the result. [encoded] is the job of a video that can be compared with it. */
    data class Saved(val place: String, val note: String?, val uri: Uri, val mimeType: String, val encoded: QueuedJob? = null) : ExportState
    /** [software] is the job that can be done without the phone's decoder, if that was what failed. A job that [waits] has not failed. */
    data class Failed(val message: String, val software: Long? = null, val waits: Boolean = false, val isExport: Boolean = true) : ExportState {
        val text get() = if (waits || !isExport) message else "Export failed. $message"
    }
}

/** Such as "try 2 of 3, ", or nothing in the first one. */
val ExportState.Running.tryText: String get() = if (attempt > 1) "try $attempt of $SIZE_TRIES, " else ""

/** Why a job cannot run yet. [address] is the file that is missing. */
private class NeedsFile(message: String, val address: String) : Exception(message)
private class NeedsSpace(message: String) : Exception(message)

/** Why the job of the queue that runs is stopped. */
private enum class Stop { User, TimeLimit }

private const val TIME_OVER = "Android ended the time for work in the background."
private const val NOT_WRITTEN = "The list of exports could not be written. Is the storage full?"

/** Room that stays free beside an export or a collection. */
internal const val ALWAYS_FREE = 50_000_000L

/** In debuggable builds, a test can say in a file how much is free. */
internal fun toldFree(context: Context): Long? = File(context.filesDir, "free_bytes")
    .takeIf { context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 && it.exists() }?.readText()?.trim()?.toLongOrNull()

/** A file that an export has written and not yet shown to others. */
private class Written(val uri: Uri, val mimeType: String, val folder: String, val note: String?)

/**
 * Writes files to the phone's shared storage, independent of any screen. Video and sound exports wait in [queue], which
 * survives the end of the app; other exports run at once. [ExportService] keeps the app alive meanwhile.
 */
class ExportManager(private val context: Context, private val log: DiagnosticLog) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<ExportState>(ExportState.Idle)
    /** What the user is told: of the export that was asked for last, or else of the queue. */
    val state: StateFlow<ExportState> = _state.asStateFlow()
    private val _busy = MutableStateFlow<ExportState.Running?>(null)
    /** The progress of what runs, or null when nothing does. */
    val busy: StateFlow<ExportState.Running?> = _busy.asStateFlow()
    private val _lastSaved = MutableStateFlow<ExportState.Saved?>(null)

    /** The last file that was saved since the app started, also after its message is gone. */
    val lastSaved: StateFlow<ExportState.Saved?> = _lastSaved.asStateFlow()

    val queue = JobQueue(File(context.filesDir, "queue.json")) { log.error("The file of the queue", it) }
    private val grants = (context.applicationContext as App).grants
    private val outputs = MediaOutputs(context)
    private val decoders = PhoneDecoders(context)

    /** Whether the user can see results in the app, so that no notification is needed. */
    @Volatile var appVisible = false
        set(value) {
            if (field && !value) finishedUnseen = 0
            field = value
        }

    /** Jobs that ended since the app was last seen, and so used time that Android gives for work in the background. */
    @Volatile private var finishedUnseen = 0

    val guard = Guard(context) { (context.applicationContext as App).settings.settings.value.pauseWhenHot }

    /** Told after each step of a job of the queue. For tests, which may end the process here. */
    var onStep: (JobState) -> Unit = { dieIfAsked(context, it) }

    // The export that runs at once.
    @Volatile private var quick: Job? = null
    private var quickState: ExportState = ExportState.Idle
    /** Whether a time limit stopped it, and not the user, who needs no message. */
    @Volatile private var outOfTime = false

    // The queue. These change only while this is locked.
    private var queueState: ExportState = ExportState.Idle
    @Volatile private var working = false
    private var runningId = 0L
    private var current: Job? = null
    private var stop: Stop? = null
    /** Set at a time limit: nothing more starts until the app is seen or asked for an export again. */
    @Volatile private var halted = false
    /** What to say once the queue has stopped, if anything. */
    private var notice: ExportState.Failed? = null

    /** What encoders write down in the first of two passes, in a folder of its own for each export. */
    private val notes = File(context.cacheDir, "passes")

    /**
     * What the end of an earlier process left. First the queue sees to its files, then other hidden files are removed, which
     * Android would keep for a week. Nothing new is written before this is done.
     */
    private val cleanUp = scope.launch {
        notes.deleteRecursively()
        val failed = queue.jobs.value.count { it.state == JobState.Failed }
        val now = thisRun(context)
        queue.recover(outputs) { isStrike(it, now, exitReason(context, it)) }
        if (queue.jobs.value.count { it.state == JobState.Failed } > failed) setQueue(
            ExportState.Failed("The app stopped during an export more than once, so it is not tried again by itself."),
        )
        outputs.deletePending()
        releaseGrants()
    }

    val isRunning: Boolean get() = busy.value != null

    @Synchronized
    private fun update() {
        _state.value = quickState.takeUnless { it == ExportState.Idle } ?: queueState
        _busy.value = queueState as? ExportState.Running ?: quickState as? ExportState.Running ?: _busy.value.takeIf { working }
    }

    @Synchronized
    private fun setQuick(new: ExportState) {
        quickState = new
        update()
    }

    @Synchronized
    private fun setQueue(new: ExportState) {
        queueState = new
        update()
    }

    /** Runs an export now, apart from the queue. */
    fun start(work: ExportJob) {
        if (quickState is ExportState.Running) return
        outOfTime = false
        setQuick(ExportState.Running(work.title, 0f))
        log.add("Export: ${work.summary}")
        ExportService.start(context)
        quick = scope.launch {
            val created = mutableListOf<Uri>()
            var attempt = 1
            val progress = Progress { value ->
                setQuick(ExportState.Running(work.title, value.toFloat(), attempt))
                isActive
            }
            val result = try {
                cleanUp.join()
                when (work) {
                    is ExportJob.Video, is ExportJob.Audio -> {
                        val written = write(work, progress, { attempt = it }) { uri, _ -> created += uri }
                        ExportState.Saved("${written.folder}/${outputs.publish(written.uri, work.title)}", written.note, written.uri, written.mimeType)
                    }
                    is ExportJob.Pictures -> savePictures(work, created, progress)
                    is ExportJob.Moving -> saveImage(work.title, work.animation.type.mimeType, created) { work.animation.write(work.segments, it, progress, work.output, work.layers) }
                    is ExportJob.Sheet -> saveImage(work.title, work.format.mimeType, created) { saveSheet(work, it, progress) }
                }.also { log.add("Export finished"); _lastSaved.value = it }
            } catch (e: Exception) {
                // Nothing half-finished stays behind.
                created.forEach { outputs.delete(it.toString()) }
                log.error("Export stopped", e)
                when (e) {
                    is CancellationException -> if (outOfTime) ExportState.Failed("$TIME_OVER Open ReelSeam and export again.") else ExportState.Idle
                    is EngineException -> ExportState.Failed(e.message!!)
                    is IOException -> ExportState.Failed("The file could not be saved: ${e.message}")
                    else -> throw e
                }
            }
            tell(result, 0)
            setQuick(result)
        }
    }

    /**
     * Does other long [work] on [title] now, which is shown, kept alive and cancelled like an export. Returns null if it was cancelled or
     * failed, which the user is told, or if something else runs.
     */
    suspend fun <T : Any> alongside(doing: String, title: String, work: suspend (Progress) -> T): T? {
        if (quickState is ExportState.Running) return null
        outOfTime = false
        setQuick(ExportState.Running(title, 0f, doing = doing))
        ExportService.start(context)
        var result: T? = null
        val job = scope.launch {
            var end: ExportState = ExportState.Idle
            try {
                result = work { value ->
                    // The last of these can come from another thread after the end.
                    synchronized(this@ExportManager) {
                        if (isActive && quickState is ExportState.Running) setQuick(ExportState.Running(title, value.toFloat(), doing = doing))
                    }
                    isActive
                }
            } catch (e: CancellationException) {
                if (outOfTime) {
                    end = ExportState.Failed("$doing $title was stopped. $TIME_OVER Open ReelSeam and start it again.", isExport = false)
                    tell(end, 0)
                }
                throw e
            } catch (e: Exception) {
                log.error(doing, e)
                end = ExportState.Failed(if (e is EngineException || e is AddOnException) e.message!! else throw e, isExport = false)
                tell(end, 0)
            } finally {
                setQuick(end)
            }
        }
        quick = job
        try {
            job.join()
        } finally {
            job.cancel()
        }
        return result
    }

    /** Puts an export at the end of the queue and starts it if nothing is before it. */
    fun enqueue(job: QueuedJob): QueuedJob = enqueue(listOf(job)).single()

    /** All of [jobs] or, if the queue cannot be written, none. */
    fun enqueue(jobs: List<QueuedJob>): List<QueuedJob> {
        halted = false
        val added = queue.add(jobs)
        log.add("Queued: jobs ${added.map { it.id }}")
        if (quickState !is ExportState.Running) setQuick(ExportState.Idle)
        pump()
        return added
    }

    /** To be called when the app is seen. What waited goes on, which the user can see; Android never starts it by itself. */
    fun resume() {
        scope.launch {
            cleanUp.join()
            // There may be room now.
            writing { queue.jobs.value.filter { it.state == JobState.NeedsSpace }.forEach { queue.tryAgain(it.id) } }
            halted = false
            pump()
        }
    }

    /** Runs a [change] of the queue that the user or a start of the app wants. False if it cannot be written, which the user is told. */
    private fun writing(change: () -> Unit): Boolean = try {
        change()
        true
    } catch (e: IOException) {
        log.error("Writing the queue", e)
        val message = ExportState.Failed(NOT_WRITTEN, waits = true)
        // Where the progress of the queue does not replace it at once.
        if (quickState is ExportState.Running) setQueue(message) else setQuick(message)
        false
    }

    @Synchronized
    private fun pump() {
        if (working) return
        val next = queue.next(appVisible) ?: return
        try {
            ExportService.start(context)
        } catch (e: IllegalStateException) {
            // Android does not let an app that is not seen start this. The next start of the app goes on.
            log.error("Starting the export service", e)
            return
        }
        working = true
        queueState = ExportState.Running(next.title, 0f, waiting = waiting() - 1, queued = true)
        update()
        scope.launch {
            cleanUp.join()
            while (true) {
                guard.untilSafe({ halted || queue.next(appVisible) == null }) { why ->
                    setQueue(ExportState.Running(queue.next(appVisible)?.title.orEmpty(), 0f, waiting = waiting() - 1, paused = why, queued = true))
                }
                val id = take() ?: break
                coroutineScope {
                    val job = launch(start = CoroutineStart.LAZY) { execute(id) }
                    synchronized(this@ExportManager) {
                        current = job
                        if (stop != null) job.cancel()
                    }
                    job.start()
                }
                stopped(id)
                if (queue[id]?.state != JobState.Waiting) finishedUnseen++
                releaseGrants()
            }
        }
    }

    private fun waiting() = queue.jobs.value.count { it.state == JobState.Waiting }

    @Synchronized
    private fun take(): Long? {
        val job = queue.next(appVisible).takeUnless { halted }
        if (job == null) {
            working = false
            queueState = notice ?: queueState.takeUnless { it is ExportState.Running } ?: ExportState.Idle
            notice = null
            update()
            return null
        }
        runningId = job.id
        stop = null
        return job.id
    }

    /** What becomes of a job that was stopped on purpose, after its file is gone. */
    @Synchronized
    private fun stopped(id: Long) {
        current = null
        runningId = 0
        when (stop) {
            null -> return
            Stop.User -> queue.changeAnyway(id) { it.takeIf { job -> job.state == JobState.Done } }
            // Stopped for no fault of the job, which stays where it was.
            Stop.TimeLimit -> queue.changeAnyway(id) { if (it.state == JobState.Done) it else it.copy(state = JobState.Waiting, output = null, run = null) }
        }
        stop = null
        if (queueState is ExportState.Running) queueState = ExportState.Idle
        update()
    }

    private suspend fun CoroutineScope.execute(id: Long) {
        val job = queue[id] ?: return
        var attempt = 1
        val progress = Progress { value ->
            setQueue(ExportState.Running(job.title, value.toFloat(), attempt, waiting(), queued = true))
            isActive
        }
        setQueue(ExportState.Running(job.title, 0f, waiting = waiting(), queued = true))
        val opened = mutableListOf<AutoCloseable>()
        var writing = false
        val result = try {
            queue.change(id) { it.copy(state = JobState.Running, run = thisRun(context), note = null, output = null, missing = null) } ?: return
            val project = job.parsed
            val (videos, sounds) = openFiles(project, opened)
            val draft = project.toDraft(videos, sounds)
            val work = job.work(draft, videos[0])
            checkSpace(work, videos, project)
            log.add("Export: ${work.summary}")
            writing = true
            val written = write(work, progress, { attempt = it }) { uri, folder ->
                queue.change(id) { it.copy(output = uri.toString(), folder = folder) } ?: throw CancellationException()
                onStep(JobState.Running)
            }
            queue.change(id) { it.copy(state = JobState.Complete, note = written.note) }
            onStep(JobState.Complete)
            queue.finish(id, outputs, onStep)
            val done = queue[id]!!
            log.add("Export finished")
            if (done.state != JobState.Done) ExportState.Failed(done.note.orEmpty())
            else ExportState.Saved(
                "${done.folder}/${done.saved}", done.note, written.uri, written.mimeType,
                done.takeIf { work is ExportJob.Video && work.edit.mode == ExportMode.Reencode && !work.container.isRaw && work.edit.rate == null },
            ).also { _lastSaved.value = it }
        } catch (e: Exception) {
            log.error("Export stopped", e)
            val state = queue[id]?.state
            // A file that is complete already is not thrown away. The next start of the app shows it.
            if (state == JobState.Complete || state == JobState.Published) {
                ExportState.Failed("${job.title} is written, but could not be shown yet. It appears when the app is started again.", waits = true)
            } else {
                // Before the unfinished file is gone, which may be what filled it.
                val full = free() < ALWAYS_FREE
                // Nothing half-finished stays behind.
                queue[id]?.output?.let(outputs::delete)
                queue.changeAnyway(id) { it.copy(output = null) }
                if (e is CancellationException) return
                failed(id, job.title, e, full, writing)
            }
        } finally {
            opened.forEach { it.close() }
        }
        tell(result, id)
        setQueue(result)
    }

    /** [full] is whether the storage was, and [writing] whether the export had begun by then. */
    private fun failed(id: Long, title: String, e: Exception, full: Boolean, writing: Boolean): ExportState.Failed {
        fun keep(state: JobState, message: String, missing: String? = null) {
            queue.changeAnyway(id) { it.copy(state = state, note = message, missing = missing, run = null) }
        }
        return when {
            e is NeedsFile -> {
                keep(JobState.NeedsFile, e.message!!, e.address)
                ExportState.Failed("The export of $title waits: ${e.message}", waits = true)
            }
            writing && full && (e is EngineException || e is IOException) -> {
                val message = "The storage became full during the export. Make room, then try again."
                keep(JobState.Failed, message)
                ExportState.Failed(message)
            }
            e is NeedsSpace || full && (e is EngineException || e is IOException) -> {
                val message = (e as? NeedsSpace)?.message ?: "The storage is full."
                keep(JobState.NeedsSpace, message)
                ExportState.Failed("The export of $title waits: $message", waits = true)
            }
            e is PhoneDecoderException -> {
                val message = "${e.message} Nothing was saved. The app can decode the video in software instead."
                keep(JobState.Failed, message)
                ExportState.Failed(message, software = id)
            }
            e is EngineException || e is IOException || e is SecurityException || e is IllegalArgumentException -> {
                val message = when (e) {
                    is EngineException -> e.message!!
                    is IOException -> "The file could not be saved: ${e.message}"
                    is SecurityException -> "Android did not allow access to a file."
                    else -> "This export cannot be made any more: ${e.message}"
                }
                keep(JobState.Failed, message)
                ExportState.Failed(message)
            }
            // A crash, which counts against the job.
            else -> throw e
        }
    }

    private fun tell(result: ExportState, id: Long) {
        if (!appVisible) ExportService.tell(context, result, id)
    }

    /** Stops the export that was [shown] to the user, as two can run at once. A job of the queue is taken out of it. */
    fun cancel(shown: ExportState?) {
        if ((shown as? ExportState.Running)?.queued == true) remove(synchronized(this) { runningId }) else quick?.cancel()
    }

    /** Takes a job out of the queue, and stops it if it runs. Files that are finished stay. */
    @Synchronized
    fun remove(id: Long) {
        if (working && runningId == id) {
            stop = Stop.User
            current?.cancel()
        } else {
            val job = queue[id] ?: return
            if (job.state != JobState.Done) job.output?.let(outputs::delete)
            writing { queue.change(id) { null } }
            releaseGrants()
        }
    }

    /**
     * Android's time for work in the background is used up. The job that runs stays first in the queue, and nothing
     * starts until the app is seen. What runs apart from the queue ends, and says why.
     */
    fun timeLimit() {
        quick?.takeIf { it.isActive }?.let {
            outOfTime = true
            it.cancel()
        }
        val message = synchronized(this) {
            if (!working) return
            halted = true
            val job = queue[runningId]
            var alone = false
            if (job != null) {
                stop = Stop.TimeLimit
                // It had all the time to itself and still did not get done.
                alone = !appVisible && finishedUnseen == 0
                if (alone) queue.changeAnyway(job.id) { it.copy(needsForeground = true) }
                current?.cancel()
            }
            val left = queue.jobs.value.count { it.state == JobState.Waiting || it.state == JobState.Running }
            val text = "$TIME_OVER " + (if (left == 1) "1 export waits." else "$left exports wait.") +
                " Open ReelSeam to go on." + if (alone) " ${job!!.title} is too long for the background, so it runs only while the app is open." else ""
            ExportState.Failed(text, waits = true).also { notice = it }
        }
        guard.recheck()
        tell(message, 0)
    }

    fun tryAgain(id: Long) {
        if (!writing { queue.tryAgain(id) }) return
        halted = false
        pump()
    }

    fun tryInSoftware(id: Long) {
        if (!writing { queue.change(id) { it.copy(phoneDecoder = false) } }) return
        dismiss()
        tryAgain(id)
    }

    /**
     * Uses [address] in place of the file that job [id] misses, for every job that misses the same one. Returns why that
     * is not the file, or null.
     */
    suspend fun relink(id: Long, address: Uri): String? {
        val file = permissionOf(address.toString())
        val lasting = grants.hold(file)
        return try {
            relink(id, address, lasting)
        } finally {
            grants.letGo(file)
        }
    }

    private suspend fun relink(id: Long, address: Uri, lasting: Boolean): String? {
        val missing = queue[id]?.missing ?: return null
        val project = queue[id]!!.parsed
        val video = project.sources.find { it.uri == missing }
        val sound = project.sounds.find { it.uri == missing }
        val loader = VideoLoader(context, claims = false)
        val name = try {
            if (video != null) loader.load(address, {}) { it.source.close() }.let { found ->
                if (found.source.index.count != video.frames || found.size != video.size) return "${found.name} is not the same video."
                found.name
            } else loader.loadSound(address, {}) { it.source.close() }.let { found ->
                if (found.source.durationUs != sound!!.durationUs || found.size != sound.size) return "${found.name} is not the same audio file."
                found.name
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error("Choosing a file for a job", e)
            return explain(e)
        }
        if (!writing { useInstead(missing, address.toString(), name) }) return null
        releaseGrants()
        pump()
        return "Android lets this app read $name only for now, so it may have to be chosen again after the app was closed.".takeUnless { lasting }
    }

    /** Puts [address] into every job that waits for the file [missing], and lets these go on. */
    private fun useInstead(missing: String, address: String, name: String) {
        for (job in queue.jobs.value.filter { it.state == JobState.NeedsFile && it.missing == missing }) {
            val old = job.parsed
            val new = old.copy(
                sources = old.sources.map { if (it.uri == missing) it.copy(uri = address, name = name) else it },
                sounds = old.sounds.map { if (it.uri == missing) it.copy(uri = address, name = name) else it },
            )
            queue.change(job.id) { it.copy(project = new.toJson()) }
            queue.tryAgain(job.id)
        }
    }

    fun releaseGrants() = grants.release {
        queue.jobs.value.filter { it.state != JobState.Done }.flatMap { job ->
            runCatching { job.parsed.run { sources.map { it.uri } + sounds.map { it.uri } } }.getOrDefault(emptyList()).map(::permissionOf)
        }.toSet()
    }

    /** Closes a file once no export can need it any more. */
    fun closeWhenIdle(source: AutoCloseable) {
        quick?.invokeOnCompletion { source.close() } ?: source.close()
    }

    /** Puts away the message about an export that is over. */
    @Synchronized
    fun dismiss() {
        if (quickState != ExportState.Idle) {
            if (quickState !is ExportState.Running) quickState = ExportState.Idle
        } else if (queueState !is ExportState.Running) queueState = ExportState.Idle
        update()
    }

    private suspend fun openFiles(project: Project, opened: MutableList<AutoCloseable>): Pair<List<VideoSource>, List<SoundSource>> {
        val loader = VideoLoader(context, claims = false)
        suspend fun <T : AutoCloseable> open(address: String, name: String, load: suspend (Uri, (Opened<T>) -> Unit) -> Opened<T>, same: (Opened<T>) -> Boolean): T {
            val found = try {
                load(Uri.parse(address)) { opened += it.source }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Opening a file of a job", e)
                throw NeedsFile("$name could not be opened. ${explain(e)}", address)
            }
            if (!same(found)) throw NeedsFile("$name has changed since the export was added.", address)
            return found.source
        }
        val videos = project.sources.map { wanted ->
            open(wanted.uri, wanted.name, { uri, keep -> loader.load(uri, {}, keep) }) { it.source.index.count == wanted.frames && it.size == wanted.size }
        }
        val sounds = project.sounds.map { wanted ->
            open(wanted.uri, wanted.name, { uri, keep -> loader.loadSound(uri, {}, keep) }) { it.source.durationUs == wanted.durationUs && it.size == wanted.size }
        }
        return videos to sounds
    }

    private fun free(): Long = toldFree(context) ?: (context.getExternalFilesDir(null) ?: context.filesDir).usableSpace

    /**
     * A guess, on the large side, of what the file will need. An export that runs out all the same fails, and only the user
     * starts it again: by itself it would begin from zero at each start of the app.
     */
    private fun checkSpace(work: ExportJob, videos: List<VideoSource>, project: Project) {
        val sizes = videos.indices.associate { videos[it] to project.sources[it].size }
        fun share(segments: List<Segment>) = segments.sumOf { s ->
            val source = s.source as VideoSource
            (sizes.getValue(source) * (s.durationUs.toDouble() / source.index.durationUs.coerceAtLeast(1))).toLong()
        }
        val bytes = when (work) {
            is ExportJob.Video -> work.edit.run {
                val seconds = durationUs / 1e6
                when {
                    mode == ExportMode.Copy -> share(segments)
                    video.fileSize != null -> video.fileSize!!
                    video.kbps != null -> (video.kbps!! * 125 * seconds).toLong()
                    else -> share(segments) * 5 / 4
                }
            }
            // Uncompressed, which is the most that sound takes.
            is ExportJob.Audio -> work.edit.durationUs / 1_000_000 * 200_000
            else -> 0
        }
        val need = bytes + ALWAYS_FREE
        if (free() < need) throw NeedsSpace("There is not enough room: about ${megabytes(need)} are needed.")
    }

    /** Makes sure that the phone's decoder shows the same as software before the whole video depends on it. */
    private fun checkDecoder(edit: Edit, progress: Progress) {
        for ((source, parts) in edit.segments.groupBy { it.source }) {
            val decoder = phoneDecoder(source.info)
            log.add("Decoding ${source.info.run { "$codec $width×$height, $bitDepth-bit" }} with ${decoder.name}")
            val difference = phoneDecoderDifference(parts) { progress.onProgress(0.0) } ?: continue
            decoders.distrust(decoder)
            throw PhoneDecoderException(difference)
        }
    }

    /** Writes a video or sound file that stays hidden. [created] is told of it before anything is in it. */
    private fun write(work: ExportJob, progress: Progress, onTry: (Int) -> Unit, created: (Uri, String) -> Unit): Written {
        val type: String
        val collection: Uri
        val folder: String
        when (work) {
            is ExportJob.Video -> {
                if (work.edit.phoneDecoder) checkDecoder(work.edit, progress)
                type = work.container.mimeType
                // Android does not take a raw stream for a video.
                collection = if (work.container.isRaw) MediaStore.Downloads.getContentUri(VOLUME) else MediaStore.Video.Media.getContentUri(VOLUME)
                folder = if (work.container.isRaw) RAW_FOLDER else VIDEO_FOLDER
            }
            is ExportJob.Audio -> {
                type = work.container.mimeType
                collection = MediaStore.Audio.Media.getContentUri(VOLUME)
                folder = AUDIO_FOLDER
            }
            else -> error("not a video or sound")
        }
        val uri = outputs.create(collection, folder, work.title, type)
        created(uri, folder)
        val passes = File(notes, System.nanoTime().toString())
        val report = try {
            if (!passes.mkdirs()) throw IOException("There is no room for temporary files.")
            openNew(uri).use {
                val report = if (work is ExportJob.Video) {
                    Exporter.export(work.edit, work.container, it, progress, passes) { n ->
                        log.add("The file got too large. Try $n")
                        onTry(n)
                    }
                } else (work as ExportJob.Audio).run { Exporter.exportSound(edit, track, it, progress) }
                // On the storage before it counts as complete.
                it.fileDescriptor.sync()
                report
            }
        } finally {
            passes.deleteRecursively()
        }
        return Written(uri, type, folder, report.note())
    }

    private fun ExportReport.note(): String? = buildList {
        for ((i, level) in measured) add(
            "Track ${i + 1} had changed and was measured again: " +
                (level.measured?.db?.let { "its peak was ${decibels(it)}, so it got ${decibels(level.gainDb)}." } ?: "it is silent and was left alone."),
        )
        // Less than this, nobody hears.
        if (turnedDownDb >= 0.1) add("The mixed sound was turned down by up to ${decibels(turnedDownDb)}, so that it does not clip.")
        if (clipped > 0) add("$clipped audio samples were too loud and were cut off (clipping). Lower the volume to avoid distortion.")
    }.joinToString("\n").ifEmpty { null }

    private fun savePictures(work: ExportJob.Pictures, created: MutableList<Uri>, progress: Progress): ExportState.Saved {
        val count = work.frames.size
        EditStills().use { stills ->
            for ((done, frame) in work.frames.withIndex()) {
                if (!progress.onProgress(done.toDouble() / count)) throw CancellationException()
                val uri = outputs.create(MediaStore.Images.Media.getContentUri(VOLUME), PICTURE_FOLDER, pictureName(work, done), work.format.mimeType)
                created += uri
                openNew(uri).use {
                    if (work.format == PictureFormat.Png) stills.savePng(frame, it) else stills.saveJpeg(frame, it)
                }
            }
        }
        val names = created.mapIndexed { i, uri -> outputs.publish(uri, pictureName(work, i)) }
        val note = "HDR picture: it may look flat in apps that ignore its color information."
            .takeIf { work.frames.any { it.finish?.output?.isHdr ?: it.source.info.isHdr } && work.format == PictureFormat.Png }
        val place = if (count == 1) "$PICTURE_FOLDER/${names[0]}" else "$PICTURE_FOLDER ($count pictures)"
        return ExportState.Saved(place, note, created[0], work.format.mimeType)
    }

    private fun openNew(uri: Uri): ParcelFileDescriptor =
        context.contentResolver.openFileDescriptor(uri, "rw") ?: throw IOException("Android gave no access to the new file.")

    private fun saveImage(title: String, type: String, created: MutableList<Uri>, write: (ParcelFileDescriptor) -> Unit): ExportState.Saved {
        val uri = outputs.create(MediaStore.Images.Media.getContentUri(VOLUME), PICTURE_FOLDER, title, type)
        created += uri
        openNew(uri).use(write)
        return ExportState.Saved("$PICTURE_FOLDER/${outputs.publish(uri, title)}", null, uri, type)
    }

    private fun saveSheet(work: ExportJob.Sheet, file: ParcelFileDescriptor, progress: Progress) {
        val picture = work.sheet.draw(work.timeline, work.frames, work.aspect, progress, work.output, work.layers)
        val type = if (work.format == PictureFormat.Png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        val saved = ParcelFileDescriptor.AutoCloseOutputStream(file.dup()).use { picture.compress(type, 92, it) }
        picture.recycle()
        if (!saved) throw EngineException("The picture could not be saved.")
    }

    private fun pictureName(work: ExportJob.Pictures, number: Int) =
        "%s_frame%06d.%s".format(Locale.ROOT, work.name, work.first + number, work.format.extension)

    private companion object {
        const val VOLUME = MediaStore.VOLUME_EXTERNAL_PRIMARY
        val VIDEO_FOLDER = Environment.DIRECTORY_MOVIES + "/ReelSeam"
        val AUDIO_FOLDER = Environment.DIRECTORY_MUSIC + "/ReelSeam"
        val PICTURE_FOLDER = Environment.DIRECTORY_PICTURES + "/ReelSeam"
        val RAW_FOLDER = Environment.DIRECTORY_DOWNLOADS + "/ReelSeam"
    }
}

/** The app's files in Android's shared storage. */
class MediaOutputs(private val context: Context) : Outputs {
    private val resolver get() = context.contentResolver

    override fun state(uri: String): Outputs.State {
        val columns = arrayOf(MediaStore.MediaColumns.IS_PENDING)
        val rows = if (Build.VERSION.SDK_INT >= 30) {
            resolver.query(Uri.parse(uri), columns, Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE) }, null)
        } else {
            @Suppress("DEPRECATION")
            resolver.query(MediaStore.setIncludePending(Uri.parse(uri)), columns, null, null, null)
        }
        return rows?.use {
            if (!it.moveToFirst()) Outputs.State.Missing else if (it.getInt(0) == 1) Outputs.State.Pending else Outputs.State.Visible
        } ?: Outputs.State.Missing
    }

    /**
     * Runs [use] with the name. Android numbers files of the same name, but refuses after some 30 of them;
     * then the time makes the name a new one.
     */
    private fun <T> withFreeName(name: String, use: (String) -> T): T = try {
        use(name)
    } catch (_: IllegalStateException) {
        val now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS", Locale.ROOT))
        use("${name.substringBeforeLast('.')}_$now.${name.substringAfterLast('.')}")
    }

    /** Creates a file other apps cannot see until [publish]. */
    fun create(collection: Uri, folder: String, name: String, mimeType: String): Uri = withFreeName(name) { free ->
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, free)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        resolver.insert(collection, values) ?: throw IOException("Android refused to create $name")
    }

    /** Makes the file visible and returns the name Android gave it. */
    override fun publish(uri: String, name: String): String? = publish(Uri.parse(uri), name)

    fun publish(uri: Uri, name: String): String {
        withFreeName(name) { free ->
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
                if (free != name) put(MediaStore.MediaColumns.DISPLAY_NAME, free)
            }
            resolver.update(uri, values, null, null)
        }
        return resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: name
    }

    override fun delete(uri: String) {
        try {
            resolver.delete(Uri.parse(uri), null, null)
        } catch (_: RuntimeException) {
            // It is no longer this app's file, its storage is gone, or Android's list of files has a problem. Nothing else can be done about it here.
        }
    }

    /** Files left hidden when Android killed the app. To be called only when nothing is being written. */
    fun deletePending() {
        // Android 10 would ignore the filter and list finished files too, which must never be deleted here.
        if (Build.VERSION.SDK_INT < 30) return
        val pending = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_ONLY)
            // With access to all videos, Android also lists what other apps are writing right now.
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns.IS_PENDING} = 1 AND ${MediaStore.MediaColumns.OWNER_PACKAGE_NAME} = ?")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(context.packageName))
        }
        val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
        for (collection in listOf(
            MediaStore.Video.Media.getContentUri(volume), MediaStore.Images.Media.getContentUri(volume), MediaStore.Audio.Media.getContentUri(volume),
            MediaStore.Downloads.getContentUri(volume),
        )) {
            val ids = resolver.query(collection, arrayOf(MediaStore.MediaColumns._ID), pending, null)
                ?.use { rows -> buildList { while (rows.moveToNext()) add(rows.getLong(0)) } }.orEmpty()
            ids.forEach { resolver.delete(ContentUris.withAppendedId(collection, it), null, null) }
        }
    }
}
