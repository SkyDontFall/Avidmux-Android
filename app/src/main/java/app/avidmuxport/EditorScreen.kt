// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player

@Composable
fun EditorScreen(model: EditorViewModel) {
    var about by rememberSaveable { mutableStateOf(false) }
    if (about) return AboutScreen { about = false }
    val state by model.state.collectAsStateWithLifecycle()
    val onAbout = { about = true }
    if (state.received.isNotEmpty()) Question(
        "Open the new video?", "Your current edit will be lost.", "Open",
        { model.answerReceived(true) }, { model.answerReceived(false) },
    )
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        val wide = LocalConfiguration.current.run { screenWidthDp > screenHeightDp }
        if (wide) {
            Row(Modifier.safeDrawingPadding()) {
                Preview(state, model.player, Modifier.weight(1.2f))
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    TopBar(state, model, onAbout)
                    Controls(state, model)
                }
            }
        } else {
            Column(Modifier.safeDrawingPadding()) {
                TopBar(state, model, onAbout)
                Preview(state, model.player, Modifier.weight(1f))
                Controls(state, model)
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
                state.video?.name ?: "AvidmuxPort", maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                style = MaterialTheme.typography.titleMedium,
            )
            state.video?.source?.info?.let {
                Text(
                    "${it.codec.uppercase()}  ${it.width}×${it.height}  ${it.bitDepth}-bit" + if (it.isHdr) " HDR" else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        IconButton(onAbout) { Icon(painterResource(R.drawable.ic_info), "About and licenses") }
        if (state.video != null) OpenButton({ model.receive(listOf(it)) }) { onClick -> FilledTonalButton(onClick) { Text("Open") } }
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
            DropdownMenuItem(text = { Text("From files (MKV, AVI, TS…)") }, onClick = {
                menu = false
                files.launch(arrayOf("*/*"))
            })
        }
    }
}

@Composable
private fun Preview(state: EditorState, player: Player, modifier: Modifier) {
    Box(modifier.fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
        val video = state.video
        if (video != null) {
            val aspect = video.source.info.displayAspect.toFloat()
            Box(Modifier.aspectRatio(aspect)) {
                AndroidView(
                    factory = { TextureView(it).also(player::setVideoTextureView) },
                    onRelease = player::clearVideoTextureView,
                    modifier = Modifier.fillMaxSize(),
                )
                val picture = state.picture
                if (!state.playing && picture != null) {
                    Image(
                        picture.asImageBitmap(), "Frame ${state.pictureFrame}", Modifier.fillMaxSize(),
                        contentScale = ContentScale.FillBounds,
                    )
                }
            }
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
        val video = state.video
        when {
            state.opening != null -> Opening(state.opening, model::cancelOpening)
            video == null -> Welcome(model::open)
            else -> {
                val limit = when {
                    state.playbackProblem -> "This phone cannot play this file. Stepping and editing still work with still frames."
                    state.silentPlayback -> "This phone cannot play this file's sound. Exports still include it."
                    else -> null
                }
                if (limit != null) Text(
                    limit, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                )
                Editing(state, video, model)
                ExportButtons(state, video, export, model)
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

@Composable
private fun ColumnScope.Welcome(onPicked: (Uri) -> Unit) {
    Text(
        "Open a video to step through it frame by frame and pick a range.",
        Modifier.padding(top = 24.dp).align(Alignment.CenterHorizontally), textAlign = TextAlign.Center,
    )
    Box(Modifier.align(Alignment.CenterHorizontally).padding(vertical = 16.dp)) {
        OpenButton(onPicked) { onClick -> Button(onClick) { Text("Open video") } }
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
private fun Editing(state: EditorState, video: OpenVideo, model: EditorViewModel) {
    val index = video.source.index
    val mono = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)

    // Hour-long videos need two lines on narrow screens.
    FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Text("${formatTime(index.startUs(state.frame))} / ${formatTime(index.durationUs)}", style = mono)
        val key = index.isKeyframe(state.frame)
        Text(
            "${if (key) "Keyframe" else "Frame"} ${state.frame} of 0–${index.lastFrame}", style = mono,
            color = if (key) MaterialTheme.colorScheme.primary else Color.Unspecified,
        )
    }

    Scrubber(index, state.frame, state.range, model::goTo)

    Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
        Step(R.drawable.ic_prev_key, "Previous keyframe", index.keyframeBefore(state.frame) != null) { model.previousKeyframe() }
        Step(R.drawable.ic_prev_frame, "Previous frame", state.frame > 0) { model.step(-1) }
        FilledTonalIconButton(model::togglePlay, Modifier.size(56.dp), enabled = !state.playbackProblem) {
            Icon(
                painterResource(if (state.playing) R.drawable.ic_pause else R.drawable.ic_play),
                if (state.playing) "Pause" else "Play",
            )
        }
        Step(R.drawable.ic_next_frame, "Next frame", state.frame < index.lastFrame) { model.step(1) }
        Step(R.drawable.ic_next_key, "Next keyframe", index.keyframeAfter(state.frame) != null) { model.nextKeyframe() }
    }

    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        OutlinedButton(model::setStart, Modifier.weight(1f)) { Text("Set start") }
        OutlinedButton(model::setEnd, Modifier.weight(1f)) { Text("Set end") }
    }
    Text(
        "Range: frames ${state.range.first}–${state.range.last}, " +
            formatTime(index.endUs(state.range.last) - index.startUs(state.range.first)),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ExportButtons(state: EditorState, video: OpenVideo, export: ExportState, model: EditorViewModel) {
    var sheet by remember { mutableStateOf(false) }
    val idle = export !is ExportState.Running
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        SaveFrameButton(video, idle, Modifier.weight(1f)) { model.pause(); model.savePictures(state.frame..state.frame, it) }
        Button({ model.pause(); sheet = true }, Modifier.weight(1f), enabled = idle) { Text("Export…") }
    }
    OpenButton(model::openClip) { onClick ->
        OutlinedButton(onClick, Modifier.fillMaxWidth(), enabled = idle) { Text("Insert clip here…") }
    }
    state.clip?.let { InsertSheet(video, it, state.frame, model::exportInsert, model::dismissClip) }
    if (sheet) ExportSheet(
        video, state.range,
        onExport = { edit, container -> sheet = false; model.export(edit, container) },
        onPictures = { frames, format -> sheet = false; model.savePictures(frames, format) },
        onDismiss = { sheet = false },
    )
}

@Composable
private fun SaveFrameButton(video: OpenVideo, enabled: Boolean, modifier: Modifier, onSave: (PictureFormat) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    val loss = video.source.info.jpegLoss
    Box(modifier) {
        FilledTonalButton({ menu = true }, Modifier.fillMaxWidth(), enabled) { Text("Save frame") }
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

@Composable
fun Question(title: String, text: String, yes: String, onYes: () -> Unit, onNo: () -> Unit) = AlertDialog(
    onDismissRequest = onNo,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = { TextButton(onYes) { Text(yes) } },
    dismissButton = { TextButton(onNo) { Text("Cancel") } },
)

@Composable
private fun Step(icon: Int, label: String, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick, Modifier.size(48.dp), enabled) { Icon(painterResource(icon), label) }
}
