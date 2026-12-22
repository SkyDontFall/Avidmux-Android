// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import app.avidmuxport.engine.Container
import app.avidmuxport.engine.Draft
import app.avidmuxport.engine.Edit
import app.avidmuxport.engine.EngineException
import app.avidmuxport.engine.ExportChoices
import app.avidmuxport.engine.Footage
import app.avidmuxport.engine.History
import app.avidmuxport.engine.Project
import app.avidmuxport.engine.ProjectSource
import app.avidmuxport.engine.Segment
import app.avidmuxport.engine.SourceFrame
import app.avidmuxport.engine.Timeline
import app.avidmuxport.engine.VideoSource
import app.avidmuxport.engine.findBlack
import app.avidmuxport.engine.whole
import java.io.IOException
import java.util.concurrent.CancellationException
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
    val clipboard: List<Segment> = emptyList(),
    /** 0..1 while looking for a black frame, else null. */
    val searching: Float? = null,
    /** 0..1 while files are being read, else null. */
    val opening: Float? = null,
    val picture: Bitmap? = null,
    /** What [picture] shows; it trails the current frame while decoding. */
    val pictureFrame: SourceFrame? = null,
    val playing: Boolean = false,
    /** Videos this phone cannot play. */
    val unplayable: Set<Footage> = emptySet(),
    /** The phone cannot decode the sound, so playing is silent. */
    val silentPlayback: Boolean = false,
    val message: String? = null,
    val export: ExportChoices = ExportChoices(),
    /** Where the edit is saved as a project, if it is. */
    val projectFile: ProjectFile? = null,
    /** The edit from before the app was stopped, which the user has neither continued nor discarded yet. */
    val lastSession: Session? = null,
    val recents: List<Recent> = emptyList(),
    /** A video of the project being opened that the user has to locate. */
    val missing: MissingVideo? = null,
    /** Videos waiting for the user to say whether they may replace the current edit. */
    val received: List<Uri> = emptyList(),
) {
    val draft: Draft? get() = history?.present

    /** The video that sets size, colors and sound format of the result: the first one opened, while it is in use. */
    val main: OpenVideo? get() = draft?.let { mainOf(it.timeline.segments) }

    fun mainOf(segments: List<Segment>): OpenVideo {
        val first = origin?.timeline?.segments?.first()?.source
        return videos.getValue(segments.find { it.source == first }?.source ?: segments.first().source)
    }

    val hasUnsavedEdits: Boolean
        get() = draft?.timeline != saved?.timeline || draft?.marked != saved?.marked

    val playbackProblem: OpenVideo?
        get() = draft?.timeline?.segments?.firstOrNull { it.source in unplayable }?.let { videos[it.source] }
}

/** [problem] says what is wrong with it. */
class MissingVideo(val name: String, val problem: String) {
    val answer = CompletableDeferred<Uri?>()
}

class EditorViewModel(app: Application) : AndroidViewModel(app) {
    private val _state = MutableStateFlow(EditorState())
    val state: StateFlow<EditorState> = _state.asStateFlow()

    private val loader = VideoLoader(app)
    private val store = ProjectStore(app)
    private val log = (app as App).log
    private val stills = Stills()
    private val wantedFrame = Channel<SourceFrame>(Channel.CONFLATED)
    private var openJob: Job? = null
    private var searchJob: Job? = null
    private var begun = false

    /** The picture is still the one from before playing. */
    private var pictureIsOld = false

    private val exports = (app as App).exports
    val exportState: StateFlow<ExportState> = exports.state

    private val editPlayer = EditPlayer(app, object : EditPlayer.Listener {
        override fun uriOf(source: Footage): Uri = state.value.videos.getValue(source).uri
        override fun onEnded() = pause()
        override fun onUnplayable(source: Footage) {
            pause()
            if (source !in state.value.unplayable) log.add("This phone cannot play: ${source.info.summary}")
            _state.update { it.copy(unplayable = it.unplayable + source) }
        }
        override fun onSilent(silent: Boolean) = _state.update { it.copy(silentPlayback = silent) }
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
            Received.Replace -> {
                discardSession()
                replaceWith(uris)
            }
            Received.Append -> append(uris)
            Received.Ignore -> {}
        }
    }

    private fun replaceWith(uris: List<Uri>) = whileOpening {
        val project = try {
            if (uris.size == 1) withContext(Dispatchers.IO) { store.read(uris[0]) } else null
        } catch (e: Exception) {
            log.error("Opening a file", e)
            return@whileOpening say(explain(e))
        }
        if (project != null) {
            openProject(project, ProjectFile(uris[0], loader.displayName(uris[0])), unsaved = false)
        } else {
            val parts = loadAll(uris)
            if (parts.isNotEmpty()) startWith(Draft(Timeline.of(parts)))
        }
    }

    /** Shows this as a new edit. [origin] is what "reset" goes back to. */
    private fun startWith(
        draft: Draft, origin: Draft = draft, saved: Draft? = draft, file: ProjectFile? = null, export: ExportChoices = ExportChoices(),
    ) {
        _state.update {
            it.copy(
                history = null, origin = origin, saved = saved, projectFile = file, export = export, picture = null, pictureFrame = null,
            )
        }
        show(History(draft))
    }

    fun append(uris: List<Uri>) = add(uris) { draft, parts -> draft.append(parts) }

    /** Puts files in front of the current frame. */
    fun insert(uris: List<Uri>) = add(uris) { draft, parts -> draft.insert(parts) }

    private fun add(uris: List<Uri>, change: (Draft, List<Segment>) -> Draft) {
        if (uris.isNotEmpty()) whileOpening {
            val parts = loadAll(uris)
            if (parts.isNotEmpty()) edit { change(it, parts) }
        }
    }

    private fun say(message: String) = _state.update { it.copy(message = message) }

    /** Runs [work] with the progress bar shown, after any earlier opening has stopped. */
    private fun whileOpening(work: suspend () -> Unit) {
        pause()
        cancelSearch()
        val before = openJob
        openJob = viewModelScope.launch {
            // It closes what it opened when it ends.
            before?.cancelAndJoin()
            exports.dismiss()
            _state.update { it.copy(opening = 0f, message = null) }
            try {
                work()
            } finally {
                _state.update { it.copy(opening = null, missing = null) }
                closeUnused()
            }
        }
    }

    /** Opens files one after the other. Says which ones failed and returns the others. */
    private suspend fun loadAll(uris: List<Uri>): List<Segment> {
        val parts = mutableListOf<Segment>()
        val problems = mutableListOf<String>()
        for ((i, uri) in uris.withIndex()) {
            try {
                parts += video(uri) { p -> _state.update { it.copy(opening = (i + p) / uris.size) } }.source.whole()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Opening a video", e)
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
                if (!it.temporary) remember(Recent(uri, it.name, isProject = false))
            }

    private fun remember(recent: Recent) = _state.update { it.copy(recents = store.addRecent(recent)) }

    fun clearRecents() {
        store.clearRecents()
        _state.update { it.copy(recents = emptyList()) }
    }

    fun cancelOpening() {
        openJob?.cancel()
    }

    /** Closes videos that neither the edit, nor undo and redo, nor the clipboard need. */
    private fun closeUnused() {
        val s = state.value
        val needed = s.history?.sources.orEmpty() + s.clipboard.map { it.source } +
            s.origin?.timeline?.segments.orEmpty().map { it.source }
        val unused = s.videos.values.filter { it.source !in needed }
        if (unused.isEmpty()) return
        _state.update { it.copy(videos = it.videos - unused.map { v -> v.source }.toSet()) }
        unused.forEach { close(it.source) }
    }

    private fun close(source: VideoSource) = stills.release(source) { exports.closeWhenIdle(source) }

    // Projects

    /** Opens every video of the project, asking for the ones that are gone or no longer the same. */
    private suspend fun openProject(project: Project, file: ProjectFile?, unsaved: Boolean) {
        val videos = mutableListOf<OpenVideo>()
        for ((i, wanted) in project.sources.withIndex()) {
            var uri = Uri.parse(wanted.uri)
            var located = false
            while (true) {
                var problem: String? = null
                try {
                    val found = video(uri) { p -> _state.update { it.copy(opening = (i + p) / project.sources.size) } }
                    if (found.size == wanted.size && found.source.index.count == wanted.frames) {
                        videos += found
                        break
                    }
                    problem = if (!located) "${wanted.name} has changed since the project was saved."
                    else "${found.name} is not the same video: it has " +
                        if (found.source.index.count != wanted.frames) "${found.source.index.count} frames instead of ${wanted.frames}."
                        else "another file size."
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.error("Opening a video of a project", e)
                    problem = "${if (located) "That file" else wanted.name} could not be opened. ${explain(e)}"
                }
                val question = MissingVideo(wanted.name, problem)
                _state.update { it.copy(missing = question) }
                uri = question.answer.await() ?: return
                located = true
                _state.update { it.copy(missing = null) }
            }
        }
        val sources = videos.map { it.source }
        val draft = project.toDraft(sources)
        startWith(draft, Draft(Timeline.of(sources.map { it.whole() })), draft.takeIf { !unsaved }, file, project.export)
        if (file != null) remember(Recent(file.uri, file.name, isProject = true))
    }

    /** Null means the user gives up on opening the project. */
    fun locate(uri: Uri?) {
        state.value.missing?.answer?.complete(uri)
    }

    private fun currentProject(): Project? = state.value.run {
        val draft = draft ?: return null
        Project.of(draft, main!!.source, export) { source ->
            videos.getValue(source).run { ProjectSource(uri.toString(), name, size, source.index.count) }
        }
    }

    /** Saves to [uri], or where the project was saved before. */
    fun saveProject(uri: Uri? = null) {
        val target = uri ?: state.value.projectFile?.uri ?: return
        val project = currentProject() ?: return
        val draft = state.value.draft
        viewModelScope.launch {
            try {
                val name = withContext(Dispatchers.IO) {
                    store.write(project, target)
                    loader.displayName(target)
                }
                _state.update { it.copy(projectFile = ProjectFile(target, name), saved = draft) }
                remember(Recent(target, name, isProject = true))
                val temporary = state.value.run { project.sources.mapNotNull { s -> videos.values.find { it.uri.toString() == s.uri && it.temporary } } }
                say(
                    "Saved as $name." + if (temporary.isEmpty()) "" else " Android lets this app read " +
                        temporary.joinToString { it.name } + " only for now, because another app shared it. When you open the project " +
                        "later, you may have to locate it. To avoid that, open the video from your files instead.",
                )
            } catch (e: Exception) {
                log.error("Saving a project", e)
                if (e is IOException || e is SecurityException || e is IllegalArgumentException)
                    say("The project could not be saved there. Choose another place with \"Save project as\".")
                else throw e
            }
        }
    }

    fun choose(export: ExportChoices) = _state.update { it.copy(export = export) }

    /** Keeps the edit in a file, in case the app crashes or Android stops it. */
    private suspend fun keepSession() = state
        .map { s -> if (s.lastSession != null || s.opening != null) null else s.copy(picture = null, pictureFrame = null, message = null) }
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
        _state.update { it.copy(history = history) }
        val now = history.present
        if (now.timeline != before?.timeline) editPlayer.show(now.timeline)
        if (now.timeline != before?.timeline || now.frame != before.frame || pictureIsOld) {
            pictureIsOld = false
            wantedFrame.trySend(now.timeline.sourceFrame(now.frame))
        }
    }

    /** Changes the timeline. [operation] returns null if it is not possible. */
    private fun edit(operation: (Draft) -> Draft?): Boolean {
        pause()
        val history = state.value.history ?: return false
        show(history.edit(operation(history.present) ?: return false))
        closeUnused()
        return true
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

    fun copyMarked() = keepInClipboard(state.value.draft?.markedSegments.orEmpty())

    private fun keepInClipboard(parts: List<Segment>) {
        _state.update { it.copy(clipboard = parts) }
        closeUnused()
    }

    fun cutMarked() {
        val marked = state.value.draft?.markedSegments ?: return
        if (deleteMarked()) keepInClipboard(marked)
    }

    fun deleteMarked(): Boolean = edit { it.deleteMarked() }.also { done ->
        if (!done) _state.update {
            it.copy(message = "The whole video is marked, and at least one frame has to stay. Mark the part to remove first.")
        }
    }

    /** Puts the clipboard in front of the current frame. */
    fun paste() = state.value.clipboard.let { parts -> if (parts.isNotEmpty()) edit { it.insert(parts) } }
    fun pasteAtEnd() = state.value.clipboard.let { parts -> if (parts.isNotEmpty()) edit { it.append(parts) } }

    fun keepMarked() = edit { it.keepMarked() }
    fun moveSegment(places: Int) = edit { it.moveSegment(places) }

    fun setStart() = look { it.markStart() }
    fun setEnd() = look { it.markEnd() }
    fun markAll() = look { it.markAll() }

    // Moving around

    fun goTo(frame: Int) {
        pause(showFrame = false)
        look { it.goTo(frame) }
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
            _state.update { it.copy(searching = 0f, message = null) }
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

    fun cancelSearch() {
        searchJob?.cancel()
    }

    fun previousKeyframe() = state.value.draft?.run { timeline.keyframeBefore(frame) }?.let(::goTo)
    fun nextKeyframe() = state.value.draft?.run { timeline.keyframeAfter(frame) }?.let(::goTo)

    private suspend fun showFrame(frame: SourceFrame) {
        // The video may have been closed since this frame was asked for.
        if (frame.source !in state.value.videos) return
        try {
            val picture = stills.render(frame)
            _state.update { it.copy(picture = picture, pictureFrame = frame) }
        } catch (e: EngineException) {
            log.error("Showing a frame", e)
            _state.update { it.copy(message = e.message) }
        }
    }

    // Playing

    fun togglePlay() {
        val s = state.value
        val draft = s.draft ?: return
        if (s.playing) return pause()
        val from = if (draft.frame >= draft.timeline.lastFrame) 0 else draft.frame
        look { it.goTo(from) }
        _state.update { it.copy(playing = true) }
        editPlayer.playFrom(from)
        viewModelScope.launch {
            while (state.value.playing) {
                followPlayer()
                delay(33)
            }
        }
    }

    /** Moves the current frame along without decoding a still for it. */
    private fun followPlayer() = _state.update { s ->
        val history = s.history
        if (!s.playing || history == null) s else s.copy(history = history.look(history.present.goTo(editPlayer.frame())))
    }

    /** Without [showFrame], the caller has to go to some frame next. */
    fun pause(showFrame: Boolean = true) {
        if (!state.value.playing) return
        followPlayer()
        editPlayer.pause()
        _state.update { it.copy(playing = false) }
        val draft = state.value.draft
        if (showFrame && draft != null) wantedFrame.trySend(draft.timeline.sourceFrame(draft.frame)) else pictureIsOld = true
    }

    // Exporting

    fun export(edit: Edit, container: Container) {
        exports.start(ExportJob.Video(edit, container, "${baseName() ?: return}_edit"))
    }

    /** Saves these frames of the edited video as pictures. */
    fun savePictures(frames: IntRange, format: PictureFormat) {
        val timeline = state.value.draft?.timeline ?: return
        exports.start(ExportJob.Pictures(frames.map(timeline::sourceFrame), frames.first, baseName() ?: return, format))
    }

    fun saveCurrentFrame(format: PictureFormat) = state.value.draft?.run { savePictures(frame..frame, format) }

    private fun baseName(): String? = state.value.main?.name?.substringBeforeLast('.')

    fun cancelExport() = exports.cancel()
    fun dismissExport() = exports.dismiss()

    fun dismissMessage() = _state.update { it.copy(message = null) }

    override fun onCleared() {
        editPlayer.release()
        state.value.videos.values.forEach { close(it.source) }
        stills.close()
    }
}
