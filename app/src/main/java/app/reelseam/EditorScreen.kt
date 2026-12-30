// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.reelseam.engine.Draft
import app.reelseam.engine.OutputPicture
import app.reelseam.engine.VideoInfo

/** Room for a row of seven icons. */
private val SideWidth = 344.dp

/** The controls of an upright screen never get more than this part of it by themselves, even with large text. */
private const val MAX_CONTROLS = 0.62f

@Composable
fun EditorScreen(model: EditorViewModel) {
    var about by rememberSaveable { mutableStateOf(false) }
    val state by model.state.collectAsStateWithLifecycle()
    if (about) {
        // Another app can hand over a video meanwhile. Then the user has to see it, or the question or message about it.
        val shown = state.origin to state.message
        val before = remember { shown }
        val asked = state.received.isNotEmpty()
        LaunchedEffect(shown, asked) { if (asked || shown != before) about = false }
        return AboutScreen { about = false }
    }
    val onPicked = { picking: Picking, uris: List<Uri> ->
        when (picking) {
            Picking.Open -> model.open(uris)
            Picking.AddAtEnd -> model.append(uris)
            Picking.AddBefore -> model.insert(uris)
        }
    }
    WithMediaPicker(edit = state.origin, model::pause, onPicked) {
        WithImagePicker(edit = state.origin, model::pause, onPicked) { Editor(state, model) { about = true } }
    }
}

@Composable
private fun Editor(state: EditorState, model: EditorViewModel, onAbout: () -> Unit) {
    val settings by model.settings.collectAsStateWithLifecycle()
    val zoom = remember { mutableStateOf(PictureZoom()) }
    LaunchedEffect(state.origin) { zoom.value = PictureZoom() }
    LaunchedEffect(zoom.value.isZoomed) { model.showDetail(zoom.value.isZoomed) }
    val timelineZoom = remember(state.origin, state.draft == null) { state.draft?.let { TimelineZoom(it.timeline) } }
    // The height that all controls would take on an upright screen, in pixels.
    val needed = remember { mutableIntStateOf(Int.MAX_VALUE) }
    var fullScreen by rememberSaveable { mutableStateOf(false) }

    // They keep their open sheets, dialogs and file choosers when turning the phone moves them to another place.
    val bar = remember(model) { movableContentOf<EditorState> { TopBar(it, model, onAbout) } }
    val picture = remember(model) {
        movableContentOf<EditorState, Modifier, (() -> Unit)?, (() -> Unit)?> { s, modifier, onTap, onFullScreen ->
            Picture(
                s, model.player, zoom, modifier, onTap, onFullScreen, model::setPart, model::addDrawing, model::toggleBefore,
                model::changeLayer, model::split, { model.settings.value.snap },
            )
        }
    }
    val side = remember(model) {
        movableContentOf<EditorState, TimelineZoom?, Boolean, Boolean> { s, z, wide, fill -> Side(s, z, model, wide, fill, needed) { if (wide) bar(s) } }
    }
    if (state.received.isNotEmpty()) ReceivedQuestion(state.received.size, state.draft != null, model::answerReceived)
    state.missing?.let { LocateQuestion(it, model::locate) }
    if (state.showsQueue) QueueSheet(model) { model.showQueue(false) }
    if (state.showsBatch) BatchSheet(model, state.draft) { model.showBatch(false) }
    state.comparison?.let { return CompareScreen(it, { frame, detail -> model.compared(it, frame, detail) }, model::endComparison) }
    val draft = state.draft
    if (fullScreen && draft != null && timelineZoom != null) return FullScreen(state, draft, settings, timelineZoom, model, { fullScreen = false }) { modifier, onTap ->
        picture(state, modifier, onTap, null)
    }
    val onFullScreen = if (draft == null) null else ({ fullScreen = true })
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        val screen = LocalConfiguration.current
        BoxWithConstraints(Modifier.safeDrawingPadding()) {
            val width = maxWidth
            val height = maxHeight
            if (screen.screenWidthDp > screen.screenHeightDp) {
                val own = 1 - (SideWidth.coerceAtMost(width / 2) + HandleRoom) / width
                val size = rememberPictureSize(settings.pictureWidth, own, listOf(0.3f, 0.4f, 0.5f), 0.25f..own) { new -> model.change { it.copy(pictureWidth = new) } }
                Row {
                    picture(state, Modifier.width(width * size.share).fillMaxHeight(), null, onFullScreen)
                    SizeHandle(size, wide = true, width)
                    Box(Modifier.weight(1f).fillMaxHeight()) { side(state, timelineZoom, true, true) }
                }
            } else {
                var top by remember { mutableIntStateOf(0) }
                val controls = with(LocalDensity.current) { needed.intValue.toDp() }.coerceAtMost(screen.screenHeightDp.dp * MAX_CONTROLS)
                val own = 1 - (with(LocalDensity.current) { top.toDp() } + HandleRoom + controls) / height
                val size = rememberPictureSize(settings.pictureHeight, own, listOf(0.25f, 0.4f, 0.55f, 0.7f), 0.2f..0.75f) { new -> model.change { it.copy(pictureHeight = new) } }
                Column {
                    Box(Modifier.onSizeChanged { top = it.height }) { bar(state) }
                    // By itself, the picture takes what the controls leave.
                    picture(state, (if (size.isOwn) Modifier.weight(1f) else Modifier.height(height * size.share)).fillMaxWidth(), null, onFullScreen)
                    SizeHandle(size, wide = false, height)
                    Box(if (size.isOwn) Modifier else Modifier.weight(1f)) { side(state, timelineZoom, false, !size.isOwn) }
                }
            }
        }
    }
}

/**
 * The controls, with what lies over them: the "Go to…" panel and messages. Those change neither the height of the
 * controls nor the size of the picture. The controls can be scrolled out from under a message.
 */
@Composable
private fun Side(
    state: EditorState, zoom: TimelineZoom?, model: EditorViewModel, wide: Boolean, fill: Boolean, needed: MutableIntState, top: @Composable () -> Unit,
) {
    val export by model.exportState.collectAsStateWithLifecycle()
    val settings by model.settings.collectAsStateWithLifecycle()
    val draft = state.draft
    var panel by rememberSaveable { mutableStateOf<Panel?>(null) }
    var problemSeen by rememberSaveable { mutableStateOf<String?>(null) }
    val problem = when {
        state.playbackProblem != null ->
            "This phone cannot play ${state.playbackProblem?.name}. Stepping and editing still work with still frames."
        state.soundProblem != null -> "Playing has no sound: ${state.soundProblem} Exports are not affected by that."
        else -> null
    }
    // The height of the messages, in pixels.
    var over by remember { mutableIntStateOf(0) }
    val underMessages = Modifier.layout { content, constraints ->
        val placed = content.measure(constraints)
        layout(placed.width, placed.height + over) { placed.place(0, 0) }
    }
    val height = if (fill) Modifier.fillMaxHeight() else Modifier.heightIn(
        max = with(LocalDensity.current) { needed.intValue.toDp() }.coerceAtMost(LocalConfiguration.current.screenHeightDp.dp * MAX_CONTROLS),
    )
    AskForNotifications(export is ExportState.Running)
    BackHandler(panel != null && draft != null) { panel = null }
    Box(Modifier.fillMaxWidth().then(height)) {
        val covered = panel != null && draft != null
        Column(
            (if (covered) Modifier.clearAndSetSemantics {} else Modifier)
                .verticalScroll(rememberScrollState()).then(underMessages).onSizeChanged { needed.intValue = it.height },
        ) {
            top()
            Controls(state, zoom, export, settings, model, if (wide) 4.dp else 12.dp, { problemSeen = null }) { panel = it }
        }
        if (covered) Surface(Modifier.matchParentSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.verticalScroll(rememberScrollState()).then(underMessages)) {
                when (panel) {
                    Panel.GoTo -> GoToPanel(state, draft, model) { panel = null }
                    Panel.Layers -> LayersPanel(state, draft, model) { panel = null }
                    else -> EffectsPanel(state, draft, model) { panel = null }
                }
            }
        }
        Messages(
            state, export, problem.takeIf { it != problemSeen }, { problemSeen = problem }, model,
            Modifier.align(Alignment.BottomCenter).onSizeChanged { over = it.height },
        )
    }
    state.searching?.let { progress ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(state.searchingFor) },
            text = { LinearProgressIndicator({ progress }, Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(model::cancelSearch) { Text("Cancel") } },
        )
    }
}

@Composable
private fun TopBar(state: EditorState, model: EditorViewModel, onAbout: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                state.projectFile?.name ?: state.main?.name ?: "ReelSeam", maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                style = MaterialTheme.typography.titleMedium,
            )
            state.main?.source?.info?.let {
                Text(
                    "${if (it.isImages && it.codec == "mjpeg") "JPEG" else codecLabel(it.codec)}  ${it.width}×${it.height}  ${it.bitDepth}-bit" + if (it.isHdr) " HDR" else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val jobs by model.jobs.collectAsStateWithLifecycle()
        if (jobs.isNotEmpty()) IconButton({ model.showQueue(true) }) { Icon(painterResource(R.drawable.ic_export), "Exports") }
        IconButton(onAbout) { Icon(painterResource(R.drawable.ic_info), "About and licenses") }
        if (state.draft != null) SaveProjectButton(state, model)
        if (state.draft != null) OpenButton(state, model) { onClick -> FilledTonalButton(onClick) { Text("Open") } }
    }
}

/** Offers the app's own list, the gallery and the file browser; only the last one shows every MKV, AVI and TS file. */
@Composable
private fun OpenButton(state: EditorState, model: EditorViewModel, button: @Composable (onClick: () -> Unit) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val onPicked = { uri: Uri -> model.open(listOf(uri)) }
    var photos by rememberSaveable { mutableStateOf<ArrayList<Uri>?>(null) }
    val pictures = rememberLauncherForActivityResult(OpenMultipleDocuments()) { if (it.isNotEmpty()) photos = ArrayList(it) }
    photos?.let { SlideshowSheet(it, state, model) { photos = null } }
    val collected = rememberLauncherForActivityResult(OpenDocumentTree()) { it?.let(onPicked) }
    var earlier by rememberSaveable { mutableStateOf(false) }
    if (earlier) VersionsSheet(model.versions, { earlier = false; model.open(listOf(it.uri)) }) { earlier = false }
    val list = LocalMediaPicker.current
    val images = LocalImagePicker.current
    val gallery = rememberLauncherForActivityResult(PickVisualMedia()) { it?.let(onPicked) }
    val files = rememberLauncherForActivityResult(OpenDocument()) { it?.let(onPicked) }
    Box {
        button { menu = true }
        DropdownMenu(menu, onDismissRequest = { menu = false }) {
            if (list != null) DropdownMenuItem(text = { Text("From this phone's videos") }, onClick = { menu = false; list(Picking.Open) })
            DropdownMenuItem(text = { Text("From gallery") }, onClick = {
                menu = false
                gallery.launch(PickVisualMediaRequest(PickVisualMedia.VideoOnly))
            })
            DropdownMenuItem(text = { Text("From files (projects, MKV, AVI…)") }, onClick = {
                menu = false
                files.launch(arrayOf("*/*"))
            })
            DropdownMenuItem(text = { Text("Image sequence from a folder…") }, onClick = { menu = false; images(Picking.Open) })
            DropdownMenuItem(text = { Text("Slideshow from photos…") }, onClick = { menu = false; pictures.launch(arrayOf("image/jpeg", "image/png", "image/webp")) })
            DropdownMenuItem(text = { Text("Earlier versions of edits…") }, onClick = { menu = false; earlier = true })
            DropdownMenuItem(text = { Text("A collected project, from its folder…") }, onClick = { menu = false; collected.launch(null) })
        }
    }
}

/** What can cover the controls, so that the picture stays visible. */
private enum class Panel { GoTo, Effects, Layers }

/** [onPlayProblem] is called when the user wants to play what this phone cannot play. */
@Composable
private fun Controls(
    state: EditorState, zoom: TimelineZoom?, export: ExportState, settings: Settings, model: EditorViewModel, inset: Dp, onPlayProblem: () -> Unit,
    onPanel: (Panel) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = inset).padding(bottom = 8.dp), Arrangement.spacedBy(4.dp)) {
        val draft = state.draft
        val main = state.main
        // Outside of what is replaced while files open, as the sheet itself adds files.
        var audio by remember { mutableStateOf(false) }
        if (audio && draft != null && main != null) SoundSheet(state, draft, model) { audio = false }
        val onAudio = { model.pause(); audio = true }
        val onEffects = { model.pause(); onPanel(Panel.Effects) }
        when {
            state.opening != null -> Opening(state.opening, model::cancelOpening)
            draft == null || main == null || zoom == null -> Welcome(state, model)
            else -> {
                Editing(state, draft, settings, zoom, model, onPlayProblem, { onPanel(Panel.GoTo) }, onAudio, onEffects)
                EditButtons(state, draft, settings, zoom, model) { model.pause(); onPanel(Panel.Layers) }
                if (settings.showAll) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onAudio, Modifier.weight(1f), contentPadding = Narrow) { Text(state.soundText, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    OutlinedButton(onEffects, Modifier.weight(1f), contentPadding = Narrow) { Text(state.effectsText, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                FileButtons(state, draft, settings, export, model)
            }
        }
    }
}

private val EditorState.effectsText: String
    get() = "Effects: " + draft!!.timeline.segments.flatMap { it.effects.names }.distinct().ifEmpty { listOf("none") }.joinToString()

private val EditorState.soundText: String
    get() = "Audio: " + when (val count = soundTracks.size) { 0 -> "none"; 1 -> "1 track"; else -> "$count tracks, you hear track ${heardNumber + 1}" }

/** Asks once, at the first export. Exports also work without it, just without visible progress outside the app. */
@Composable
private fun AskForNotifications(exporting: Boolean) {
    if (Build.VERSION.SDK_INT < 33) return
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(RequestPermission()) {}
    var asked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(exporting) {
        if (!exporting || asked) return@LaunchedEffect
        asked = true
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

/** What the file name of a project ends with. */

@Composable
private fun SaveProjectButton(state: EditorState, model: EditorViewModel) {
    var menu by remember { mutableStateOf(false) }
    // A general type keeps Android from adding an ending of its own.
    val create = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { it?.let(model::saveProject) }
    val name = (state.projectFile?.name ?: state.main?.name)?.substringBeforeLast('.') + PROJECT_ENDING
    Box {
        IconButton({ if (state.projectFile == null) create.launch(name) else menu = true }) {
            Icon(painterResource(R.drawable.ic_save), "Save project")
        }
        DropdownMenu(menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("Save project") }, onClick = { menu = false; model.saveProject() })
            DropdownMenuItem(text = { Text("Save project as…") }, onClick = { menu = false; create.launch(name) })
        }
    }
}

@Composable
private fun ColumnScope.Welcome(state: EditorState, model: EditorViewModel) {
    state.lastSession?.let { session ->
        Surface(Modifier.padding(top = 12.dp), RoundedCornerShape(12.dp), MaterialTheme.colorScheme.secondaryContainer) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text("Your last edit was not saved", style = MaterialTheme.typography.titleMedium)
                val segments = session.project.segments.size
                Text(
                    (session.file?.name ?: session.project.sources.first().name) + if (segments > 1) ", $segments segments" else "",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(Modifier.align(Alignment.End)) {
                    TextButton(model::discardSession) { Text("Discard") }
                    TextButton(model::continueSession) { Text("Continue") }
                }
            }
        }
    }
    Text(
        "Open a video to cut it, join it with others, or step through it frame by frame.",
        Modifier.padding(top = 24.dp).align(Alignment.CenterHorizontally), textAlign = TextAlign.Center,
    )
    Box(Modifier.align(Alignment.CenterHorizontally).padding(vertical = 16.dp)) {
        OpenButton(state, model) { onClick -> Button(onClick) { Text("Open video or project") } }
    }
    if (state.recents.isEmpty()) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Recent", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        TextButton(model::clearRecents) { Text("Clear list") }
    }
    for (recent in state.recents) TextButton({ model.open(listOf(recent.uri)) }, Modifier.fillMaxWidth()) {
        Text(recent.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        Text(if (recent.isProject) "Project" else if (ImageSeries.of(recent.uri) != null) "Images" else "Video", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Opening(progress: Float, onCancel: () -> Unit) {
    Text("Reading every frame… ${(progress * 100).toInt()}%", Modifier.padding(top = 16.dp))
    LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
    TextButton(onCancel) { Text("Cancel") }
}

@Composable
private fun Editing(
    state: EditorState, draft: Draft, settings: Settings, zoom: TimelineZoom, model: EditorViewModel,
    onPlayProblem: () -> Unit, onGoTo: () -> Unit, onAudio: () -> Unit, onEffects: () -> Unit,
) {
    val timeline = draft.timeline
    val frame = draft.frame
    val mono = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)

    Column {
        // Two lines if they do not fit into one, as with long videos on narrow screens.
        FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween) {
            Text("${formatTime(draft.positionUs)} / ${formatTime(timeline.durationUs)}", Modifier.padding(end = 6.dp), style = mono)
            draft.transitionsText()?.let { Text(it, Modifier.padding(end = 6.dp), style = mono) }
            val key = timeline.isKeyframe(frame)
            val last = timeline.lastFrame.toString()
            Text(
                // Always the same width, so that nothing below moves while stepping.
                "${if (key) "Key  " else "Frame"} ${frame.toString().padStart(last.length)} of 0–$last", style = mono,
                color = if (key) MaterialTheme.colorScheme.primary else Color.Unspecified,
            )
        }
        Text(
            zoom.hint ?: ("Marked: " + when {
                draft.markers.isEmpty -> "nothing"
                draft.allMarked -> "everything, "
                else -> draft.markers.frames.run { if (first == last) "frame $first, " else "frames $first–$last, " }
            } + if (draft.markers.isEmpty) "" else formatTime(timeline.markerUs(draft.markers.end) - timeline.markerUs(draft.markers.start))),
            maxLines = 1, style = MaterialTheme.typography.bodySmall,
            color = if (zoom.hint == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.tertiary,
        )
    }

    TimelineView(state, draft, zoom, settings, model)
    if (settings.showAll) Row(Modifier.fillMaxWidth(), Arrangement.End) {
        IconAction(R.drawable.ic_zoom_out, "Zoom out", !zoom.view.isWhole) { zoom.out(draft) }
        IconAction(R.drawable.ic_zoom_in, "Zoom in", zoom.view.canZoomIn) { zoom.closer(draft) }
    }

    Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
        IconAction(R.drawable.ic_prev_key, "Previous keyframe", timeline.keyframeBefore(frame) != null) { model.previousKeyframe() }
        IconAction(R.drawable.ic_prev_frame, "Previous frame", frame > 0) { model.step(-1) }
        FilledTonalIconButton({ if (state.playbackProblem == null) model.togglePlay() else onPlayProblem() }, Modifier.size(56.dp)) {
            Icon(
                painterResource(if (state.playing) R.drawable.ic_pause else R.drawable.ic_play),
                if (state.playing) "Pause" else "Play",
            )
        }
        IconAction(R.drawable.ic_next_frame, "Next frame", frame < timeline.lastFrame) { model.step(1) }
        IconAction(R.drawable.ic_next_key, "Next keyframe", timeline.keyframeAfter(frame) != null) { model.nextKeyframe() }
    }

    if (settings.showAll) TimeJumps(draft, model)

    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        OutlinedButton(model::setStart, Modifier.weight(1f), contentPadding = Narrow) { Text("Set start") }
        OutlinedButton(model::setEnd, Modifier.weight(1f), contentPadding = Narrow) { Text("Set end") }
        OutlinedButton(onGoTo, Modifier.weight(1f), contentPadding = Narrow) { Text("Go to…") }
        if (!settings.showAll) {
            IconAction(R.drawable.ic_effects, state.effectsText) { onEffects() }
            IconAction(R.drawable.ic_audio, state.soundText) { onAudio() }
        }
    }
}

/** What is in the dialog for typing a time. */
@Composable
fun TimeEntry(durationUs: Long, tight: Boolean, onDismiss: () -> Unit, onTime: (Long) -> Unit) = TextEntry(
    "Go to time", "Minutes:seconds" + if (tight) ", up to ${formatTime(durationUs)}" else "", "Go", tight, onDismiss, onTime,
    help = "Up to ${formatTime(durationUs)}. For example 1:23.5 or 1:02:03.",
) { text -> parseTime(text)?.takeIf { it <= durationUs } }

/** What is in the dialog for naming a frame. */
@Composable
fun NameEntry(name: String, isNew: Boolean, tight: Boolean, onDismiss: () -> Unit, onName: (String) -> Unit) = TextEntry(
    if (isNew) "Name this frame" else "Rename", "Name", if (isNew) "Add" else "Rename", tight, onDismiss, onName, initial = name,
) { text -> text.trim().ifEmpty { null } }

/** One line to type into, with [more] to choose below it. [read] makes something of the text, or returns null while that is not possible. */
@Composable
fun <T : Any> TextEntry(
    title: String, label: String, action: String, tight: Boolean, onDismiss: () -> Unit, onDone: (T) -> Unit,
    initial: String = "", help: String? = null, more: @Composable () -> Unit = {}, read: (String) -> T?,
) {
    // All of it is selected, so that typing replaces it.
    var text by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val value = read(text.text)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val buttons = @Composable {
        TextButton(onDismiss) { Text("Cancel") }
        TextButton({ value?.let(onDone) }, enabled = value != null) { Text(action) }
    }
    Column(Modifier.padding(horizontal = 24.dp, vertical = if (tight) 8.dp else 24.dp)) {
        if (!tight) Text(title, Modifier.padding(bottom = 16.dp), style = MaterialTheme.typography.headlineSmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Always in this place, as the keyboard would close if it moved to another one.
            OutlinedTextField(
                text, { text = it }, Modifier.weight(1f).focusRequester(focus), singleLine = true, isError = text.text.isNotBlank() && value == null,
                label = { Text(label, maxLines = 1) },
                supportingText = if (tight || help == null) null else ({ Text(help) }),
                // Number keyboards of some phones have no colon, so times use this one too.
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { value?.let(onDone) }),
            )
            if (tight) buttons()
        }
        more()
        if (!tight) Row(Modifier.align(Alignment.End).padding(top = 16.dp)) { buttons() }
    }
}

/** What can be done with the marked part and the segments, and what is needed less often. */
@Composable
private fun EditButtons(state: EditorState, draft: Draft, settings: Settings, zoom: TimelineZoom, model: EditorViewModel, onLayers: () -> Unit) {
    val history = state.history ?: return
    val pasteable = state.clipboard.isNotEmpty()
    val marked = !draft.markers.isEmpty
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        IconAction(R.drawable.ic_undo, "Undo", history.canUndo) { model.undo() }
        IconAction(R.drawable.ic_redo, "Redo", history.canRedo) { model.redo() }
        IconAction(R.drawable.ic_cut, "Cut marked part", !draft.allMarked && marked) { model.cutMarked() }
        IconAction(R.drawable.ic_copy, "Copy marked part", marked) { model.copyMarked() }
        IconAction(R.drawable.ic_paste, "Paste before this frame", pasteable) { model.paste() }
        IconAction(R.drawable.ic_delete, "Delete marked part", marked) { model.deleteMarked() }
        var more by remember { mutableStateOf(false) }
        var about by remember { mutableStateOf<OpenVideo?>(null) }
        about?.let { InfoSheet(it) { about = null } }
        var subtitles by remember { mutableStateOf(false) }
        if (subtitles) SubtitleSheet(state, draft, model) { subtitles = false }
        var transitions by rememberSaveable { mutableStateOf(false) }
        if (transitions) TransitionSheet(draft, model) { transitions = false }
        Box {
            IconAction(R.drawable.ic_more, "More") { more = true }
            DropdownMenu(more, onDismissRequest = { more = false }) {
                /** With [stays], the menu can be used several times in a row. */
                @Composable
                fun item(label: String, enabled: Boolean = true, stays: Boolean = false, action: () -> Unit) =
                    DropdownMenuItem(text = { Text(label) }, enabled = enabled, onClick = { more = stays; action() })
                item("Keep only the marked part", !draft.allMarked && marked) { model.keepMarked() }
                item("Mark everything", !draft.allMarked) { model.markAll() }
                item("Paste at the end", pasteable) { model.pasteAtEnd() }
                val segment = draft.timeline.segmentAt(draft.frame)
                item("Move this segment earlier", segment > 0) { model.moveSegment(-1) }
                item("Move this segment later", segment < draft.timeline.segments.lastIndex) { model.moveSegment(1) }
                item("Reset to source", !draft.sameEdit(state.origin)) { model.reset() }
                HorizontalDivider()
                item("Zoom in on the timeline", zoom.view.canZoomIn, stays = true) { zoom.closer(draft) }
                item("Zoom out", !zoom.view.isWhole, stays = true) { zoom.out(draft) }
                val saved by model.lastSaved.collectAsStateWithLifecycle()
                val context = LocalContext.current
                item("Layers…") { onLayers() }
                item("Transitions…") { model.pause(); transitions = true }
                item("Subtitles…") { model.pause(); subtitles = true }
                item("About this video") {
                    model.pause()
                    about = state.videos[draft.timeline.sourceFrame(draft.frame).source]
                }
                item("Open the last saved file", saved != null) { saved?.let { if (!context.view(it)) model.cannotView(it) } }
                item("Compare it with the original", state.canCompare(saved)) { saved?.let(model::compare) }
                @Composable
                fun choice(label: String, on: Boolean, change: (Settings) -> Settings) = DropdownMenuItem(
                    text = { Text(label) }, trailingIcon = { Checkbox(on, null) },
                    modifier = Modifier.semantics { toggleableState = ToggleableState(on) },
                    onClick = { more = false; model.change(change) },
                )
                HorizontalDivider()
                choice("Small pictures", settings.smallPictures) { it.copy(smallPictures = !it.smallPictures) }
                choice("Waveform", settings.waveform) { it.copy(waveform = !it.waveform) }
                choice("Snap while dragging", settings.snap) { it.copy(snap = !it.snap) }
                choice("Show all controls", settings.showAll) { it.copy(showAll = !it.showAll) }
            }
        }
    }
}

@Composable
private fun FileButtons(state: EditorState, draft: Draft, settings: Settings, export: ExportState, model: EditorViewModel) {
    var sheet by remember { mutableStateOf(false) }
    // More exports can be queued while one runs, but pictures are saved one set at a time.
    val idle = export !is ExportState.Running || export.queued
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        AddButton(Modifier.weight(1f), model)
        val info = draft.timeline.sourceFrame(draft.frame).source.info
        SaveFrameButton(info, state.output, idle, Modifier.weight(1f)) { model.pause(); model.saveCurrentFrame(it) }
        Button({ model.pause(); sheet = true }, Modifier.weight(1f), contentPadding = Narrow) { Text("Export…") }
    }
    if (sheet) ExportSheet(
        state, draft, settings,
        onChoose = model::choose,
        onUsual = { usual -> model.change { it.copy(video = usual) }; model.choose(state.export.copy(video = null)) },
        onPhoneDecoder = { byPhone -> model.change { it.copy(phoneDecoder = byPhone) } },
        onExport = { edit, container -> sheet = false; model.export(edit, container) },
        onSave = { sheet = false; model.save(it) },
        onGoTo = { frame -> sheet = false; model.goTo(frame) },
        onDismiss = { sheet = false },
        presets = { applied ->
            val presets by model.presets.collectAsStateWithLifecycle()
            val needs = draft.canvas != null || draft.rate != null || draft.sdr || state.output != null
            PresetSettings(presets, needs, { model.applyPreset(it).also { applied() } }, model::savePreset, model::removePreset)
            TextButton({ sheet = false; model.showBatch(true) }) { Text("Templates and batch export…") }
            val folder = rememberLauncherForActivityResult(OpenDocumentTree()) { if (it != null) { sheet = false; model.collect(it) } }
            TextButton({ folder.launch(null) }) { Text("Collect the project into a folder…") }
        },
    )
}

/** Three buttons side by side must fit on a small phone. */
private val Narrow = PaddingValues(horizontal = 8.dp)

/** Adds one or several files to the edit. */
@Composable
private fun AddButton(modifier: Modifier, model: EditorViewModel) {
    var menu by remember { mutableStateOf(false) }
    var atEnd by rememberSaveable { mutableStateOf(true) }
    val onPicked = { uris: List<Uri> -> if (atEnd) model.append(uris) else model.insert(uris) }
    val list = LocalMediaPicker.current
    val images = LocalImagePicker.current
    val gallery = rememberLauncherForActivityResult(PickMultipleVisualMedia()) { onPicked(it) }
    val files = rememberLauncherForActivityResult(OpenMultipleDocuments()) { onPicked(it) }
    val branded by model.brand.files.collectAsStateWithLifecycle()
    var branding by rememberSaveable { mutableStateOf(false) }
    if (branding) BrandingSheet(model) { branding = false }
    Box(modifier) {
        FilledTonalButton({ menu = true }, Modifier.fillMaxWidth(), contentPadding = Narrow) { Text("Add video") }
        DropdownMenu(menu, onDismissRequest = { menu = false }) {
            for (end in listOf(true, false)) {
                val place = if (end) "At the end" else "Before this frame"
                val picking = if (end) Picking.AddAtEnd else Picking.AddBefore
                if (list != null) DropdownMenuItem(text = { Text("$place, from this phone's videos") }, onClick = { menu = false; list(picking) })
                DropdownMenuItem(text = { Text("$place, from gallery") }, onClick = {
                    menu = false
                    atEnd = end
                    gallery.launch(PickVisualMediaRequest(PickVisualMedia.VideoOnly))
                })
                DropdownMenuItem(text = { Text("$place, from files") }, onClick = {
                    menu = false
                    atEnd = end
                    files.launch(arrayOf("*/*"))
                })
                DropdownMenuItem(text = { Text("$place, image sequence…") }, onClick = { menu = false; images(picking) })
            }
            for (kind in Branding.entries) if (kind in branded) DropdownMenuItem(
                text = { Text("Add the ${kind.label.lowercase()}") }, onClick = { menu = false; model.addBrand(kind) },
            )
            DropdownMenuItem(text = { Text("Intro, outro, watermark…") }, onClick = { menu = false; branding = true })
        }
    }
}

@Composable
private fun SaveFrameButton(info: VideoInfo, output: OutputPicture?, enabled: Boolean, modifier: Modifier, onSave: (PictureFormat) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    val loss = jpegLoss(info, output)
    Box(modifier) {
        FilledTonalButton({ menu = true }, Modifier.fillMaxWidth(), enabled, contentPadding = Narrow) { Text("Save frame") }
        DropdownMenu(menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("PNG, exact") }, onClick = { menu = false; onSave(PictureFormat.Png) })
            DropdownMenuItem(text = { Text("JPEG, smaller file") }, onClick = {
                menu = false
                if (loss == null) onSave(PictureFormat.Jpeg) else asking = true
            })
        }
    }
    if (asking && loss != null) Question(
        "Save as JPEG?", loss, "Save JPEG", { asking = false; onSave(PictureFormat.Jpeg) }, { asking = false },
    )
}

/** New videos came in while there are changes that would be lost. */
@Composable
fun ReceivedQuestion(count: Int, editing: Boolean, onAnswer: (EditorViewModel.Received) -> Unit) = AlertDialog(
    onDismissRequest = { onAnswer(EditorViewModel.Received.Ignore) },
    title = { Text(if (count == 1) "Open the new file?" else "Open the $count new files?") },
    text = {
        QuestionText(
            if (editing) "Opening replaces your current edit, which has not been saved. You can also add to it."
            else "Your last edit was not saved. Opening something else discards it.",
        )
    },
    confirmButton = {
        if (editing) TextButton({ onAnswer(EditorViewModel.Received.Append) }) { Text("Add to the end") }
        TextButton({ onAnswer(EditorViewModel.Received.Replace) }) { Text(if (editing) "Replace" else "Discard and open") }
    },
    dismissButton = { TextButton({ onAnswer(EditorViewModel.Received.Ignore) }) { Text("Cancel") } },
)

/** Never guesses: a project only opens with the very videos it was made from. */
@Composable
fun LocateQuestion(missing: MissingVideo, onAnswer: (Uri?) -> Unit) {
    val files = rememberLauncherForActivityResult(OpenDocument()) { if (it != null) onAnswer(it) }
    val folders = rememberLauncherForActivityResult(OpenDocumentTree()) { if (it != null) onAnswer(missing.series!!.copy(folder = it).uri) }
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Locate ${missing.name}") },
        text = { QuestionText("${missing.problem}\n\nPlease choose the ${if (missing.series == null) "original file" else "folder with the original pictures"}.") },
        confirmButton = {
            if (missing.series == null) TextButton({ files.launch(arrayOf("*/*")) }) { Text("Choose file") }
            else TextButton({ folders.launch(null) }) { Text("Choose folder") }
        },
        dismissButton = { TextButton({ onAnswer(null) }) { Text("Do not open") } },
    )
}

/** Can be scrolled: on a low screen, a dialog has little room between its title and its buttons. */
@Composable
private fun QuestionText(text: String) = Text(text, Modifier.verticalScroll(rememberScrollState()))

@Composable
fun Question(title: String, text: String, yes: String, onYes: () -> Unit, onNo: () -> Unit) = AlertDialog(
    onDismissRequest = onNo,
    title = { Text(title) },
    text = { QuestionText(text) },
    confirmButton = { TextButton(onYes) { Text(yes) } },
    dismissButton = { TextButton(onNo) { Text("Cancel") } },
)

@Composable
fun IconAction(icon: Int, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick, Modifier.size(48.dp), enabled) { Icon(painterResource(icon), label) }
}
