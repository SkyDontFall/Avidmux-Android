// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import app.avidmuxport.engine.Animation
import app.avidmuxport.engine.Container
import app.avidmuxport.engine.Edit
import app.avidmuxport.engine.EngineException
import app.avidmuxport.engine.ExportMode
import app.avidmuxport.engine.ExportReport
import app.avidmuxport.engine.Exporter
import app.avidmuxport.engine.Footage
import app.avidmuxport.engine.PhoneDecoderException
import app.avidmuxport.engine.OutputPicture
import app.avidmuxport.engine.Progress
import app.avidmuxport.engine.SIZE_TRIES
import app.avidmuxport.engine.Segment
import app.avidmuxport.engine.SoundContainer
import app.avidmuxport.engine.SourceFrame
import app.avidmuxport.engine.StillDecoder
import app.avidmuxport.engine.Timeline
import app.avidmuxport.engine.VideoSource
import app.avidmuxport.engine.phoneDecoder
import app.avidmuxport.engine.phoneDecoderDifference
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
    data class Moving(val segments: List<Segment>, val animation: Animation, val name: String, val output: OutputPicture? = null) : ExportJob {
        override val title = "$name.${animation.type.extension}"
        override val summary = "${segments.size} segments as $animation"
    }

    /** [aspect] is the shape of its frames. */
    data class Sheet(
        val sheet: ContactSheet, val timeline: Timeline, val frames: IntRange, val aspect: Double, val format: PictureFormat, val name: String,
        val output: OutputPicture? = null,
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
    /** [attempt] counts from 1. More than one is needed only to meet the size of a file. */
    data class Running(val title: String, val progress: Float, val attempt: Int = 1) : ExportState
    /** [note] says anything the user should know about the result. [encoded] is what a video was made from that can be compared with it. */
    data class Saved(val place: String, val note: String?, val uri: Uri, val mimeType: String, val encoded: ExportJob.Video? = null) : ExportState
    /** [software] is the same export without the phone's decoder, if that was what failed. */
    data class Failed(val message: String, val software: ExportJob.Video? = null) : ExportState
}

/** Such as "try 2 of 3, ", or nothing in the first one. */
val ExportState.Running.tryText: String get() = if (attempt > 1) "try $attempt of $SIZE_TRIES, " else ""

/** Runs one export at a time, independent of any screen. [ExportService] keeps the app alive meanwhile. */
class ExportManager(private val context: Context, private val log: DiagnosticLog) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<ExportState>(ExportState.Idle)
    val state: StateFlow<ExportState> = _state.asStateFlow()
    private val _lastSaved = MutableStateFlow<ExportState.Saved?>(null)

    /** The last file that was saved since the app started, also after its message is gone. */
    val lastSaved: StateFlow<ExportState.Saved?> = _lastSaved.asStateFlow()
    @Volatile private var job: Job? = null

    private val decoders = PhoneDecoders(context)

    /** Whether the user can see results in the app, so that no notification is needed. */
    var appVisible = false

    /** Why the export was stopped, when it was not the user. */
    @Volatile private var stopReason: String? = null

    /** What encoders write down in the first of two passes, in a folder of its own for each export. */
    private val notes = File(context.cacheDir, "passes")

    /** Files left hidden when Android killed the app during an export. They would take up space for a week. */
    private val cleanUp = scope.launch {
        notes.deleteRecursively()
        // Android 10 would ignore the filter and list finished files too, which must never be deleted here.
        if (Build.VERSION.SDK_INT < 30) return@launch
        val pending = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_ONLY)
            // With access to all videos, Android also lists what other apps are writing right now.
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns.IS_PENDING} = 1 AND ${MediaStore.MediaColumns.OWNER_PACKAGE_NAME} = ?")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(context.packageName))
        }
        for (collection in listOf(
            MediaStore.Video.Media.getContentUri(VOLUME), MediaStore.Images.Media.getContentUri(VOLUME), MediaStore.Audio.Media.getContentUri(VOLUME),
            MediaStore.Downloads.getContentUri(VOLUME),
        )) {
            val ids = context.contentResolver.query(collection, arrayOf(MediaStore.MediaColumns._ID), pending, null)
                ?.use { rows -> buildList { while (rows.moveToNext()) add(rows.getLong(0)) } }.orEmpty()
            ids.forEach { context.contentResolver.delete(ContentUris.withAppendedId(collection, it), null, null) }
        }
    }

    val isRunning: Boolean get() = state.value is ExportState.Running

    fun start(work: ExportJob) {
        if (isRunning) return
        _state.value = ExportState.Running(work.title, 0f)
        stopReason = null
        log.add("Export: ${work.summary}")
        ExportService.start(context)
        job = scope.launch {
            val created = mutableListOf<Uri>()
            var attempt = 1
            val progress = Progress { value ->
                _state.value = ExportState.Running(work.title, value.toFloat(), attempt)
                isActive
            }
            _state.value = try {
                cleanUp.join()
                when (work) {
                    is ExportJob.Video -> saveVideo(work, created, progress) {
                        log.add("The file got too large. Try $it")
                        attempt = it
                    }
                    is ExportJob.Audio -> saveAudio(work, created, progress)
                    is ExportJob.Pictures -> savePictures(work, created, progress)
                    is ExportJob.Moving -> saveImage(work.title, work.animation.type.mimeType, created) { work.animation.write(work.segments, it, progress, work.output) }
                    is ExportJob.Sheet -> saveImage(work.title, work.format.mimeType, created) { saveSheet(work, it, progress) }
                }.also { log.add("Export finished"); _lastSaved.value = it }
            } catch (e: Exception) {
                // Nothing half-finished stays behind.
                created.forEach { context.contentResolver.delete(it, null, null) }
                log.error("Export stopped", e)
                when (e) {
                    is CancellationException -> stopReason?.let(ExportState::Failed) ?: ExportState.Idle
                    is PhoneDecoderException -> ExportState.Failed(
                        "${e.message} Nothing was saved. The app can decode the video in software instead.",
                        (work as? ExportJob.Video)?.run { copy(edit = edit.copy(phoneDecoder = false)) },
                    )
                    is EngineException -> ExportState.Failed(e.message!!)
                    is IOException -> ExportState.Failed("The file could not be saved: ${e.message}")
                    else -> throw e
                }
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    fun fail(reason: String) {
        stopReason = reason
        cancel()
    }

    /** Closes a file once no export can need it any more. */
    fun closeWhenIdle(source: AutoCloseable) {
        job?.invokeOnCompletion { source.close() } ?: source.close()
    }

    fun dismiss() {
        if (!isRunning) _state.value = ExportState.Idle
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

    private fun saveVideo(work: ExportJob.Video, created: MutableList<Uri>, progress: Progress, onTry: (Int) -> Unit): ExportState.Saved {
        if (work.edit.phoneDecoder) checkDecoder(work.edit, progress)
        val type = work.container.mimeType
        // Android does not take a raw stream for a video.
        val (collection, folder) = if (work.container.isRaw) MediaStore.Downloads.getContentUri(VOLUME) to RAW_FOLDER
        else MediaStore.Video.Media.getContentUri(VOLUME) to VIDEO_FOLDER
        val uri = create(collection, folder, work.title, type)
        created += uri
        val passes = File(notes, System.nanoTime().toString())
        val report = try {
            if (!passes.mkdirs()) throw IOException("There is no room for temporary files.")
            context.contentResolver.openFileDescriptor(uri, "rw")!!.use { Exporter.export(work.edit, work.container, it, progress, passes, onTry) }
        } finally {
            passes.deleteRecursively()
        }
        // This app does not open raw streams.
        val encoded = work.takeIf { it.edit.mode == ExportMode.Reencode && !it.container.isRaw && it.edit.rate == null }
        return ExportState.Saved("$folder/${publish(uri, work.title) ?: work.title}", report.note(), uri, type, encoded)
    }

    private fun saveAudio(work: ExportJob.Audio, created: MutableList<Uri>, progress: Progress): ExportState.Saved {
        val type = work.container.mimeType
        val uri = create(MediaStore.Audio.Media.getContentUri(VOLUME), AUDIO_FOLDER, work.title, type)
        created += uri
        val report = context.contentResolver.openFileDescriptor(uri, "rw")!!.use {
            Exporter.exportSound(work.edit, work.track, it, progress)
        }
        return ExportState.Saved("$AUDIO_FOLDER/${publish(uri, work.title) ?: work.title}", report.note(), uri, type)
    }

    private fun ExportReport.note(): String? = buildList {
        for ((i, level) in measured) add(
            "Track ${i + 1} had changed and was measured again: " +
                (level.measured?.db?.let { "its peak was ${decibels(it)}, so it got ${decibels(level.gainDb)}." } ?: "it is silent and was left alone."),
        )
        if (clipped > 0) add("$clipped audio samples were too loud and were cut off (clipping). Lower the volume to avoid distortion.")
    }.joinToString("\n").ifEmpty { null }

    private fun savePictures(work: ExportJob.Pictures, created: MutableList<Uri>, progress: Progress): ExportState.Saved {
        val count = work.frames.size
        var decoder: StillDecoder? = null
        var source: Footage? = null
        try {
            for ((done, frame) in work.frames.withIndex()) {
                if (frame.source != source) {
                    decoder?.close()
                    decoder = null
                    source = frame.source
                    decoder = StillDecoder(frame.source as VideoSource)
                }
                if (!progress.onProgress(done.toDouble() / count)) throw CancellationException()
                val uri = create(MediaStore.Images.Media.getContentUri(VOLUME), PICTURE_FOLDER, pictureName(work, done), work.format.mimeType)
                created += uri
                context.contentResolver.openFileDescriptor(uri, "rw")!!.use {
                    if (work.format == PictureFormat.Png) decoder!!.savePng(frame.frame, it, frame.finish) else decoder!!.saveJpeg(frame.frame, it, frame.finish)
                }
            }
        } finally {
            decoder?.close()
        }
        val names = created.mapIndexed { i, uri -> publish(uri, pictureName(work, i)) }
        val note = "HDR picture: it may look flat in apps that ignore its color information."
            .takeIf { work.frames.any { it.finish?.output?.isHdr ?: it.source.info.isHdr } && work.format == PictureFormat.Png }
        val place = if (count == 1) "$PICTURE_FOLDER/${names[0]}" else "$PICTURE_FOLDER ($count pictures)"
        return ExportState.Saved(place, note, created[0], work.format.mimeType)
    }

    private fun saveImage(title: String, type: String, created: MutableList<Uri>, write: (ParcelFileDescriptor) -> Unit): ExportState.Saved {
        val uri = create(MediaStore.Images.Media.getContentUri(VOLUME), PICTURE_FOLDER, title, type)
        created += uri
        context.contentResolver.openFileDescriptor(uri, "rw")!!.use(write)
        return ExportState.Saved("$PICTURE_FOLDER/${publish(uri, title) ?: title}", null, uri, type)
    }

    private fun saveSheet(work: ExportJob.Sheet, file: ParcelFileDescriptor, progress: Progress) {
        val picture = work.sheet.draw(work.timeline, work.frames, work.aspect, progress, work.output)
        val type = if (work.format == PictureFormat.Png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        val saved = ParcelFileDescriptor.AutoCloseOutputStream(file.dup()).use { picture.compress(type, 92, it) }
        picture.recycle()
        if (!saved) throw EngineException("The picture could not be saved.")
    }

    private fun pictureName(work: ExportJob.Pictures, number: Int) =
        "%s_frame%06d.%s".format(Locale.ROOT, work.name, work.first + number, work.format.extension)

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
    private fun create(collection: Uri, folder: String, name: String, mimeType: String): Uri = withFreeName(name) { free ->
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, free)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        context.contentResolver.insert(collection, values)
            ?: throw IOException("Android refused to create $name")
    }

    /** Makes the file visible and returns the name Android gave it. */
    private fun publish(uri: Uri, name: String): String? {
        withFreeName(name) { free ->
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
                if (free != name) put(MediaStore.MediaColumns.DISPLAY_NAME, free)
            }
            context.contentResolver.update(uri, values, null, null)
        }
        return context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }

    private companion object {
        const val VOLUME = MediaStore.VOLUME_EXTERNAL_PRIMARY
        val VIDEO_FOLDER = Environment.DIRECTORY_MOVIES + "/AvidmuxPort"
        val AUDIO_FOLDER = Environment.DIRECTORY_MUSIC + "/AvidmuxPort"
        val PICTURE_FOLDER = Environment.DIRECTORY_PICTURES + "/AvidmuxPort"
        val RAW_FOLDER = Environment.DIRECTORY_DOWNLOADS + "/AvidmuxPort"
    }
}
