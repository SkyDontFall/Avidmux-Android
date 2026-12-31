// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import app.reelseam.engine.ANALYSIS_RATE
import app.reelseam.engine.Beats
import app.reelseam.engine.findBeats
import app.reelseam.engine.lineUp
import app.reelseam.engine.Progress
import java.io.File
import kotlin.math.roundToLong
import app.reelseam.engine.SoundFrom
import android.app.Application
import android.content.Context
import app.reelseam.engine.LayerTrack
import app.reelseam.engine.LayerPicture
import app.reelseam.engine.LayerContent
import app.reelseam.engine.Layer
import android.graphics.Bitmap
import android.content.Intent
import android.provider.DocumentsContract
import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import app.reelseam.engine.seenSize
import app.reelseam.engine.Zoom
import app.reelseam.engine.Transition
import app.reelseam.engine.AddedSound
import app.reelseam.engine.Burn
import app.reelseam.engine.Container
import app.reelseam.engine.CurvePoint
import app.reelseam.engine.Draft
import app.reelseam.engine.Edit
import app.reelseam.engine.EffectFile
import app.reelseam.engine.Effects
import app.reelseam.engine.Overlay
import app.reelseam.engine.EngineException
import app.reelseam.engine.ExportChoices
import app.reelseam.engine.ExportMode
import app.reelseam.engine.Exporter
import app.reelseam.engine.Footage
import app.reelseam.engine.FrameRate
import app.reelseam.engine.History
import app.reelseam.engine.Languages
import app.reelseam.engine.Level
import app.reelseam.engine.Look
import app.reelseam.engine.Motion
import app.reelseam.engine.Markers
import app.reelseam.engine.NamedMarker
import app.reelseam.engine.PictureSize
import app.reelseam.engine.Preset
import app.reelseam.engine.Template
import app.reelseam.engine.Project
import app.reelseam.engine.ProjectSound
import app.reelseam.engine.ProjectSource
import app.reelseam.engine.Segment
import app.reelseam.engine.SoundContainer
import app.reelseam.engine.SoundSource
import app.reelseam.engine.SoundTrack
import app.reelseam.engine.OutputPicture
import app.reelseam.engine.withoutHdr
import app.reelseam.engine.SourceFrame
import app.reelseam.engine.Steadying
import app.reelseam.engine.SubtitleFile
import app.reelseam.engine.SubtitleTrack
import app.reelseam.engine.SubtitlesFrom
import app.reelseam.engine.Timeline
import app.reelseam.engine.captionsFor
import app.reelseam.engine.drawing
import app.reelseam.engine.draws
import app.reelseam.engine.lengthUs
import app.reelseam.engine.srt
import app.reelseam.engine.toSrt
import app.reelseam.engine.VideoSource
import app.reelseam.engine.withEffectsOf
import app.reelseam.engine.ZoomPart
import app.reelseam.engine.changed
import app.reelseam.engine.chapterMarkers
import app.reelseam.engine.findBlack
import app.reelseam.engine.findBorders
import app.reelseam.engine.examineShake
import app.reelseam.engine.speech
import app.reelseam.engine.follow
import app.reelseam.engine.findScenes
import app.reelseam.engine.Scenes
import app.reelseam.engine.seen
import app.reelseam.engine.videos
import app.reelseam.engine.whole
import app.reelseam.engine.withAdded
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import java.io.InputStream
import java.util.concurrent.CancellationException
import kotlin.math.roundToInt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class EditorState(
    /** Null until a video is open. */
    val history: History? = null,
    /** The edit as it began, for "reset". */
    val origin: Draft? = null,
    /** The edit as it was opened or last saved. */
    val saved: Draft? = null,
    /** Every open video that the edit, its undo steps or the clipboard use. */
    val videos: Map<Footage, OpenVideo> = emptyMap(),
    /** Every open added audio file that the edit or its undo steps use. */
    val sounds: Map<AddedSound, OpenSound> = emptyMap(),
    /** The number of the audio track that playing lets the user hear. */
    val heard: Int = 0,
    /** Whether a finger on the waveform changes the volume curve of that track. */
    val curving: Boolean = false,
    val clipboard: List<Segment> = emptyList(),
    /** 0..1 while looking for a black frame or black borders, else null. */
    val searching: Float? = null,
    val searchingFor: String = "",
    /** The scene changes that were found, until the user has said what to do with them. */
    val scenes: Scenes? = null,
    /** The silent parts that were found, until the user has said what to do with them. */
    val silences: Silences? = null,
    /** What the user sets on the picture now, if anything. */
    val adjusting: Adjusting? = null,
    /** 0..1 while looking for the highest peak of an audio track, else null. */
    val measuring: Float? = null,
    /** 0..1 while files are being read, else null. */
    val opening: Float? = null,
    val picture: Bitmap? = null,
    /** What [picture] shows; it trails the current frame while decoding. */
    val pictureFrame: SourceFrame? = null,
    /** Why there is no [picture] of [pictureFrame], or null. */
    val pictureProblem: String? = null,
    /** Whether the panel of the layers is open, which shows guides and the frame of [layer] on the picture. */
    val arranging: Boolean = false,
    /** Whether the timeline shows the movement points of [layer] to change them. */
    val pointing: Boolean = false,
    /** Whether the microphone is recording while the edit plays. */
    val recording: Boolean = false,
    /** The chosen layer. It may be gone after undo. */
    val layer: Layer? = null,
    /** How the screen was last split, while its borders can be moved. */
    val split: Split? = null,
    val playing: Boolean = false,
    /** Videos this phone cannot play. */
    val unplayable: Set<Footage> = emptySet(),
    /** Why playing is silent although the edit has sound, or null. */
    val soundProblem: String? = null,
    /** What the phone was not able to play of this edit, as [EditPictures] calls it. */
    val notPlayed: Set<String> = emptySet(),
    /** Something that did not work, or that the user has to know. */
    val message: String? = null,
    /** Something that worked and needs no answer. */
    val done: String? = null,
    val export: ExportChoices = ExportChoices(),
    /** Where the edit is saved as a project, if it is. */
    val projectFile: ProjectFile? = null,
    /** The edit from before the app was stopped, which the user has neither continued nor discarded yet. */
    val lastSession: Session? = null,
    val recents: List<Recent> = emptyList(),
    /** A file of the project being opened that the user has to locate. */
    val missing: MissingVideo? = null,
    /** A subtitle file that the user has to help with. */
    val unreadSubtitles: UnreadSubtitles? = null,
    /** Videos waiting for the user to say whether they may replace the current edit. */
    val received: List<Uri> = emptyList(),
    /** An export beside its original, while the user looks at that. */
    val comparison: Comparison? = null,
    /** Whether the still picture shows the current frame without its effects, for a comparison (G1). */
    val showsBefore: Boolean = false,
    /** Whether the list of exports is open. */
    val showsQueue: Boolean = false,
    /** Whether the sheet for templates and batches is open. */
    val showsBatch: Boolean = false,
) {
    /** All that this was made from must still be open. */
    fun canCompare(saved: ExportState.Saved?): Boolean = saved?.encoded?.let(::exportOf) != null

    /** The video that this job made, from the files that are open, or null if one of them is not. */
    fun exportOf(job: QueuedJob): ExportJob.Video? {
        val project = job.parsed
        val found = project.sources.map { wanted ->
            videos.values.find { it.uri.toString() == wanted.uri && it.size == wanted.size && it.source.index.count == wanted.frames }?.source ?: return null
        }
        val added = project.sounds.map { wanted -> sounds.values.find { it.uri.toString() == wanted.uri && it.size == wanted.size }?.source ?: return null }
        return job.work(project.toDraft(found, added), found[0]) as? ExportJob.Video
    }

    val draft: Draft? get() = history?.present

    /** The video that sets size, colors and sound format of the result: the first one opened, while it is in use. */
    val main: OpenVideo? get() = draft?.let { mainOf(it.timeline.segments) }

    fun mainOf(segments: List<Segment>): OpenVideo {
        val first = origin?.timeline?.segments?.first()?.source
        return videos.getValue(segments.find { it.source == first }?.source ?: segments.first().source)
    }

    /** The finished pictures of an edit with effects, or null. */
    val output: OutputPicture? get() = draft?.output(main!!.source)
    /** What playing does not show of the effects, or null. The still picture shows all of them. */
    val playingNote: String?
        get() = output?.let { o ->
            draft!!.run {
                PlayingEffects.notShown(timeline.segments + layers.filter { !it.hidden }.videos, o) + notPlayed +
                    listOfNotNull("all brightness of HDR video".takeIf { o.isHdr && (timeline.transitionCount > 0 || layers.seen.isNotEmpty()) })
            }
        }?.takeIf { it.isNotEmpty() }
            ?.let { "Playing does not show ${listOfNames(it, "and")}. The still picture does." }

    /** Those for a file of this kind. A JPEG cannot hold HDR. */
    fun outputFor(format: PictureFormat): OutputPicture? = if (format == PictureFormat.Jpeg) output.withoutHdr(main!!.source) else output

    /** The current frame as an export has it before it is encoded. */
    val currentFrame: SourceFrame? get() = draft?.run { timeline.sourceFrame(frame, output, layers).let { if (showsBefore) it.withoutEffects() else it } }

    /** Whether the current frame has effects of its own that the user can compare with the frame before them. */
    val canCompare: Boolean get() = draft?.run { timeline.segments[timeline.segmentAt(frame)].effects != Effects() } == true && output != null

    val hasUnsavedEdits: Boolean
        get() = draft?.sameEdit(saved) == false || draft?.markers != saved?.markers

    /** What exported files are called, without the ending: what the user typed, or the name of the original. */
    val exportName: String?
        get() = main?.let { export.name?.trim()?.ifEmpty { null } ?: fileName(it.name.substringBeforeLast('.')) }

    /** The audio tracks of the result. */
    val soundTracks: List<SoundTrack> get() = draft?.soundTracks(main!!.source).orEmpty()
    val heardTrack: SoundTrack? get() = soundTracks.getOrNull(heardNumber)
    /** What is heard: a mixed track with all others that are mixed. */
    val heardTracks: List<SoundTrack> get() = heardTrack?.let { heard -> if (heard.mixed) soundTracks.filter { it.mixed } else listOf(heard) }.orEmpty()
    /** [heard], or the first track if that one is gone. */
    val heardNumber: Int get() = if (heard < soundTracks.size) heard else 0

    val playbackProblem: OpenVideo?
        get() = draft?.timeline?.run { segments.firstOrNull { it.source in unplayable } }?.let { videos[it.source] }
}

/** A subtitle file for this [video], of which only the user can tell which letters it has. */
class UnreadSubtitles(val name: String, val bytes: ByteArray, val video: Footage)

/** [problem] says what is wrong with it. A [series] is in a folder, not in a file. */
class MissingVideo(val name: String, val problem: String, val series: ImageSeries?) {
    val answer = CompletableDeferred<Uri?>()
}

private const val NO_MATCH = "The sounds do not match well enough, so nothing was changed."

class EditorViewModel(app: Application) : AndroidViewModel(app) {
    private companion object { const val SLOW_ZOOM = 1.15 }

    private val _state = MutableStateFlow(EditorState())
    val state: StateFlow<EditorState> = _state.asStateFlow()

    private val loader = VideoLoader(app)
    private val store = ProjectStore(app)
    val versions = Versions(File(app.filesDir, "versions"))
    private val log = (app as App).log
    private val stills = Stills()
    /** Of its own, so that the editor keeps its decoders. */
    private val comparedStills = Stills()
    /** What the timeline shows beside the segments. */
    val art = TimelineArt({ (app as App).artCache }, ::keyOf) { log.error("Drawing the timeline", it) }
    private val wantedFrame = Channel<SourceFrame>(Channel.CONFLATED)
    private var openJob: Job? = null
    private var searchJob: Job? = null
    private var measureJob: Job? = null
    private var begun = false

    /** The picture is still the one from before playing. */
    private var pictureIsOld = false

    private val exports = (app as App).exports
    val exportState: StateFlow<ExportState> = exports.state
    val lastSaved: StateFlow<ExportState.Saved?> = exports.lastSaved

    private val settingsStore = (app as App).settings
    private val presetStore = (app as App).presets
    val presets: StateFlow<List<Preset>> = presetStore.all
    val settings: StateFlow<Settings> = settingsStore.settings
    fun change(settings: (Settings) -> Settings) = settingsStore.change(settings)

    private val editPlayer = EditPlayer(app, object : EditPlayer.Listener {
        override fun uriOf(source: Footage): Uri = state.value.videos.getValue(source).uri
        override fun onEnded() = pause()
        override fun onUnplayable(source: Footage) {
            pause()
            if (source !in state.value.unplayable) log.add("This phone cannot play: ${source.info.summary}")
            _state.update { it.copy(unplayable = it.unplayable + source) }
        }
        override fun onSoundProblem(problem: String?) {
            if (problem != null) log.add("Playing without sound: $problem")
            _state.update { it.copy(soundProblem = problem) }
        }
        override fun onNotShown(what: String) {
            if (what in state.value.notPlayed) return
            log.add("This phone cannot play $what")
            _state.update { it.copy(notPlayed = it.notPlayed + what) }
        }
    })
    val player: Player get() = editPlayer.player

    init {
        viewModelScope.launch {
            for (frame in wantedFrame) showFrame(frame)
        }
        _state.update { it.copy(lastSession = store.loadSession(), recents = store.recents()) }
        viewModelScope.launch { keepSession() }
    }

    // Opening files

    /** Opens these as a new edit, one after the other. Asks first if that would lose something. */
    fun open(uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (state.value.run { lastSession != null || draft != null && hasUnsavedEdits }) _state.update { it.copy(received = uris) }
        else replaceWith(uris)
    }

    enum class Received { Replace, Append, Ignore }

    fun answerReceived(answer: Received) {
        val uris = state.value.received
        _state.update { it.copy(received = emptyList()) }
        when (answer) {
            Received.Replace -> replaceWith(uris)
            Received.Append -> append(uris)
            Received.Ignore -> {}
        }
    }

    // Collections

    /** Copies the project and every file that it needs into the folder [tree]. */
    fun collect(tree: Uri) = whileOpening {
        val project = currentProject() ?: return@whileOpening
        val name = state.value.run { projectFile?.name?.substringBeforeLast('.') ?: exportName } ?: return@whileOpening
        try {
            val files = withContext(Dispatchers.IO) { Collector(getApplication()).collect(project, tree, name) { p -> _state.update { it.copy(opening = p) } } }
            _state.update { it.copy(done = "The project and ${if (files == 1) "1 file" else "$files files"} are in the folder.") }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error("Collecting a project", e)
            say(explain(e))
        }
    }

    /** A folder that was chosen as a whole, to open the collection in it. */
    private suspend fun openCollected(tree: Uri) {
        val resolver = getApplication<App>().contentResolver
        try {
            val access = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            resolver.takePersistableUriPermission(tree, access)
        } catch (e: SecurityException) {
            log.error("Keeping access to a folder", e)
        }
        val collected = try {
            withContext(Dispatchers.IO) { Collector(getApplication()).open(tree) }
        } catch (e: Exception) {
            log.error("Opening a collected project", e)
            return say(explain(e))
        }
        openProject(collected.project, ProjectFile(collected.file, collected.name), unsaved = false)
        if (state.value.draft != null) discardSession()
    }

    private fun replaceWith(uris: List<Uri>) = whileOpening {
        // A folder as a whole, not a file in it.
        if (uris.size == 1 && ImageSeries.of(uris[0]) == null && DocumentsContract.isTreeUri(uris[0]) && uris[0].pathSegments.size == 2) {
            return@whileOpening openCollected(uris[0])
        }
        val project = try {
            if (uris.size == 1 && ImageSeries.of(uris[0]) == null && Photo.of(uris[0]) == null) withContext(Dispatchers.IO) { store.read(uris[0]) } else null
        } catch (e: Exception) {
            log.error("Opening a file", e)
            return@whileOpening say(explain(e))
        }
        if (project != null) {
            // An earlier version is no file of the user's, so what it opens is not saved yet.
            if (versions.holds(uris[0])) openProject(project, null, unsaved = true)
            else openProject(project, ProjectFile(uris[0], loader.displayName(uris[0])), unsaved = false)
        } else {
            val parts = loadAll(uris)
            if (parts.isNotEmpty()) startWith(asOpened(parts))
        }
        // The last edit goes only now that something else is open.
        if (state.value.draft != null) discardSession()
    }

    private fun asOpened(parts: List<Segment>) = Draft(Timeline.of(parts), named = parts.chapterMarkers())

    /** Shows this as a new edit. [origin] is what "reset" goes back to. */
    private fun startWith(
        draft: Draft, origin: Draft = draft, saved: Draft? = draft, file: ProjectFile? = null, export: ExportChoices = ExportChoices(),
    ) {
        _state.update {
            it.copy(
                history = null, origin = origin, saved = saved, projectFile = file, export = export, heard = 0, curving = false, silences = null, picture = null, pictureFrame = null, pictureProblem = null,
            )
        }
        show(History(draft))
    }

    /** A new edit of these photos, each seen for [seconds], with [transition] between them and, with [zoom], growing slowly. */
    fun slideshow(photos: List<Uri>, seconds: Int, transition: Transition?, zoom: Boolean) = whileOpening {
        val opened = loadAll(photos.map { Photo(it, if (zoom) seconds * Photo.PER_SECOND else 1).address })
        if (opened.isEmpty()) return@whileOpening
        val parts = opened.map { s ->
            if (zoom) s.copy(effects = Effects(zoom = Zoom(ZoomPart.ALL, ZoomPart.middle(SLOW_ZOOM), 0, s.source.index.startUs(s.frames.last))))
            else s.copy(motion = Motion(holdUs = seconds * 1_000_000L))
        }
        var draft = Draft(Timeline.of(parts))
        // Short photos have room for two transitions too.
        val fitting = transition?.copy(lengthUs = minOf(transition.lengthUs, seconds * 500_000L - Transition.ALONE_US))
        if (fitting != null) for (i in 1..parts.lastIndex) draft = draft.withTransition(i, fitting) ?: draft
        // The size of the first photo, but no larger than full HD.
        val size = parts[0].source.info.seenSize
        val scale = minOf(1.0, 1920.0 / maxOf(size.width, size.height))
        fun even(pixels: Int) = ((pixels * scale / 2).roundToInt() * 2).coerceAtLeast(2)
        startWith(draft.copy(canvas = PictureSize(even(size.width), even(size.height))), saved = null)
        discardSession()
    }

    // Layers

    fun arrange(on: Boolean) {
        if (on) pause()
        _state.update { it.copy(arranging = on, split = null) }
    }

    fun selectLayer(layer: Layer?) = _state.update { it.copy(layer = layer, split = null) }

    // Movement points

    /** Shows the points of this layer on the timeline, or stops that with null. */
    fun editPoints(layer: Layer?) {
        if (layer != null) pause()
        _state.update { it.copy(pointing = layer != null, curving = false, layer = layer ?: it.layer) }
    }

    /** The chosen layer with its points changed. */
    fun changePoints(change: (Layer) -> Layer) {
        val layer = state.value.layer ?: return
        if (state.value.draft?.placeOf(layer) != null) changeLayer(layer, change(layer))
    }

    // Beats and lining up by sound

    fun changeBeats(change: (Beats) -> Beats?) {
        edit(saysLost = false) { it.copy(beats = change(it.beats ?: Beats())) }
    }

    fun findBeatsIn(track: Int) {
        val s = state.value
        val draft = s.draft ?: return
        val of = s.soundTracks.getOrNull(track) ?: return
        val segments = draft.timeline.segments
        val main = s.mainOf(segments).source
        // As an object, so that "nothing found" is a result too.
        listen("Looking for beats…", { progress -> listOfNotNull(findBeats(trackSound(main, segments, of, progress), ANALYSIS_RATE)) }) { found ->
            val beats = found.firstOrNull()
            if (beats == null) say("No steady beat was found in this track.")
            else changeBeats { Beats(beats.times.map { (it * 1e6).roundToLong() }.filter { it >= 0 }.distinct().take(Beats.MOST)) }
        }
    }

    /** What was found last, and in what. Jumping again finds the next place at once. */
    private var speech: Pair<Any, List<LongRange>>? = null

    /** Goes to where someone next begins to speak in the track that is heard. */
    fun goToSpeech() {
        val s = state.value
        val draft = s.draft ?: return
        val track = s.heardTrack ?: return
        val segments = draft.timeline.segments
        val key = segments to track
        fun jump(found: List<LongRange>) {
            speech = key to found
            // The first frame that begins with the speech or after it, so that the next jump goes on from there.
            val next = found.map { draft.timeline.frameAt(it.first) }.firstOrNull { it > draft.frame }
            if (next != null) goTo(next) else say(if (found.isEmpty()) "Nobody speaks in this track, as far as the app can tell." else "Nobody begins to speak after this frame.")
        }
        speech?.takeIf { it.first == key }?.let { return jump(it.second) }
        val edit = Edit(s.mainOf(segments).source, segments, ExportMode.Reencode, tracks = listOf(track))
        listen("Looking for speech…", { progress -> edit.speech(track, progress) }, ::jump)
    }

    /** Cuts the segment in two at the current frame. */
    fun splitHere() {
        edit { it.split() }
    }

    /** Moves an added file so that it sounds with the videos, such as the recording of a separate recorder. */
    fun lineUpTrack(number: Int) {
        val s = state.value
        val draft = s.draft ?: return
        val track = s.soundTracks.getOrNull(number)?.takeIf { it.from is SoundFrom.Added } ?: return
        val segments = draft.timeline.segments
        val main = s.mainOf(segments).source
        listen("Lining up by sound…", { progress ->
            listOfNotNull(lineUp(videoSound(main, segments, progress), fileSound(main, segments, track.copy(shiftMs = 0), progress), ANALYSIS_RATE))
        }) { found ->
            val fit = found.firstOrNull()
            val ms = fit?.let { (it.offset * 1000).roundToInt() }
            if (ms == null || ms !in -SoundTrack.MAX_SHIFT_MS..SoundTrack.MAX_SHIFT_MS) say(NO_MATCH)
            else if (state.value.draft == draft) {
                changeSound { all -> all.changed(number) { it.copy(shiftMs = ms) } }
                say(fit.describe())
            }
        }
    }

    /** Moves a video layer so that it sounds with the main video, such as that of a second camera. */
    fun lineUpLayer(layer: Layer) {
        val s = state.value
        val draft = s.draft ?: return
        val part = (layer.content as? LayerContent.Video)?.segment ?: return
        val segments = draft.timeline.segments
        val main = s.mainOf(segments).source
        listen("Lining up by sound…", { progress ->
            listOfNotNull(lineUp(videoSound(main, segments, progress), videoSound(part.source as VideoSource, listOf(part), progress), ANALYSIS_RATE))
        }) { found ->
            val fit = found.firstOrNull()
            val moved = fit?.let { layer.startingAt((it.offset * 1e6).roundToLong()) }
            if (moved == null) say(NO_MATCH)
            else if (state.value.draft == draft) {
                changeLayer(layer, moved)
                if (state.value.layer == moved) say(fit.describe())
            }
        }
    }

    /** Listens to the sound in the background, with a dialog that can cancel it, and then does [use] with what was found. */
    private fun <T> listen(title: String, work: (Progress) -> T, use: (T) -> Unit) {
        if (searchJob?.isActive == true) return
        pause()
        searchJob = viewModelScope.launch {
            _state.update { it.copy(searching = 0f, searchingFor = title, message = null) }
            try {
                val found = withContext(Dispatchers.Default) {
                    work(Progress { value ->
                        _state.update { it.copy(searching = value.toFloat()) }
                        isActive
                    })
                }
                use(found)
            } catch (e: EngineException) {
                say(e.message.orEmpty())
            } finally {
                _state.update { it.copy(searching = null) }
            }
        }
    }

    // Voice recording

    private var recorder: VoiceRecorder? = null

    /** The time of the edit at which the first sample of the recording belongs, once it is known, and until then where playing starts. */
    private var recordFrom = 0L
    private var recordTimed = false

    /** Plays the edit from the current frame and records the microphone meanwhile. The caller has the permission. */
    fun record() {
        pause()
        if (state.value.draft == null) return
        if (state.value.playbackProblem != null) return say("This phone cannot play the video, so nothing can be recorded to it.")
        // shortcut: recordings that no edit uses any more stay until the app's data is cleared; delete them with the recent projects if they add up.
        val file = File(getApplication<Application>().filesDir, "recordings/Voice ${System.currentTimeMillis()}.wav")
        val voice = VoiceRecorder.start(file) ?: return say("The microphone could not be opened.")
        togglePlay()
        recordFrom = state.value.draft!!.positionUs
        recordTimed = false
        recorder = voice
        _state.update { it.copy(recording = true) }
    }

    /** Matches the clock of the recording to that of playing, as soon as both run. */
    private fun timeRecording() {
        val first = recorder?.firstSampleNanos ?: return
        if (recordTimed || !editPlayer.running) return
        recordFrom = editPlayer.positionUs() - (System.nanoTime() - first) / 1000
        recordTimed = true
    }

    /** Ends the recording and adds it as an audio track, which is heard together with the others. */
    private fun finishRecording() {
        val voice = recorder ?: return
        recorder = null
        _state.update { it.copy(recording = false) }
        val recorded = voice.stop()
        voice.problem?.let {
            log.error("Writing a recording", it)
            say("The recording ended early, as it could not be written. Is the storage full?")
        }
        if (!recorded) return
        val ms = (recordFrom / 1000).toInt().coerceIn(-SoundTrack.MAX_SHIFT_MS, SoundTrack.MAX_SHIFT_MS)
        // Opening something else ends a recording too, which then belongs to the edit before.
        val edit = state.value.origin
        viewModelScope.launch {
            try {
                val file = sound(Uri.fromFile(voice.file)) {}
                if (state.value.origin !== edit) return@launch
                changeSound { all ->
                    val new = all.withAdded(file.source)[all.size].copy(shiftMs = ms, mixed = all.isNotEmpty())
                    val others = if (all.none { it.mixed }) all.mapIndexed { i, t -> if (i == 0) t.copy(mixed = true) else t } else all
                    others + new
                }
            } catch (e: EngineException) {
                say(explain(e))
            }
        }
    }

    private fun addLayer(layer: Layer, below: Boolean = false) {
        if (edit { it.withAdded(layer, below) }) selectLayer(layer) else say("There is no room for another layer.")
    }

    /** A layer of this [content] that starts at the current frame. */
    private fun addLayer(content: LayerContent) {
        val draft = state.value.draft ?: return
        addLayer(Layer(content, draft.positionUs))
    }

    fun addVideoLayer(uri: Uri) = whileOpening {
        loadAll(listOf(uri)).firstOrNull()?.let { addLayer(LayerContent.Video(it)) }
    }

    /** A GIF or APNG moves and repeats, any other picture stands. */
    fun addImageLayer(uri: Uri) {
        var moves = 0L
        keepFile(uri, { file ->
            // That check knows no GIF; the layer checks it below.
            if (!file.name.endsWith(".gif")) file.pictureSize()
            val draft = state.value.draft
            val output = draft?.run { canvas ?: usualSize(state.value.main!!.source) }
            if (output != null && file.name.substringAfter('.') in listOf("gif", "png", "apng"))
                moves = LayerPicture(LayerContent.Animation(file, true, NEW_LAYER_US), output).use { if (it.numberAt(it.lengthUs - 1) != it.numberAt(0)) it.lengthUs else 0 }
            null
        }) { file ->
            addLayer(if (moves > 0) LayerContent.Animation(file, true, maxOf(moves, NEW_LAYER_US)) else LayerContent.Image(file, NEW_LAYER_US))
        }
    }

    fun addTextLayer(text: String) = addLayer(LayerContent.Text(text, NEW_LAYER_US))

    /** The current part of the main video once more, without its sound, below all other layers, so that it can be placed too. */
    fun addMainLayer() {
        val draft = state.value.draft ?: return
        val timeline = draft.timeline
        val i = timeline.segmentAt(draft.frame)
        val part = timeline.segments[i].run { copy(transition = null, motion = motion.copy(silent = true)) }
        addLayer(Layer(LayerContent.Video(part), timeline.startUsOf(i)), below = true)
    }

    /** With [new] in place of [old], or without it. */
    fun changeLayer(old: Layer, new: Layer?) {
        if (old == new) return
        if (edit { it.replaced(old, new) }) selectLayer(new)
        else say("That is not possible: the track is locked, or another layer on it would be seen at the same time.")
    }

    fun raiseLayer(layer: Layer, up: Boolean) {
        edit { it.raised(layer, up) }
    }

    fun changeTrack(track: Int, change: (LayerTrack) -> LayerTrack) {
        edit { it.withTrack(track, change) }
    }

    /** Gives the layers at the current frame the parts of this [split], in one step. */
    fun split(split: Split) {
        pause()
        val draft = state.value.draft ?: return
        val parts = draft.splittable(draft.positionUs)
        val cells = split.cells()
        if (parts.size < 2 || parts.size < cells.size && split.kind == SplitKind.Grid) return
        val output = draft.canvas ?: draft.usualSize(state.value.main!!.source)
        viewModelScope.launch {
            val filled = withContext(Dispatchers.Default) { parts.zip(cells).map { (layer, cell) -> layer to layer.filling(cell, layer.content.sizeIn(output)) } }
            // All of them, or none if the edit has changed meanwhile.
            edit { now -> filled.fold(now as Draft?) { d, (old, new) -> d?.replaced(old, new) }.takeIf { now == draft } }
            _state.update { it.copy(split = split, layer = null) }
        }
    }

    fun changeTransition(segments: List<Int>, transition: Transition?) = edit(saysLost = false) { draft ->
        segments.fold(draft) { d, i ->
            val length = minOf(transition?.lengthUs ?: 0, d.timeline.longestTransitionUs(i) ?: 0)
            if (transition != null && length < Transition.SHORTEST_US) d
            else d.withTransition(i, transition?.copy(lengthUs = length)) ?: d
        }.takeIf { it != draft }
    }

    fun append(uris: List<Uri>) = add(uris) { draft, parts -> draft.append(parts, parts.chapterMarkers()) }

    /** Puts files in front of the current frame. */
    fun insert(uris: List<Uri>) = add(uris) { draft, parts -> draft.insert(parts, parts.chapterMarkers()) }

    private fun add(uris: List<Uri>, change: (Draft, List<Segment>) -> Draft) {
        if (uris.isNotEmpty()) whileOpening {
            val parts = loadAll(uris)
            if (parts.isNotEmpty()) edit { change(it, parts) }
        }
    }

    // Intro, outro and watermark

    val brand: BrandStore get() = getApplication<App>().brand

    fun setBrand(kind: Branding, uri: Uri) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val input = getApplication<App>().contentResolver.openInputStream(uri) ?: throw IOException("no stream")
                    input.use { brand.set(kind, loader.displayName(uri), it) }
                }
            } catch (e: Exception) {
                if (e !is IOException && e !is SecurityException) throw e
                log.error("Keeping a ${kind.label}", e)
                say("${kind.label}: the file could not be copied. Is the storage full?")
            }
        }
    }

    /** Adds it in one step, and says if the videos can then no longer be joined as they are. */
    fun addBrand(kind: Branding) {
        val file = brand.files.value[kind] ?: return
        if (kind == Branding.Watermark) return keepFile(Uri.fromFile(file), { it.pictureSize(); null }) { picture ->
            val main = state.value.main?.source ?: return@keepFile
            if (!edit { it.watermarked(picture, main) }) say("There is no room for another layer.")
        }
        whileOpening {
            val parts = loadAll(listOf(Uri.fromFile(file)))
            if (parts.isEmpty()) return@whileOpening
            edit { if (kind == Branding.Intro) it.copy(frame = 0, atEnd = false).insert(parts) else it.append(parts) }
            val draft = state.value.draft ?: return@whileOpening
            val container = state.value.export.container ?: Container.defaultFor(state.value.main!!.source.info)
            val problem = withContext(Dispatchers.IO) {
                try {
                    Exporter.joinProblem(draft.exportSegments, container) { state.value.videos.getValue(it).name }
                } catch (e: EngineException) {
                    e.message
                }
            }
            if (problem != null) say("The ${kind.label.lowercase()} cannot be joined as it is, so the export has to re-encode. $problem")
        }
    }

    private fun say(message: String) = _state.update { it.copy(message = message) }

    fun cannotBrowse() = say("No app on this phone can open web pages.")

    fun cannotView(saved: ExportState.Saved) = say("No app on this phone can open ${saved.place}.")

    /** Runs [work] with the progress bar shown, after any earlier opening has stopped. */
    private fun whileOpening(work: suspend () -> Unit) {
        pause()
        cancelSearch()
        cancelMeasuring()
        endComparison()
        val before = openJob
        openJob = viewModelScope.launch {
            // It closes what it opened when it ends.
            before?.cancelAndJoin()
            exports.dismiss()
            _state.update { it.copy(opening = 0f, message = null, done = null) }
            try {
                work()
            } finally {
                _state.update { it.copy(opening = null, missing = null) }
                closeUnused()
            }
        }
    }

    /** Opens files one after the other. Says which ones failed and returns the others. */
    private suspend fun loadAll(uris: List<Uri>): List<Segment> = loadEach("a video", uris) { uri, progress -> video(uri, progress).source.whole() }

    private suspend fun <T> loadEach(kind: String, uris: List<Uri>, load: suspend (Uri, (Float) -> Unit) -> T): List<T> {
        val parts = mutableListOf<T>()
        val problems = mutableListOf<String>()
        for ((i, uri) in uris.withIndex()) {
            try {
                parts += load(uri) { p -> _state.update { it.copy(opening = (i + p) / uris.size) } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Opening $kind", e)
                problems += if (uris.size == 1) explain(e) else "${loader.displayName(uri)}: ${explain(e)}"
            }
        }
        if (problems.isNotEmpty()) say(problems.joinToString("\n"))
        return parts
    }

    /** A file that is open already is not opened twice, so that its parts still count as one video. */
    private suspend fun video(uri: Uri, progress: (Float) -> Unit): OpenVideo =
        state.value.videos.values.find { it.uri == uri }
            ?: loader.load(uri, progress) { v -> _state.update { it.copy(videos = it.videos + (v.source to v)) } }.also {
                log.add("Opened: ${it.source.info.summary}, ${it.source.index.count} frames")
                // A photo of a slideshow is nothing to open again by itself.
                if (!it.temporary && Photo.of(uri) == null) remember(Recent(uri, it.name, isProject = false))
            }

    private suspend fun sound(uri: Uri, progress: (Float) -> Unit): OpenSound =
        state.value.sounds.values.find { it.uri == uri }
            ?: loader.loadSound(uri, progress) { s -> _state.update { it.copy(sounds = it.sounds + (s.source to s)) } }.also {
                log.add("Opened sound: ${it.source.tracks.joinToString { t -> t.summary }}, ${it.source.durationUs / 1000} ms")
            }

    private fun remember(recent: Recent) = _state.update { it.copy(recents = store.addRecent(recent)) }

    fun clearRecents() {
        store.clearRecents()
        _state.update { it.copy(recents = emptyList()) }
    }

    fun cancelOpening() {
        openJob?.cancel()
    }

    /** Closes files that neither the edit, nor undo and redo, nor the clipboard need. */
    private fun closeUnused() {
        val s = state.value
        // What is being opened is not in the edit yet. This runs again when opening ends.
        if (s.opening != null) return
        val needed = s.history?.sources.orEmpty() + s.clipboard.map { it.source } +
            s.origin?.timeline?.segments.orEmpty().map { it.source }
        val unused = s.videos.values.filter { it.source !in needed }
        val sounds = s.history?.sounds.orEmpty() + s.origin?.addedSounds.orEmpty()
        val unusedSounds = s.sounds.values.filter { it.source !in sounds }
        if (unused.isEmpty() && unusedSounds.isEmpty()) return
        _state.update {
            it.copy(videos = it.videos - unused.map { v -> v.source }.toSet(), sounds = it.sounds - unusedSounds.map { v -> v.source }.toSet())
        }
        unused.forEach { close(it.source) }
        unusedSounds.forEach { close(it.source) }
    }

    private fun close(source: VideoSource) = art.release(source) { stills.release(source) { comparedStills.release(source) { exports.closeWhenIdle(source) } } }
    private fun close(source: SoundSource) = art.release(source) { exports.closeWhenIdle(source) }

    /** What tells an open file from all others, or null if it is not open. */
    private fun keyOf(file: AutoCloseable): String? = when (file) {
        is VideoSource -> state.value.videos[file]?.run { "$uri $size ${source.index.count} ${source.index.durationUs}" }
        is SoundSource -> state.value.sounds[file]?.run { "$uri $size ${source.durationUs}" }
        else -> null
    }

    // Projects

    /** Opens every file of the project, asking for the ones that are gone or no longer the same. */
    private suspend fun openProject(project: Project, file: ProjectFile?, unsaved: Boolean) {
        val count = project.sources.size + project.sounds.size
        fun progress(done: Int) = { p: Float -> _state.update { it.copy(opening = (done + p) / count) } }
        val videos = project.sources.mapIndexed { i, wanted ->
            find(wanted.uri, wanted.name, "video", { video(it, progress(i)) }) { found ->
                val frames = found.source.index.count
                when {
                    frames != wanted.frames -> "it has $frames frames instead of ${wanted.frames}"
                    found.size != wanted.size -> "another file size"
                    else -> null
                }
            } ?: return
        }
        val sounds = project.sounds.mapIndexed { i, wanted ->
            find(wanted.uri, wanted.name, "audio file", { sound(it, progress(project.sources.size + i)) }) { found ->
                when {
                    found.source.durationUs != wanted.durationUs ->
                        "it is ${formatTime(found.source.durationUs)} long instead of ${formatTime(wanted.durationUs)}"
                    found.size != wanted.size -> "another file size"
                    else -> null
                }
            } ?: return
        }
        val sources = videos.map { it.source }
        val draft = try {
            project.toDraft(sources, sounds.map { it.source })
        } catch (e: IllegalArgumentException) {
            log.error("Opening a project", e)
            return say("This project file is damaged.")
        }
        // A video that only a layer shows is no part of what the edit began with.
        val shown = draft.timeline.segments.map { it.source }
        startWith(draft, asOpened(sources.filter { it in shown }.map { it.whole() }), draft.takeIf { !unsaved }, file, project.export)
        if (file != null) remember(Recent(file.uri, file.name, isProject = true))
    }

    /**
     * Opens a file of a project. Asks for another one until the user chooses the right one, or gives up: then null.
     * [difference] says what is not as it was when the project was saved.
     */
    private suspend fun <T> find(
        uri: String, name: String, kind: String, open: suspend (Uri) -> Opened<T>, difference: (Opened<T>) -> String?,
    ): Opened<T>? {
        val before = uri.toUri()
        var place = before
        var located = false
        while (true) {
            val problem = try {
                val found = open(place)
                val other = difference(found) ?: return found
                if (located) "${found.name} is not the same $kind: $other." else "$name has changed since the project was saved."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Opening a file of a project", e)
                "${if (located) "That file" else name} could not be opened. ${explain(e)}"
            }
            val question = MissingVideo(name, problem, ImageSeries.of(before))
            _state.update { it.copy(missing = question) }
            place = question.answer.await() ?: return null
            Photo.of(before)?.let { place = Photo(place, it.frames).address }
            located = true
            _state.update { it.copy(missing = null) }
        }
    }

    /** Null means the user gives up on opening the project. */
    fun locate(uri: Uri?) {
        state.value.missing?.answer?.complete(uri)
    }

    private fun currentProject(export: ExportChoices = state.value.export, draft: Draft? = state.value.draft): Project? = state.value.run {
        if (draft == null) return null
        val describeSound = { sound: AddedSound -> sounds.getValue(sound).run { ProjectSound(uri.toString(), name, size, source.durationUs) } }
        Project.of(draft, main!!.source, export, describeSound) { source ->
            videos.getValue(source).run { ProjectSource(uri.toString(), name, size, source.index.count) }
        }
    }

    /** Held while a project is written, as two at once could write into one file. */
    private val saving = Mutex()

    /** Saves to [uri], or where the project was saved before. */
    fun saveProject(uri: Uri? = null) {
        val target = uri ?: state.value.projectFile?.uri ?: return
        val project = currentProject() ?: return
        val draft = state.value.draft
        val origin = state.value.origin
        viewModelScope.launch {
            try {
                val name = saving.withLock {
                    withContext(Dispatchers.IO) {
                        store.write(project, target)
                        keepVersion(project, onlyIfDue = false)
                        loader.displayName(target)
                    }.also { name ->
                        // Another edit may have been opened meanwhile, which has nothing to do with this file.
                        _state.update { if (it.origin === origin) it.copy(projectFile = ProjectFile(target, name), saved = draft) else it }
                    }
                }
                remember(Recent(target, name, isProject = true))
                val temporary = state.value.run {
                    val uris = project.sources.map { it.uri } + project.sounds.map { it.uri }
                    (videos.values + sounds.values).filter { it.temporary && it.uri.toString() in uris }.map { it.name }.distinct()
                }
                if (temporary.isEmpty()) _state.update { it.copy(done = "Saved as $name.") }
                else say(
                    "Saved as $name. Android lets this app read ${temporary.joinToString()} only for now, because another app shared it. " +
                        "When you open the project later, you may have to locate it. To avoid that, open the file from your files instead.",
                )
            } catch (e: Exception) {
                log.error("Saving a project", e)
                if (e is EngineException) say(explain(e))
                else if (e is IOException || e is SecurityException || e is IllegalArgumentException)
                    say("The project could not be saved there. Choose another place with \"Save project as\".")
                else throw e
            }
        }
    }

    /** A version that cannot be kept must not get in the way of the work itself. */
    private fun keepVersion(project: Project, onlyIfDue: Boolean) {
        try {
            versions.add(project, onlyIfDue)
        } catch (e: IOException) {
            log.error("Keeping a version", e)
        }
    }

    fun choose(export: ExportChoices) = _state.update { it.copy(export = export) }

    /** Keeps the edit in a file, in case the app crashes or Android stops it. */
    private suspend fun keepSession() = state
        .map { s -> if (s.lastSession != null || s.opening != null) null else s.copy(picture = null, pictureFrame = null, pictureProblem = null, message = null, done = null) }
        .distinctUntilChanged()
        .collectLatest { s ->
            if (s?.draft == null) return@collectLatest
            // Changes come in quick succession while the user moves about.
            delay(300)
            val session = currentProject()?.let { Session(it, s.projectFile, s.hasUnsavedEdits) } ?: return@collectLatest
            withContext(Dispatchers.IO) {
                try {
                    store.saveSession(session)
                } catch (e: IOException) {
                    log.error("Keeping the session", e)
                }
                if (session.unsaved) keepVersion(session.project, onlyIfDue = true)
            }
        }

    /**
     * To be called when the screen appears. [returning] means Android had stopped the app in the background,
     * so the user expects to find everything as it was. After any other start they decide, and only if
     * something would be lost.
     */
    fun begin(returning: Boolean) {
        // Turning the phone makes a new screen, but is no new start.
        if (begun) return
        begun = true
        val session = state.value.lastSession ?: return
        if (returning) continueSession()
        else if (!session.unsaved) discardSession()
    }

    /** Goes on with the edit from before the app was stopped. */
    fun continueSession() {
        val session = state.value.lastSession ?: return
        whileOpening {
            openProject(session.project, session.file, session.unsaved)
            // If the user gave up on a missing video, the session stays for another try.
            if (state.value.draft != null) _state.update { it.copy(lastSession = null) }
        }
    }

    fun discardSession() {
        if (state.value.lastSession == null) return
        store.deleteSession()
        _state.update { it.copy(lastSession = null) }
    }

    // Editing

    private fun show(history: History) {
        val before = state.value.draft
        val heard = state.value.heardTracks
        _state.update { it.copy(history = history) }
        val now = history.present
        // A change shows its result.
        if (now.timeline != before?.timeline) _state.update { it.copy(showsBefore = false) }
        if (now.timeline != before?.timeline || now.canvas != before.canvas || now.sdr != before.sdr || now.layers != before.layers || state.value.heardTracks != heard) playNew()
        if (now.timeline != before?.timeline || now.canvas != before.canvas || now.sdr != before.sdr || now.layers != before.layers || now.frame != before.frame || pictureIsOld) {
            pictureIsOld = false
            wantedFrame.trySend(state.value.wantedPicture!!)
        }
    }

    /** Hands the edit to the player as it is now. */
    private fun playNew() = _state.updateAndGet { it.copy(notPlayed = emptySet()) }.run { editPlayer.show(draft!!.timeline, main!!.source, soundTracks, output, draft!!.layers, heardTrack) }

    /** Changes the timeline, the sound or the named markers. [operation] returns null if it is not possible. */
    private fun edit(saysLost: Boolean = true, operation: (Draft) -> Draft?): Boolean {
        pause()
        val history = state.value.history ?: return false
        val before = history.present
        val after = operation(before) ?: return false
        show(history.edit(after))
        closeUnused()
        val lost = before.timeline.transitionCount - after.timeline.transitionCount
        if (lost > 0 && saysLost) say(if (lost == 1) "A transition was removed, as its two parts have changed." else "$lost transitions were removed, as their parts have changed.")
        return true
    }

    // Presets

    /** Gives the edit and its export the settings of [preset], as one step that can be undone. Returns what could not be done. */
    fun applyPreset(preset: Preset): List<String> {
        val main = state.value.main ?: return emptyList()
        var applied: Preset.Applied? = null
        edit { draft -> preset.applyTo(draft, main.source).also { applied = it }.draft }
        val result = applied ?: return emptyList()
        choose(result.export.copy(name = nameFrom(preset.pattern, main.name.substringBeforeLast('.'))))
        return result.problems
    }

    /** Saves the settings that an export of the edit would have now. */
    fun savePreset(name: String, pattern: String, reencodes: Boolean) {
        val main = state.value.main ?: return
        val draft = state.value.draft ?: return
        val export = state.value.export
        val effective = export.copy(
            container = export.container ?: Container.defaultFor(main.source.info), video = export.video ?: settingsStore.settings.value.video,
        )
        presetStore.save(Preset.of(name, pattern, draft, main.source, effective, reencodes))
    }

    fun removePreset(preset: Preset) = presetStore.remove(preset)

    // Templates and batches

    private val templateStore = (getApplication<Application>() as App).templates
    val templates: StateFlow<List<Template>> get() = templateStore.all
    val batch = Batch(getApplication<Application>() as App)

    fun showBatch(on: Boolean) {
        if (!on) batch.clear()
        _state.update { it.copy(showsBatch = on) }
    }

    /** [Template.refusal] must be null for the edit. */
    fun saveTemplate(name: String, fromEnd: List<Boolean>) {
        val draft = state.value.draft?.takeIf { Template.refusal(it) == null } ?: return
        templateStore.save(Template.of(name, draft, fromEnd))
        batch.change { it.copy(template = name) }
    }

    fun removeTemplate(template: Template) {
        templateStore.remove(template)
        batch.change { it.copy(template = null) }
    }

    fun addBatch() {
        try {
            batch.add()
            showQueue(true)
        } catch (e: IOException) {
            log.error("Adding a batch", e)
            say("The exports could not be added, as the list of exports could not be written. Is the storage full?")
        }
    }

    // Effects

    /** Changes what is done to the pictures of these frames, as far as they come from the video [only]. */
    fun changeEffects(frames: IntRange, only: Footage? = null, change: (Segment) -> Effects) = edit { it.withEffects(frames, only, change) }

    /** Fades the first of these segments in, or the last one out. A length of 0 takes the fade away. */
    fun changeFade(frames: IntRange, only: Footage?, isIn: Boolean, lengthUs: Long, color: Int) = edit { it.withFade(frames, only, isIn, lengthUs, color) }

    /** Whether that fade fades the videos' own sound too. */
    fun changeFadeSound(frames: IntRange, only: Footage?, isIn: Boolean, sound: Boolean) = edit { it.withFadeSound(frames, only, isIn, sound) }

    fun changeZoom(frames: IntRange, only: Footage?, start: ZoomPart, end: ZoomPart) = edit { it.withZoom(frames, only, start, end) }

    /**
     * Keeps a copy of a file that the user chose in the app's own folder, made by [keep], and [use]s it if [check] finds no problem.
     */
    private fun keepFile(uri: Uri, check: (EffectFile) -> String?, keep: (InputStream, String) -> EffectFile = EffectFile::store, use: (EffectFile) -> Unit) {
        viewModelScope.launch {
            try {
                val (file, problem) = withContext(Dispatchers.IO) {
                    val label = loader.displayName(uri)
                    val kept = getApplication<App>().contentResolver.openInputStream(uri)?.use { keep(it, label) } ?: throw IOException("nothing to read")
                    kept to check(kept)
                }
                if (problem != null) say(problem) else use(file)
            } catch (e: Exception) {
                log.error("Keeping a file for an effect", e)
                when (e) {
                    is EngineException -> say(explain(e))
                    is IOException, is SecurityException, is IllegalArgumentException -> say("This file cannot be read.")
                    else -> throw e
                }
            }
        }
    }

    /** Gives these frames the colors of a LUT file, if it is one that can be used. */
    fun chooseLut(uri: Uri, frames: IntRange, only: Footage?) = keepFile(uri, { it.lutProblem()?.let { p -> "This LUT cannot be used. $p" } }) { file ->
        changeEffects(frames, only) { it.effects.copy(grade = it.effects.grade.copy(lut = file)) }
    }

    /** Draws the subtitles of this file into the picture. The copy is UTF-8; a file that does not say its coding is taken as Western. */
    fun burnSubtitleFile(uri: Uri, frames: IntRange, only: Footage?, size: Int) = keepFile(uri, { null }, { input, label ->
        val bytes = ByteArrayOutputStream().also { out ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                require(out.size() <= SubtitleFile.MOST_BYTES) { "too large" }
            }
        }.toByteArray()
        val text = SubtitleFile.decode(bytes) ?: SubtitleFile.decode(bytes, SubtitleFile.CODINGS.first().first)
        SubtitleFile(label, text).info
        EffectFile.store(text.toByteArray().inputStream(), label)
    }) { file -> changeEffects(frames, only) { it.effects.copy(subtitles = Burn(file = file, size = size)) } }

    /** Puts a picture over the middle of the frames that [reach] means, and lets the user place it. */
    fun addPicture(uri: Uri, reach: Reach) {
        var size = PictureSize(1, 1)
        keepFile(uri, { size = it.pictureSize(); null }) { file ->
            val s = state.value
            val draft = s.draft ?: return@keepFile
            val (frames, only) = draft.framesIn(reach)
            val output = draft.canvas ?: draft.usualSize(s.main!!.source)
            val aspect = size.width.toDouble() / size.height
            var width = 0.3
            val high = { width * output.width / output.height / aspect }
            if (high() > 0.6) width *= 0.6 / high()
            val overlay = Overlay(file, aspect, (1 - width) / 2, (1 - high()) / 2, width)
            val index = draft.timeline.run { segments[segmentAt(if (draft.frame in frames) draft.frame else frames.first)] }.effects.pictures.size
            changeEffects(frames, only) { it.effects.copy(pictures = (it.effects.pictures + overlay).takeLast(Effects.MOST_ITEMS)) }
            adjust(Adjusting(Adjust.Picture, reach, index = index))
        }
    }

    /** Lets the user set this on the picture, or no longer anything. */
    fun adjust(how: Adjusting?) {
        val before = state.value.wantedPicture
        _state.update { it.copy(adjusting = how, showsBefore = false) }
        val now = state.value.wantedPicture
        if (now != null && now != before && !state.value.playing) wantedFrame.trySend(now)
    }

    /** Crops these frames to what is inside of their black borders. */
    fun removeBorders(frames: IntRange, only: Footage?) {
        pause()
        val draft = state.value.draft ?: return
        if (searchJob?.isActive == true) return
        // The same video has the same borders in all of its segments, as long as they are turned in the same way.
        val parts = draft.timeline.slice(frames).filter { only == null || it.source == only }.groupBy { Triple(it.source, it.effects.turn, it.effects.mirrored to it.effects.flipped) }
        searchJob = viewModelScope.launch {
            _state.update { it.copy(searching = 0f, searchingFor = "Looking for black borders…", message = null) }
            try {
                val found = withContext(Dispatchers.Default) {
                    var done = 0
                    parts.mapValues { (key, segments) ->
                        val all = segments.minOf { it.frames.first }..segments.maxOf { it.frames.last }
                        (key.first as VideoSource).findBorders(all, segments.first().effects) { part ->
                            _state.update { it.copy(searching = ((done + part) / parts.size).toFloat()) }
                            isActive
                        }.also { done++ }
                    }
                }
                val sizes = found.values.filterNotNull().map { it.size }.distinct()
                if (sizes.isEmpty()) return@launch _state.update { it.copy(message = "There are no black borders.") }
                changeEffects(frames, only) { s ->
                    val crop = found[Triple(s.source, s.effects.turn, s.effects.mirrored to s.effects.flipped)]
                    if (crop == null) s.effects else s.effects.copy(crop = crop)
                }
                _state.update { it.copy(message = "Black borders are cut off. ${sizes.joinToString()} stays.") }
            } catch (e: EngineException) {
                _state.update { it.copy(message = e.message) }
            } finally {
                _state.update { it.copy(searching = null) }
            }
        }
    }

    /**
     * Lets hidden area [index] of [segment] follow what it covers now, from the shown frame to the end of the segment (F7). Where the
     * tracker is no longer sure, the path stops and the message says so: the area then stays where it was last seen.
     */
    fun followArea(index: Int, segment: Segment, frames: IntRange, only: Footage?) {
        pause()
        val draft = state.value.draft ?: return
        if (searchJob?.isActive == true) return
        val source = segment.source as? VideoSource ?: return
        val here = draft.timeline.sourceFrame(draft.frame).takeIf { it.source == source && it.frame in segment.frames }?.frame ?: return
        val old = segment.effects.hidden.getOrNull(index) ?: return
        val hereUs = source.index.startUs(here)
        searchJob = viewModelScope.launch {
            _state.update { it.copy(searching = 0f, searchingFor = "Following the area…", message = null) }
            try {
                val found = withContext(Dispatchers.Default) {
                    source.follow(here..segment.frames.last, old.at(hereUs)) { part ->
                        _state.update { it.copy(searching = part.toFloat()) }
                        isActive
                    }
                }
                val now = old.copy(path = old.path.filter { it.us < hereUs } + found.path)
                changeEffects(frames, only) { s ->
                    if (s.source != source) s.effects else s.effects.copy(hidden = s.effects.hidden.mapIndexed { j, a -> if (j == index && a == old) now else a })
                }
                // Said as a time of the edit, where the user sees it.
                val lost = found.lostUs?.let { us -> draft.timeline.run { startUs(frameOf(segmentAt(draft.frame), source.index.frameAt(us))) } }
                _state.update { it.copy(message = if (lost == null) "The area follows it to the end of the part." else "Lost it at ${formatTime(lost)}. From there the area stays where it was last seen.") }
            } catch (e: EngineException) {
                _state.update { it.copy(message = e.message) }
            } finally {
                _state.update { it.copy(searching = null) }
            }
        }
    }

    /**
     * Stabilizes these frames, as far as they come from the video [only] (G2): vid.stab examines each video's part first, with
     * progress, and the user can cancel. Until then, nothing changes.
     */
    fun stabilize(frames: IntRange, only: Footage?, how: Steadying) {
        pause()
        val draft = state.value.draft ?: return
        if (searchJob?.isActive == true) return
        val parts = draft.timeline.slice(frames).filter { (only == null || it.source == only) && it.source is VideoSource && it.frames.count() > 1 }.groupBy { it.source }
        if (parts.isEmpty()) return _state.update { it.copy(message = "At least two frames of a video are needed to stabilize.") }
        searchJob = viewModelScope.launch {
            _state.update { it.copy(searching = 0f, searchingFor = "Examining how the camera shakes. The picture is not stabilized yet.", message = null) }
            try {
                val found = withContext(Dispatchers.Default) {
                    var done = 0
                    parts.mapValues { (source, segments) ->
                        (source as VideoSource).examineShake(segments.minOf { it.frames.first }..segments.maxOf { it.frames.last }, how) { part ->
                            _state.update { it.copy(searching = ((done + part) / parts.size).toFloat()) }
                            isActive
                        }.also { done++ }
                    }
                }
                changeEffects(frames, only) { s -> found[s.source]?.let { s.effects.copy(steady = it) } ?: s.effects }
                _state.update { it.copy(message = "The picture is stabilized. " + if (how.zooms) "It is a little larger, so that no edge shows." else "Its edges are filled where it moved.") }
            } catch (e: EngineException) {
                _state.update { it.copy(message = e.message) }
            } finally {
                _state.update { it.copy(searching = null) }
            }
        }
    }

    /** Hidden area [index] stands still again, where it is at the shown frame. */
    fun stopFollowing(index: Int, segment: Segment, frames: IntRange, only: Footage?) {
        val draft = state.value.draft ?: return
        val old = segment.effects.hidden.getOrNull(index) ?: return
        val here = draft.timeline.sourceFrame(draft.frame)
        val still = old.at(if (here.source == segment.source) segment.source.index.startUs(here.frame) else 0)
        changeEffects(frames, only) { s ->
            if (s.source != segment.source) s.effects else s.effects.copy(hidden = s.effects.hidden.mapIndexed { j, a -> if (j == index && a == old) still.copy(how = a.how) else a })
        }
    }

    /** The size of the result, or null if it shall follow the main video. */
    fun chooseSize(size: PictureSize?) = edit { it.copy(canvas = size) }

    /** How many frames the result has in a second, or null if all frames shall keep their times. */
    fun chooseRate(rate: FrameRate?) = edit { it.copy(rate = rate) }

    /** Plays these frames at another speed, as far as they come from the video [only]. With another [toPercent], it changes on the way. */
    fun changeSpeed(frames: IntRange, only: Footage?, percent: Int, toPercent: Int = percent, keepsPitch: Boolean = true) =
        edit { it.withSpeed(frames, only, percent, toPercent, keepsPitch) }

    /** Plays them backwards or forwards, with or without their own sound. */
    fun changeMotion(frames: IntRange, only: Footage?, change: (Motion) -> Motion) = edit { it.withMotion(frames, only) { s -> change(s.motion) } }

    /** Shows the current frame for this long. */
    fun freeze(lengthUs: Long, soundGoesOn: Boolean) {
        val now = state.value.draft ?: return
        val frozen = now.freeze(lengthUs, soundGoesOn)
        if (frozen == null) _state.update { it.copy(message = "The sound can go on only in a part that is played forwards.") }
        else edit { frozen }
    }

    /** Whether HDR gets normal colors. */
    fun chooseSdr(sdr: Boolean) = edit { it.copy(sdr = sdr) }

    // Sound

    fun changeSound(change: (List<SoundTrack>) -> List<SoundTrack>) {
        cancelMeasuring()
        val main = state.value.main ?: return
        val heard = state.value.heardTrack
        pause()
        val history = state.value.history ?: return
        val draft = history.present.withSound(main.source, change)
        // The track the user hears may be at another place now.
        draft.soundTracks(main.source).indexOf(heard).let { at -> if (at >= 0) _state.update { it.copy(heard = at) } }
        edit { draft }
    }

    /** Makes the audio tracks follow the main video again. */
    fun resetSound() {
        cancelMeasuring()
        edit { it.copy(sound = null) }
    }

    /** Lets the user change the volume curve of this track on the timeline, or stops that with null. */
    fun editCurve(track: Int?) {
        if (track != null) hear(track)
        _state.update { it.copy(curving = track != null, pointing = false) }
    }

    /** The volume curve of the track that is heard. */
    fun changeCurve(points: List<CurvePoint>) {
        val at = state.value.heardNumber
        changeSound { tracks -> tracks.changed(at) { it.copy(curve = points) } }
    }

    /** Lets the user hear this track when playing. */
    fun hear(track: Int) {
        val before = state.value.heardTrack
        _state.update { it.copy(heard = track) }
        if (state.value.heardTrack == before) return
        pause()
        playNew()
    }

    /** Adds the audio tracks of these files, which start with the edited video. */
    fun addSounds(uris: List<Uri>) {
        if (uris.isEmpty()) return
        whileOpening {
            val files = loadEach("an audio file", uris) { uri, progress -> sound(uri, progress) }
            if (files.isEmpty()) return@whileOpening
            changeSound { tracks -> files.fold(tracks) { all, f -> all.withAdded(f.source) } }
            val temporary = files.filter { it.temporary }
            if (temporary.isNotEmpty() && state.value.message == null) say(
                "Android lets this app read ${temporary.joinToString { it.name }} only for now. A saved project may ask you to locate it.",
            )
        }
    }

    // Subtitles

    /** Null makes them follow the videos again. */
    fun changeSubtitles(change: (List<SubtitleTrack>) -> List<SubtitleTrack>?) = edit { draft ->
        draft.copy(subtitles = change(draft.subtitleTracks))
    }

    /** Adds this file to the video at the current frame. */
    fun addSubtitles(uri: Uri) {
        val video = state.value.draft?.run { timeline.sourceFrame(frame).source } ?: return
        tryToAdd({ loader.displayName(uri) }) {
            val (name, bytes) = loader.read(uri, SubtitleFile.MOST_BYTES)
            val text = SubtitleFile.decode(bytes)
            val file = SubtitleFile(name, text ?: SubtitleFile.decode(bytes, SubtitleFile.CODINGS.first().first))
            withContext(Dispatchers.IO) { file.info }
            if (text != null) add(file, video) else _state.update { it.copy(unreadSubtitles = UnreadSubtitles(name, bytes, video)) }
        }
    }

    /** What the user chose for [EditorState.unreadSubtitles], or null not to add the file. */
    fun answerCoding(coding: String?) {
        val unread = state.value.unreadSubtitles ?: return
        _state.update { it.copy(unreadSubtitles = null) }
        if (coding != null) tryToAdd({ unread.name }) {
            val file = SubtitleFile(unread.name, SubtitleFile.decode(unread.bytes, coding))
            withContext(Dispatchers.IO) { file.info }
            add(file, unread.video)
        }
    }

    // Captions

    /** Lets the add-on write down what is said in this [track] of the whole edit. Without [language], it finds that out. */
    fun makeCaptions(addOn: FoundAddOn.Ready, track: SoundTrack, language: String?) {
        pause()
        val s = state.value
        val draft = s.draft ?: return
        if (exportState.value.let { it is ExportState.Running && !it.queued }) return say("Wait until the export is done, or stop it.")
        val segments = draft.timeline.segments
        val edit = Edit(s.mainOf(segments).source, segments, ExportMode.Reencode, tracks = listOf(track))
        viewModelScope.launch {
            val (found, words) = exports.alongside("Making", "captions") { progress -> edit.words(getApplication(), addOn, track, language, progress) } ?: return@launch
            // Another project may be open by now. The times are those of the edit as it was heard.
            if (state.value.origin !== s.origin) return@launch
            val captions = draft.captionsFor(words, track)
            if (captions.isEmpty()) return@launch say("The add-on heard nobody speak in this track.")
            edit { now ->
                val names = now.subtitleTracks.mapNotNull { (it.from as? SubtitlesFrom.Added)?.files?.values?.first()?.name }
                val name = generateSequence(1) { it + 1 }.map { if (it == 1) "Captions.srt" else "Captions $it.srt" }.first { it !in names }
                val code = (found ?: language)?.let { runCatching { Locale.forLanguageTag(it).isO3Language }.getOrNull() }.orEmpty().ifEmpty { SoundTrack.UNKNOWN_LANGUAGE }
                val new = SubtitleTrack(SubtitlesFrom.Added(captions.mapValues { SubtitleFile(name, it.value.toSrt()) }), code, isDefault = now.subtitleTracks.none { it.isDefault })
                now.copy(subtitles = now.subtitleTracks + new)
            }
            log.add("Captions: ${words.size} words, ${captions.values.sumOf { it.size }} texts")
            _state.update { it.copy(done = "The captions are ready. Look for wrong words: “More”, “Subtitles…”.") }
        }
    }

    /** Changes the texts of subtitle track [number], also where they are drawn into the picture. */
    fun changeCaptions(number: Int, change: (Timeline, SubtitlesFrom.Added) -> SubtitlesFrom.Added) =
        withTexts(number) { timeline, from ->
            val new = change(timeline, from)
            (if (timeline.draws(from)) timeline.drawing(new, true) else timeline) to new
        }

    /** What is drawn is no longer on at first as a track: a player would show the same texts twice. */
    fun drawCaptions(number: Int, on: Boolean) = withTexts(number, { it.copy(isDefault = it.isDefault && !on) }) { timeline, from -> timeline.drawing(from, on) to from }

    private fun withTexts(number: Int, also: (SubtitleTrack) -> SubtitleTrack = { it }, change: (Timeline, SubtitlesFrom.Added) -> Pair<Timeline, SubtitlesFrom.Added>) {
        val draft = state.value.draft ?: return
        val track = draft.subtitleTracks.getOrNull(number) ?: return
        val from = track.from as? SubtitlesFrom.Added ?: return
        viewModelScope.launch {
            try {
                val (timeline, new) = withContext(Dispatchers.IO) { change(draft.timeline, from) }
                // Unless something else has changed meanwhile, which only a very fast finger could do.
                edit { now ->
                    if (now.timeline != draft.timeline || now.subtitleTracks != draft.subtitleTracks) null
                    else now.copy(timeline = timeline, subtitles = now.subtitleTracks.mapIndexed { i, t -> if (i == number) also(track.copy(from = new)) else t })
                }
            } catch (e: IOException) {
                log.error("Keeping captions", e)
                say("The captions could not be written. Is the storage full?")
            }
        }
    }

    /** Writes the texts of this track in the marked part as an SRT file. */
    fun saveCaptions(number: Int, uri: Uri) {
        val draft = state.value.draft ?: return
        val from = draft.subtitleTracks.getOrNull(number)?.from as? SubtitlesFrom.Added ?: return
        viewModelScope.launch {
            try {
                val name = withContext(Dispatchers.IO) {
                    val start = draft.exportStartUs
                    val srt = draft.timeline.srt(from, start, start + draft.exportSegments.lengthUs).orEmpty()
                    getApplication<App>().contentResolver.openOutputStream(uri, "wt")!!.use { it.write(srt.toByteArray()) }
                    loader.displayName(uri)
                }
                _state.update { it.copy(done = "Saved as $name.") }
            } catch (e: Exception) {
                if (e !is IOException && e !is SecurityException && e !is NullPointerException) throw e
                log.error("Saving captions", e)
                say("The file could not be written.")
            }
        }
    }

    private fun tryToAdd(name: () -> String, work: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Adding subtitles", e)
                say("${name()} was not added. ${explain(e)}")
            }
        }
    }

    private fun add(file: SubtitleFile, video: Footage) = changeSubtitles { all ->
        all + SubtitleTrack(SubtitlesFrom.Added(file, video), Languages.inFileName(file.name), isDefault = all.none { it.isDefault })
    }

    /** Raises or lowers this track so that its highest peak in the exported part is just below the limit. */
    fun normalize(track: Int) {
        pause()
        val s = state.value
        val draft = s.draft ?: return
        val wanted = s.soundTracks.getOrNull(track) ?: return
        if (measureJob?.isActive == true) return
        measureJob = viewModelScope.launch {
            _state.update { it.copy(measuring = 0f, message = null) }
            try {
                val edit = draft.exportSegments.let { part ->
                    Edit(s.mainOf(part).source, part, ExportMode.Reencode, tracks = listOf(wanted), startUs = draft.exportStartUs)
                }
                val peak = withContext(Dispatchers.Default) {
                    Exporter.measure(edit, wanted) { value ->
                        _state.update { it.copy(measuring = value.toFloat()) }
                        isActive
                    }
                }
                edit { it.withSound(s.main!!.source) { all -> all.changed(track) { t -> t.copy(level = Level.Normalized(peak)) } } }
            } catch (e: EngineException) {
                log.error("Measuring", e)
                say(e.message!!)
            } finally {
                _state.update { it.copy(measuring = null) }
            }
        }
    }

    fun cancelMeasuring() {
        measureJob?.cancel()
    }

    private fun look(operation: (Draft) -> Draft) {
        val history = state.value.history ?: return
        show(history.look(operation(history.present)))
    }

    fun undo() = travel { it.undo() }
    fun redo() = travel { it.redo() }

    private fun travel(move: (History) -> History) {
        pause()
        state.value.history?.let { show(move(it)) }
    }

    fun reset() {
        val origin = state.value.origin ?: return
        edit { origin }
    }

    fun copyMarked() = state.value.draft?.markedSegments.orEmpty().let { if (it.isNotEmpty()) keepInClipboard(it) }

    private fun keepInClipboard(parts: List<Segment>) {
        _state.update { it.copy(clipboard = parts) }
        closeUnused()
    }

    fun cutMarked() {
        val marked = state.value.draft?.markedSegments ?: return
        if (deleteMarked()) keepInClipboard(marked)
    }

    fun deleteMarked(): Boolean = edit { it.deleteMarked() }.also { done ->
        if (!done && state.value.draft?.allMarked == true)
            say("The whole video is marked, and at least one frame has to stay. Mark the part to remove first.")
    }

    /** Puts the clipboard in front of the current frame. */
    fun paste() = state.value.clipboard.let { parts -> if (parts.isNotEmpty()) edit { it.insert(parts) } }
    fun pasteAtEnd() = state.value.clipboard.let { parts -> if (parts.isNotEmpty()) edit { it.append(parts) } }

    fun keepMarked() = edit { it.keepMarked() }
    fun moveSegment(places: Int) = edit { it.moveSegment(places) }
    /** Puts a segment in front of frame [at], if that is another place. */
    fun moveSegment(segment: Int, at: Int) = edit { it.moveSegment(segment, at) }

    fun setStart() = look { it.markStart() }
    fun setEnd() = look { it.markEnd() }
    fun markAll() = look { it.markAll() }
    fun mark(markers: Markers) = look { it.copy(markers = markers) }

    /** Gives the current frame this name, or another one. */
    fun nameFrame(name: String) = edit { it.withName(name) }
    fun rename(marker: NamedMarker, name: String) = edit { it.renamed(marker, name) }
    fun removeName(marker: NamedMarker) = edit { it.withoutName(marker) }

    // Moving around

    fun goTo(frame: Int) {
        pause(showFrame = false)
        look { it.goTo(frame) }
    }

    /** Behind the last frame, which is then shown. */
    fun goToEnd() {
        pause(showFrame = false)
        look { it.goToEnd() }
    }

    fun step(frames: Int) {
        state.value.draft?.let { goTo(it.frame + frames) }
    }

    /** Goes to a time as shown on screen, which is rounded to milliseconds. */
    fun goToTime(us: Long) = state.value.draft?.let { goTo(it.timeline.frameAt(us + 500)) }

    fun jump(seconds: Int) {
        // Playing moves on until the button is pressed.
        pause(showFrame = false)
        state.value.draft?.run { goToTime(timeline.startUs(frame) + seconds * 1_000_000L) }
    }

    fun findBlack(backward: Boolean) {
        pause()
        val draft = state.value.draft ?: return
        if (searchJob?.isActive == true) return
        searchJob = viewModelScope.launch {
            _state.update { it.copy(searching = 0f, searchingFor = "Looking for a black frame…", message = null) }
            try {
                val found = withContext(Dispatchers.Default) {
                    draft.timeline.findBlack(draft.frame, backward) { value ->
                        _state.update { it.copy(searching = value.toFloat()) }
                        isActive
                    }
                }
                if (found != null) goTo(found)
                else _state.update {
                    it.copy(message = if (backward) "There is no black frame before this one." else "There is no black frame after this one.")
                }
            } catch (e: EngineException) {
                _state.update { it.copy(message = e.message) }
            } finally {
                _state.update { it.copy(searching = null) }
            }
        }
    }

    /** Looks for scene changes in the marked part, or in all if nothing is marked. */
    fun findScenes() {
        pause()
        val draft = state.value.draft ?: return
        if (searchJob?.isActive == true) return
        searchJob = viewModelScope.launch {
            _state.update { it.copy(searching = 0f, searchingFor = "Looking for scene changes…", message = null) }
            try {
                val found = withContext(Dispatchers.Default) {
                    draft.timeline.findScenes(draft.exportFrames) { value ->
                        _state.update { it.copy(searching = value.toFloat()) }
                        isActive
                    }
                }
                _state.update { it.copy(scenes = found) }
            } catch (e: EngineException) {
                _state.update { it.copy(message = e.message) }
            } finally {
                _state.update { it.copy(searching = null) }
            }
        }
    }

    /** Looks for silent parts of the track that is heard, in the marked part, or in all if nothing is marked. */
    fun findSilences(limitDb: Int, shortestUs: Long, keptUs: Long) {
        pause()
        val s = state.value
        val draft = s.draft ?: return
        val track = s.heardTrack ?: return
        if (searchJob?.isActive == true) return
        searchJob = viewModelScope.launch {
            _state.update { it.copy(searching = 0f, searchingFor = "Looking for silent parts…", message = null, silences = null) }
            try {
                val edit = draft.exportSegments.let { part ->
                    Edit(s.mainOf(part).source, part, ExportMode.Reencode, tracks = listOf(track), startUs = draft.exportStartUs)
                }
                val times = withContext(Dispatchers.Default) {
                    Exporter.silences(edit, track, limitDb, shortestUs, keptUs) { value ->
                        _state.update { it.copy(searching = value.toFloat()) }
                        isActive
                    }
                }
                val start = draft.exportStartUs
                val parts = times.map { draft.framesWithin(it.first + start..it.last + start) }.filter { !it.isEmpty() }
                if (parts.isEmpty()) _state.update { it.copy(message = "There is no silent part of at least ${formatSeconds(shortestUs)} below −${-limitDb} dB.") }
                else _state.update { it.copy(silences = Silences(draft.timeline, parts)) }
            } catch (e: EngineException) {
                _state.update { it.copy(message = e.message) }
            } finally {
                _state.update { it.copy(searching = null) }
            }
        }
    }

    /** Removes the silent parts that were found, as one step, or with false only forgets them. */
    fun useSilences(remove: Boolean) {
        val found = state.value.silences ?: return
        _state.update { it.copy(silences = null) }
        if (remove && found.timeline == state.value.draft?.timeline) edit { it.deleteAll(found.parts) }
    }

    /** Marks these starts of scenes, or none, and forgets what was found. */
    fun useScenes(starts: List<Int>) {
        _state.update { it.copy(scenes = null) }
        if (starts.isNotEmpty()) edit { it.withScenes(starts) }
    }

    fun cancelSearch() {
        searchJob?.cancel()
    }

    fun previousKeyframe() = state.value.draft?.run { timeline.keyframeBefore(frame) }?.let(::goTo)
    fun nextKeyframe() = state.value.draft?.run { timeline.keyframeAfter(frame) }?.let(::goTo)

    /** Whether the user looks at a part of the picture, so that every pixel counts. */
    private var detail = false

    fun showDetail(on: Boolean) {
        if (detail == on) return
        detail = on
        state.value.pictureFrame?.let(wantedFrame::trySend)
    }

    private suspend fun showFrame(frame: SourceFrame) {
        // The video may have been closed since this frame was asked for.
        if (frame.source !in state.value.videos || frame.mix?.let { it.other.source in state.value.videos } == false || frame.finish?.let { it.output.main in state.value.videos } == false) return
        try {
            val picture = stills.render(frame, detail)
            _state.update { it.copy(picture = picture, pictureFrame = frame, pictureProblem = null) }
        } catch (e: EngineException) {
            log.error("Showing a frame", e)
            // Another frame in its place would be mistaken for it.
            _state.update { it.copy(picture = null, pictureFrame = frame, pictureProblem = e.message) }
        }
    }

    /** Gives the segments [to] the effects of these [kinds] that segment [from] has (G1). */
    fun copyEffects(from: Int, to: Set<Int>, kinds: Set<String>) = edit { draft ->
        val segments = draft.timeline.segments
        val source = segments.getOrNull(from) ?: return@edit null
        draft.copy(timeline = Timeline.of(segments.mapIndexed { i, s -> if (i in to && i != from) s.copy(effects = s.withEffectsOf(source, kinds)) else s }))
    }

    /** Shows the current frame without its effects, or with them again (G1: before and after with one tap). */
    fun toggleBefore() {
        if (state.value.playing || state.value.adjusting != null) return
        _state.update { it.copy(showsBefore = !it.showsBefore) }
        state.value.wantedPicture?.let { wantedFrame.trySend(it) }
    }

    // Playing

    fun togglePlay() {
        val s = state.value
        val draft = s.draft ?: return
        if (s.playing) return pause()
        adjust(null)
        val from = if (draft.frame >= draft.timeline.lastFrame) 0 else draft.frame
        look { it.goTo(from) }
        _state.update { it.copy(playing = true) }
        editPlayer.playFrom(from)
        viewModelScope.launch {
            while (state.value.playing) {
                followPlayer()
                timeRecording()
                delay(33)
            }
        }
    }

    /** Moves the current frame along without decoding a still for it. */
    private fun followPlayer() = _state.update { s ->
        val history = s.history
        if (!s.playing || history == null) s else s.copy(history = history.look(history.present.run { if (editPlayer.ended) goToEnd() else goTo(editPlayer.frame()) }))
    }

    /** Without [showFrame], the caller has to go to some frame next. */
    fun pause(showFrame: Boolean = true) {
        if (!state.value.playing) return finishRecording()
        followPlayer()
        editPlayer.pause()
        _state.update { it.copy(playing = false) }
        finishRecording()
        val draft = state.value.draft
        if (showFrame && draft != null) wantedFrame.trySend(state.value.wantedPicture!!) else pictureIsOld = true
    }

    // Exporting

    /** Queues the marked part of [draft], which is made of the open files, with the choices that [edit] holds. */
    fun export(edit: Edit, container: Container, draft: Draft? = state.value.draft) {
        val choices = state.value.export.copy(
            container = container, sound = edit.sound, name = state.value.exportName ?: return, look = edit.look,
            leaveOut = edit.extras.leaveOut, chapters = edit.extras.chapters.isNotEmpty(), video = edit.video,
        )
        val project = currentProject(choices, draft?.copy(sound = edit.tracks)) ?: return
        enqueue(QueuedJob("${choices.name}.${container.extension}", project.toJson(), edit.mode, phoneDecoder = edit.phoneDecoder))
    }

    /** Saves only the audio track number [track] of this edit. */
    fun exportSound(edit: Edit, track: Int, container: SoundContainer) {
        val choices = state.value.export.copy(name = "${state.value.exportName ?: return}_audio")
        val project = currentProject(choices) ?: return
        enqueue(QueuedJob("${choices.name}.${container.extension}", project.toJson(), mode = null, track = track, sound = container))
    }

    private fun enqueue(job: QueuedJob) {
        val wasBusy = exports.isRunning
        try {
            exports.enqueue(job)
        } catch (e: IOException) {
            log.error("Adding a job", e)
            return say("The export could not be added, as the list of exports could not be written. Is the storage full?")
        }
        val addresses = job.parsed.run { sources.map { it.uri } + sounds.map { it.uri } }
        val temporary = state.value.run { (videos.values + sounds.values).filter { it.temporary && it.uri.toString() in addresses }.map { it.name }.distinct() }
        // Only an export that waits needs the warning: it stays over the buttons until it is closed.
        if (!wasBusy) return
        if (temporary.isNotEmpty()) say(
            "Android lets this app read ${temporary.joinToString()} only for now, because another app shared it. " +
                "If the app is closed before the export is done, you have to choose the file again.",
        ) else _state.update { it.copy(done = "Added to the queue.") }
    }

    fun tryInSoftware(id: Long) = exports.tryInSoftware(id)

    /** Lets the queue run although the phone is hot or its battery low. */
    fun goOnAnyway() = exports.guard.overrule()

    val jobs: StateFlow<List<QueuedJob>> = exports.queue.jobs
    val busy: StateFlow<ExportState.Running?> = exports.busy

    fun showQueue(on: Boolean) = _state.update { it.copy(showsQueue = on) }

    fun removeJob(id: Long) = exports.remove(id)

    fun tryAgain(id: Long) = exports.tryAgain(id)

    fun clearFinished() = jobs.value.filter { it.state == JobState.Done }.forEach { exports.remove(it.id) }

    fun pauseWhenHot(on: Boolean) {
        change { it.copy(pauseWhenHot = on) }
        exports.guard.recheck()
    }

    /** [uri] is the file, or the folder of pictures, that job [id] misses. */
    fun relink(id: Long, uri: Uri) {
        val missing = exports.queue[id]?.missing?.let(Uri::parse) ?: return
        val address = Photo.of(missing)?.let { Photo(uri, it.frames).address } ?: ImageSeries.of(missing)?.copy(folder = uri)?.uri ?: uri
        viewModelScope.launch { exports.relink(id, address)?.let(::say) }
    }

    fun view(context: Context, job: QueuedJob) {
        val uri = Uri.parse(job.output ?: return)
        val saved = ExportState.Saved("${job.folder}/${job.saved}", null, uri, context.contentResolver.getType(uri) ?: "*/*")
        if (!context.view(saved)) cannotView(saved)
    }

    /** Saves something else than a video or sound. */
    fun save(job: ExportJob) = exports.start(job)

    fun saveCurrentFrame(format: PictureFormat) {
        state.value.run { draft?.run { save(ExportJob.Pictures(listOf(timeline.sourceFrame(frame, outputFor(format), layers)), frame, exportName!!, format)) } }
    }

    /** Shows this export beside its original. */
    fun compare(saved: ExportState.Saved) = whileOpening {
        val (edit, container) = saved.encoded?.let(state.value::exportOf) ?: return@whileOpening
        var opened: OpenVideo? = null
        val result = try {
            loader.load(saved.uri, { p -> _state.update { it.copy(opening = p) } }) { opened = it }.source
        } catch (e: CancellationException) {
            opened?.source?.close()
            throw e
        } catch (e: Exception) {
            log.error("Opening an export", e)
            return@whileOpening say(explain(e))
        }
        val original = Timeline.ofExport(edit.segments)
        if (state.value.canCompare(saved) && result.index.count == original.frameCount) {
            _state.update { it.copy(comparison = Comparison(original, edit.main, if (container.storesLook) edit.look else Look(), result, edit.output, edit.layers)) }
        } else {
            result.close()
            say("The saved file or its original has changed since, so they cannot be compared.")
        }
    }

    fun endComparison() {
        val result = state.value.comparison?.result ?: return
        _state.update { it.copy(comparison = null) }
        comparedStills.clear { result.close() }
    }

    /** Only for the main thread, on which comparisons also end. */
    suspend fun compared(comparison: Comparison, frame: Int, detail: Boolean) =
        comparison.frame(frame, comparedStills, detail) { state.value.comparison === comparison }

    fun cancelExport() = exports.cancel(exportState.value)
    fun dismissExport() = exports.dismiss()

    fun dismissMessage() = _state.update { it.copy(message = null, done = null) }

    override fun onCleared() {
        batch.clear()
        editPlayer.release()
        endComparison()
        state.value.videos.values.forEach { close(it.source) }
        state.value.sounds.values.forEach { close(it.source) }
        art.close { stills.close { comparedStills.close() } }
    }
}

/** How long a picture or text is seen when it is added. */
private const val NEW_LAYER_US = 5_000_000L
