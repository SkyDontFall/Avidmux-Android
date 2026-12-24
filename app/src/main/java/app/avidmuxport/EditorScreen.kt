// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import app.avidmuxport.engine.Draft
import app.avidmuxport.engine.VideoInfo
import kotlin.math.abs

@Composable
fun EditorScreen(model: EditorViewModel) {
    var about by rememberSaveable { mutableStateOf(false) }
    if (about) return AboutScreen { about = false }
    val state by model.state.collectAsStateWithLifecycle()
    // They keep their open sheets, dialogs and file choosers when turning the phone moves them to another place.
    val bar = remember(model) { movableContentOf<EditorState> { TopBar(it, model) { about = true } } }
    val preview = remember(model) { movableContentOf<EditorState, Modifier> { s, modifier -> Preview(s, model.player, modifier) } }
    val controls = remember(model) { movableContentOf<EditorState> { Controls(it, model) } }
    if (state.received.isNotEmpty()) ReceivedQuestion(state.received.size, state.draft != null, model::answerReceived)
    state.missing?.let { LocateQuestion(it, model::locate) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        val wide = LocalConfiguration.current.run { screenWidthDp > screenHeightDp }
        if (wide) {
            Row(Modifier.safeDrawingPadding()) {
                preview(state, Modifier.weight(1.2f))
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    bar(state)
                    controls(state)
                }
            }
        } else {
            Column(Modifier.safeDrawingPadding()) {
                bar(state)
                preview(state, Modifier.weight(1f))
                // The picture keeps some room even with large text.
                val limit = LocalConfiguration.current.screenHeightDp.dp * 0.62f
                Column(Modifier.heightIn(max = limit).verticalScroll(rememberScrollState())) { controls(state) }
            }
        }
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
                state.projectFile?.name ?: state.main?.name ?: "AvidmuxPort", maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                style = MaterialTheme.typography.titleMedium,
            )
            state.main?.source?.info?.let {
                Text(
                    "${it.codec.uppercase()}  ${it.width}×${it.height}  ${it.bitDepth}-bit" + if (it.isHdr) " HDR" else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        IconButton(onAbout) { Icon(painterResource(R.drawable.ic_info), "About and licenses") }
        if (state.draft != null) SaveProjectButton(state, model)
        if (state.draft != null) OpenButton({ model.open(listOf(it)) }) { onClick -> FilledTonalButton(onClick) { Text("Open") } }
    }
}

/** Offers the gallery and the file browser; only the latter shows every MKV, AVI and TS file. */
@Composable
private fun OpenButton(onPicked: (Uri) -> Unit, button: @Composable (onClick: () -> Unit) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val gallery = rememberLauncherForActivityResult(PickVisualMedia()) { it?.let(onPicked) }
    val files = rememberLauncherForActivityResult(OpenDocument()) { it?.let(onPicked) }
    Box {
        button { menu = true }
        DropdownMenu(menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("From gallery") }, onClick = {
                menu = false
                gallery.launch(PickVisualMediaRequest(PickVisualMedia.VideoOnly))
            })
            DropdownMenuItem(text = { Text("From files (projects, MKV, AVI…)") }, onClick = {
                menu = false
                files.launch(arrayOf("*/*"))
            })
        }
    }
}

@Composable
private fun Preview(state: EditorState, player: Player, modifier: Modifier) {
    Box(modifier.fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
        val shown = if (state.playing) state.draft?.run { timeline.sourceFrame(frame) } else state.pictureFrame
        if (shown != null) Box(Modifier.aspectRatio(shown.source.info.displayAspect.toFloat())) {
            AndroidView(
                factory = { TextureView(it).also(player::setVideoTextureView) },
                onRelease = player::clearVideoTextureView,
                modifier = Modifier.fillMaxSize(),
            )
            val picture = state.picture
            if (!state.playing && picture != null) Image(
                picture.asImageBitmap(), "Current frame", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds,
            )
        }
    }
}

@Composable
private fun Controls(state: EditorState, model: EditorViewModel) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        state.message?.let { Notice(it, model::dismissMessage) }
        val export by model.exportState.collectAsStateWithLifecycle()
        AskForNotifications(export is ExportState.Running)
        ExportStatus(export, model::cancelExport, model::dismissExport)
        val draft = state.draft
        val main = state.main
        // Outside of what is replaced while files open, as the sheet itself adds files.
        var audio by remember { mutableStateOf(false) }
        if (audio && draft != null && main != null) SoundSheet(state, draft, model) { audio = false }
        when {
            state.opening != null -> Opening(state.opening, model::cancelOpening)
            draft == null || main == null -> Welcome(state, model)
            else -> {
                val limit = when {
                    state.playbackProblem != null ->
                        "This phone cannot play ${state.playbackProblem?.name}. Stepping and editing still work with still frames."
                    state.soundProblem != null -> "Playing has no sound: ${state.soundProblem} Exports are not affected by that."
                    else -> null
                }
                if (limit != null) Text(
                    limit, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                )
                Editing(state, draft, model)
                EditButtons(state, draft, model)
                FileButtons(state, draft, export, model) { audio = true }
            }
        }
    }
}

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
private const val PROJECT_ENDING = ".avidmux"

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
        OpenButton({ model.open(listOf(it)) }) { onClick -> Button(onClick) { Text("Open video or project") } }
    }
    if (state.recents.isEmpty()) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Recent", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        TextButton(model::clearRecents) { Text("Clear list") }
    }
    for (recent in state.recents) TextButton({ model.open(listOf(recent.uri)) }, Modifier.fillMaxWidth()) {
        Text(recent.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        Text(if (recent.isProject) "Project" else "Video", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Opening(progress: Float, onCancel: () -> Unit) {
    Text("Reading every frame… ${(progress * 100).toInt()}%", Modifier.padding(top = 16.dp))
    LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
    TextButton(onCancel) { Text("Cancel") }
}

@Composable
fun Notice(text: String, onDismiss: () -> Unit) {
    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.errorContainer) {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text, Modifier.weight(1f).padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onDismiss) { Text("OK", color = MaterialTheme.colorScheme.onErrorContainer) }
        }
    }
}

@Composable
private fun Editing(state: EditorState, draft: Draft, model: EditorViewModel) {
    val timeline = draft.timeline
    val frame = draft.frame
    val mono = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)

    // Hour-long videos need two lines on narrow screens.
    FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Text("${formatTime(timeline.startUs(frame))} / ${formatTime(timeline.durationUs)}", Modifier.padding(end = 8.dp), style = mono)
        val key = timeline.isKeyframe(frame)
        Text(
            // Always the same width, so that nothing below moves while stepping.
            "${if (key) "Key  " else "Frame"} $frame of 0–${timeline.lastFrame}", style = mono,
            color = if (key) MaterialTheme.colorScheme.primary else Color.Unspecified,
        )
    }

    val zoom = remember { TimelineZoom(timeline) }
    TimelineView(draft, state.videos.keys, zoom, model::goTo)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "Marked: " + when {
                draft.markers.isEmpty -> "nothing"
                draft.allMarked -> "everything, "
                else -> draft.markers.frames.run { if (first == last) "frame $first, " else "frames $first–$last, " }
            } + if (draft.markers.isEmpty) "" else formatTime(timeline.markerUs(draft.markers.end) - timeline.markerUs(draft.markers.start)),
            Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val now = timeline.startUs(frame).toDouble()
        IconAction(R.drawable.ic_zoom_out, "Zoom out", !zoom.view.isWhole) { zoom.view = zoom.view.zoomedBy(1 / 3.0, now) }
        IconAction(R.drawable.ic_zoom_in, "Zoom in", zoom.view.canZoomIn) { zoom.view = zoom.view.zoomedBy(3.0, now) }
    }

    Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
        IconAction(R.drawable.ic_prev_key, "Previous keyframe", timeline.keyframeBefore(frame) != null) { model.previousKeyframe() }
        IconAction(R.drawable.ic_prev_frame, "Previous frame", frame > 0) { model.step(-1) }
        FilledTonalIconButton(model::togglePlay, Modifier.size(56.dp), enabled = state.playbackProblem == null) {
            Icon(
                painterResource(if (state.playing) R.drawable.ic_pause else R.drawable.ic_play),
                if (state.playing) "Pause" else "Play",
            )
        }
        IconAction(R.drawable.ic_next_frame, "Next frame", frame < timeline.lastFrame) { model.step(1) }
        IconAction(R.drawable.ic_next_key, "Next keyframe", timeline.keyframeAfter(frame) != null) { model.nextKeyframe() }
    }

    Row(Modifier.fillMaxWidth()) {
        for (seconds in listOf(-60, -4, -2, -1, 1, 2, 4, 60)) {
            val label = if (seconds < 0) "Back ${-seconds} s" else "Forward $seconds s"
            TextButton(
                { model.jump(seconds) }, Modifier.weight(1f).semantics { contentDescription = label },
                enabled = if (seconds < 0) frame > 0 else frame < timeline.lastFrame, contentPadding = PaddingValues(0.dp),
            ) { Text((if (seconds < 0) "−" else "+") + "${abs(seconds)}s", maxLines = 1, softWrap = false) }
        }
    }

    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        OutlinedButton(model::setStart, Modifier.weight(1f), contentPadding = Narrow) { Text("Set start") }
        OutlinedButton(model::setEnd, Modifier.weight(1f), contentPadding = Narrow) { Text("Set end") }
        GoToButton(draft, model, Modifier.weight(1f))
    }
    state.searching?.let { progress ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Looking for a black frame…") },
            text = { LinearProgressIndicator({ progress }, Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(model::cancelSearch) { Text("Cancel") } },
        )
    }
}

@Composable
private fun GoToButton(draft: Draft, model: EditorViewModel, modifier: Modifier) {
    var menu by remember { mutableStateOf(false) }
    var typing by rememberSaveable { mutableStateOf(false) }
    /** The frame that is getting a name. */
    var naming by rememberSaveable { mutableStateOf<Int?>(null) }
    val timeline = draft.timeline
    val frame = draft.frame
    Box(modifier) {
        OutlinedButton({ menu = true }, Modifier.fillMaxWidth(), contentPadding = Narrow) { Text("Go to…") }
        DropdownMenu(menu, onDismissRequest = { menu = false }) {
            @Composable
            fun item(label: String, target: Int?) = DropdownMenuItem(
                text = { Text(label) }, enabled = target != null && target != frame,
                onClick = { menu = false; target?.let(model::goTo) },
            )
            DropdownMenuItem(text = { Text("Time…") }, onClick = { menu = false; typing = true })
            item("First frame", 0)
            item("Last frame", timeline.lastFrame)
            item("Start marker", draft.markers.start.coerceAtMost(timeline.lastFrame))
            item("End marker", draft.markers.end.coerceAtMost(timeline.lastFrame))
            item("Previous cut", timeline.cutBefore(frame))
            item("Next cut", timeline.cutAfter(frame))
            DropdownMenuItem(
                text = { Text("Previous black frame") }, enabled = frame > 0,
                onClick = { menu = false; model.findBlack(backward = true) },
            )
            DropdownMenuItem(
                text = { Text("Next black frame") }, enabled = frame < timeline.lastFrame,
                onClick = { menu = false; model.findBlack(backward = false) },
            )
            HorizontalDivider()
            for (marker in draft.named) DropdownMenuItem(
                text = { Text("${marker.name}, ${formatTime(timeline.startUs(marker.frame))}") },
                onClick = { menu = false; model.goTo(marker.frame) },
                trailingIcon = {
                    Row {
                        IconAction(R.drawable.ic_edit, "Rename ${marker.name}") { menu = false; naming = marker.frame }
                        IconAction(R.drawable.ic_delete, "Remove ${marker.name}") { model.removeName(marker) }
                    }
                },
            )
            if (draft.named.none { it.frame == frame })
                DropdownMenuItem(text = { Text("Name this frame…") }, onClick = { menu = false; model.pause(); naming = frame })
        }
    }
    naming?.let { at ->
        val marker = draft.named.find { it.frame == at }
        TypingDialog({ naming = null }) { tight ->
            NameEntry(marker?.name ?: draft.freeName(), marker == null, tight, { naming = null }) { name ->
                naming = null
                if (marker == null) model.nameFrame(name) else model.rename(marker, name)
            }
        }
    }
    if (typing) TypingDialog({ typing = false }) { tight ->
        TimeEntry(timeline.durationUs, tight, { typing = false }) { typing = false; model.goToTime(it) }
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

/** The first of "Marker 1", "Marker 2" and so on that is not in use. */
private fun Draft.freeName(): String = generateSequence(1) { it + 1 }.map { "Marker $it" }.first { name -> named.none { it.name == name } }

/** One line to type into. [read] makes something of the text, or returns null while that is not possible. */
@Composable
private fun <T : Any> TextEntry(
    title: String, label: String, action: String, tight: Boolean, onDismiss: () -> Unit, onDone: (T) -> Unit,
    initial: String = "", help: String? = null, read: (String) -> T?,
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
        if (!tight) Row(Modifier.align(Alignment.End).padding(top = 16.dp)) { buttons() }
    }
}

/** What can be done with the marked part and the segments. */
@Composable
private fun EditButtons(state: EditorState, draft: Draft, model: EditorViewModel) {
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
        Box {
            IconAction(R.drawable.ic_more, "More") { more = true }
            DropdownMenu(more, onDismissRequest = { more = false }) {
                @Composable
                fun item(label: String, enabled: Boolean = true, action: () -> Unit) =
                    DropdownMenuItem(text = { Text(label) }, enabled = enabled, onClick = { more = false; action() })
                item("Keep only the marked part", !draft.allMarked && marked) { model.keepMarked() }
                item("Mark everything", !draft.allMarked) { model.markAll() }
                item("Paste at the end", pasteable) { model.pasteAtEnd() }
                val segment = draft.timeline.segmentAt(draft.frame)
                item("Move this segment earlier", segment > 0) { model.moveSegment(-1) }
                item("Move this segment later", segment < draft.timeline.segments.lastIndex) { model.moveSegment(1) }
                item("Reset to source", !draft.sameEdit(state.origin)) { model.reset() }
            }
        }
    }
}

@Composable
private fun FileButtons(state: EditorState, draft: Draft, export: ExportState, model: EditorViewModel, onAudio: () -> Unit) {
    var sheet by remember { mutableStateOf(false) }
    val idle = export !is ExportState.Running
    OutlinedButton({ model.pause(); onAudio() }, Modifier.fillMaxWidth(), contentPadding = Narrow) {
        val count = state.soundTracks.size
        Text("Audio: " + when (count) { 0 -> "none"; 1 -> "1 track"; else -> "$count tracks, you hear track ${state.heardNumber + 1}" })
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        AddButton(Modifier.weight(1f), model)
        val info = draft.timeline.sourceFrame(draft.frame).source.info
        SaveFrameButton(info, idle, Modifier.weight(1f)) { model.pause(); model.saveCurrentFrame(it) }
        Button({ model.pause(); sheet = true }, Modifier.weight(1f), idle, contentPadding = Narrow) { Text("Export…") }
    }
    if (sheet) ExportSheet(
        state, draft,
        onChoose = model::choose,
        onExport = { edit, container -> sheet = false; model.export(edit, container) },
        onPictures = { frames, format -> sheet = false; model.savePictures(frames, format) },
        onGoTo = { frame -> sheet = false; model.goTo(frame) },
        onDismiss = { sheet = false },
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
    val gallery = rememberLauncherForActivityResult(PickMultipleVisualMedia()) { onPicked(it) }
    val files = rememberLauncherForActivityResult(OpenMultipleDocuments()) { onPicked(it) }
    Box(modifier) {
        FilledTonalButton({ menu = true }, Modifier.fillMaxWidth(), contentPadding = Narrow) { Text("Add video") }
        DropdownMenu(menu, onDismissRequest = { menu = false }) {
            for (end in listOf(true, false)) {
                val place = if (end) "At the end" else "Before this frame"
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
            }
        }
    }
}

@Composable
private fun SaveFrameButton(info: VideoInfo, enabled: Boolean, modifier: Modifier, onSave: (PictureFormat) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    val loss = info.jpegLoss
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
private fun ReceivedQuestion(count: Int, editing: Boolean, onAnswer: (EditorViewModel.Received) -> Unit) = AlertDialog(
    onDismissRequest = { onAnswer(EditorViewModel.Received.Ignore) },
    title = { Text(if (count == 1) "Open the new file?" else "Open the $count new files?") },
    text = {
        Text(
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
private fun LocateQuestion(missing: MissingVideo, onAnswer: (Uri?) -> Unit) {
    val files = rememberLauncherForActivityResult(OpenDocument()) { if (it != null) onAnswer(it) }
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Locate ${missing.name}") },
        text = { Text("${missing.problem}\n\nPlease choose the original file.") },
        confirmButton = { TextButton({ files.launch(arrayOf("*/*")) }) { Text("Choose file") } },
        dismissButton = { TextButton({ onAnswer(null) }) { Text("Do not open") } },
    )
}

@Composable
fun Question(title: String, text: String, yes: String, onYes: () -> Unit, onNo: () -> Unit) = AlertDialog(
    onDismissRequest = onNo,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = { TextButton(onYes) { Text(yes) } },
    dismissButton = { TextButton(onNo) { Text("Cancel") } },
)

@Composable
private fun IconAction(icon: Int, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick, Modifier.size(48.dp), enabled) { Icon(painterResource(icon), label) }
}
