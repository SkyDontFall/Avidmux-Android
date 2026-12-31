// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.reelseam.engine.Container
import app.reelseam.engine.Draft
import app.reelseam.engine.Fact
import app.reelseam.engine.Footage
import app.reelseam.engine.Languages
import app.reelseam.engine.Segment
import app.reelseam.engine.ShownCaption
import app.reelseam.engine.SubtitleFile
import app.reelseam.engine.SubtitleInfo
import app.reelseam.engine.SubtitleTrack
import app.reelseam.engine.SubtitlesFrom
import app.reelseam.engine.draws
import app.reelseam.engine.kept
import app.reelseam.engine.shown
import app.reelseam.engine.storesStyles
import app.reelseam.engine.storesSubtitles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The subtitle tracks of the result. */
@Composable
fun SubtitleSheet(state: EditorState, draft: Draft, model: EditorViewModel, onDismiss: () -> Unit) {
    val segments = draft.timeline.segments
    val videos = segments.map { it.source }.distinct()
    val tracks = draft.subtitleTracks
    val own = SubtitleTrack.allOf(segments)
    Sheet("Subtitles", onDismiss) {
        Small("Viewers can turn these tracks on and off. They follow all cuts. MP4, MOV and MKV files can hold them. This app shows them over the picture only if they are drawn into it.")
        state.message?.let { Notice(it, model::dismissMessage) }
        if (tracks.isEmpty()) Text(if (own.isEmpty()) "There are no subtitles yet." else "All subtitles are removed. Exports will have none.")
        tracks.forEachIndexed { i, track -> TrackCard(state, draft, videos, i, track, model, onDismiss) }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            val missing = own.filter { o -> tracks.none { it.from == o.from } }
            if (missing.isNotEmpty()) Picker(
                "Add video track", missing, { "Track ${(it.from as SubtitlesFrom.Videos).track + 1}: ${Languages.nameOf(it.language)}" }, Modifier.weight(1f),
            ) { new -> model.changeSubtitles { all -> all + new.copy(isDefault = false) } }
            val files = rememberLauncherForActivityResult(OpenDocument()) { uri -> uri?.let(model::addSubtitles) }
            // Android knows no common type for these files.
            RayTertiaryButton({ files.launch(arrayOf("*/*")) }, Modifier.weight(1f)) { Text("Add subtitle file") }
        }
        Small(
            "Files can be SRT or ASS. " + if (videos.size > 1) "An added file belongs to the video at the current frame: ${state.nameAtFrame(draft)}." else "Their times count from the start of the video.",
        )
        MakeCaptions(state, model, onDismiss)
        if (draft.subtitles != null) TextButton({ model.changeSubtitles { null } }, Modifier.align(Alignment.End)) { Text("Back to the video's own tracks") }
    }
    state.unreadSubtitles?.let { CodingDialog(it, model::answerCoding) }
}

private fun EditorState.nameAtFrame(draft: Draft) = videos.getValue(draft.timeline.sourceFrame(draft.frame).source).name

@Composable
private fun TrackCard(state: EditorState, draft: Draft, videos: List<Footage>, i: Int, track: SubtitleTrack, model: EditorViewModel, onClose: () -> Unit) {
    var reading by rememberSaveable { mutableStateOf(false) }
    val added = track.from as? SubtitlesFrom.Added
    // Not on the main thread, as many texts and cuts take a while. With what they were made from, as those of before stay until then.
    val found by produceState<Pair<Any, List<ShownCaption>?>?>(null, draft.timeline, added) {
        value = withContext(Dispatchers.Default) { (draft.timeline to added) to added?.let { draft.timeline.shown(it) } }
    }
    // Null if this app cannot change them, such as those of ASS files.
    val texts = found?.second
    var choosingLanguage by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    val infos = track.infoIn(videos)
    fun change(edit: (SubtitleTrack) -> SubtitleTrack) = model.changeSubtitles { it.mapIndexed { n, t -> if (n == i) edit(t) else t } }
    RayCard(contentPadding = PaddingValues(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "Track ${i + 1}: ${Languages.nameOf(track.language)}" + if (track.name.isEmpty()) "" else ", ${track.name}",
                style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            when (val from = track.from) {
                is SubtitlesFrom.Added -> {
                    for ((video, file) in from.files) when {
                        video == null -> Small("${file.name}: ${file.info.about} It has the times of the edit.")
                        video !in videos -> if (infos.isEmpty()) Small("${file.name}: Its video is no longer in the edit, so nothing of it is exported.")
                        else -> Small("${file.name}: ${file.info.about}" + if (videos.size > 1) " It belongs to ${state.videos[video]?.name}." else "")
                    }
                }
                is SubtitlesFrom.Videos -> for (video in videos) {
                    val name = if (videos.size > 1) state.videos[video]?.name else "Track ${from.track + 1} of the video"
                    Small("$name: " + (infos[video]?.about ?: "no subtitles in this track."))
                }
            }
            if (infos.values.any { it.tellsPlace }) Small("Its text says where the camera was. Exports leave it out unless you choose \"Keep the place\" there.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (texts != null && added != null) {
                    RayChip(false, { reading = true }, { Text("Texts…") })
                    val drawn = remember(draft.timeline, added) { draft.timeline.draws(added) }
                    RayChip(drawn, { model.drawCaptions(i, !drawn) }, { Text("Draw into the picture") })
                }
                RayChip(false, { choosingLanguage = true }, { Text("Language…") })
                RayChip(false, { naming = true }, { Text("Name…") })
                RayChip(track.isDefault, {
                    model.changeSubtitles { it.mapIndexed { n, t -> t.copy(isDefault = n == i && !track.isDefault) } }
                }, { Text("On at first") })
                TextButton({ model.changeSubtitles { it.filterIndexed { n, _ -> n != i } } }) { Text("Remove") }
            }
        }
    }
    if (reading && texts != null) CaptionSheet(state, draft, i, texts, found?.first == draft.timeline to added, model, { reading = false }) { reading = false; onClose() }
    if (naming) TypingDialog({ naming = false }) { tight ->
        TextEntry("Name of the track", "Name", "Save", tight, { naming = false }, { name: String -> naming = false; change { it.copy(name = name) } }, track.name, "Players show it beside the language.") { it.trim() }
    }
    if (choosingLanguage) TypingDialog({ choosingLanguage = false }) { tight ->
        LanguageEntry(tight, { choosingLanguage = false }) { code -> choosingLanguage = false; change { it.copy(language = code) } }
    }
}

/** The kind of subtitles, as people call it. */
val SubtitleInfo.label: String
    get() = when (codec) {
        "subrip", "srt" -> "SRT"
        "ass", "ssa" -> "ASS"
        "webvtt" -> "WebVTT"
        "mov_text" -> "MP4 text"
        else -> codec
    }

private val SubtitleInfo.about get() = "$label, " + if (count == 0) "without any text." else "${texts(count)}, the first is “$begin”."

fun texts(count: Int) = if (count == 1) "1 text" else "$count texts"

/** What an export into this type of file does with the subtitles, if there are any. */
@Composable
fun SubtitlePlan(draft: Draft, segments: List<Segment>, container: Container, leaveOut: Set<Fact>) {
    if (container.isRaw) return
    val all = remember(draft, segments) { (draft.subtitles ?: SubtitleTrack.allOf(segments)).kept(segments, emptySet()) }
    if (all.isEmpty()) return
    fun count(n: Int) = if (n == 1) "1 subtitle track" else "$n subtitle tracks"
    if (!container.storesSubtitles) return Warning("${container.label} files made by this app hold no subtitles, so ${count(all.size)} will be missing. MP4, MOV and MKV files can hold them.")
    val kept = all.kept(segments, leaveOut)
    if (kept.isNotEmpty()) Text("Keeps ${count(kept.size)}: ${kept.joinToString { Languages.nameOf(it.language) }}")
    if (kept.size < all.size) Text("Leaves out ${count(all.size - kept.size)}, as the text says where the camera was.")
    val videos = segments.map { it.source }.distinct()
    val styles = kept.map { track -> track.infoIn(videos).values }.filter { infos -> infos.any { it.hasStyles } }
    if (styles.isEmpty()) return
    if (!container.storesStyles) Warning("${container.label} files keep the words of ASS subtitles, but not their places, fonts and effects. MKV files keep all of that.")
    else if (styles.any { infos -> infos.distinctBy { it.codec to it.styles }.size > 1 })
        Warning("The ASS subtitles of these videos have different styles, so the result has only their words, without places, fonts and effects.")
}

/** Asks how an old file writes its letters, as nothing in the file says so. */
@Composable
private fun CodingDialog(unread: UnreadSubtitles, onAnswer: (String?) -> Unit) {
    var coding by rememberSaveable { mutableStateOf(SubtitleFile.CODINGS.first().first) }
    val lines = remember(unread, coding) {
        SubtitleFile.decode(unread.bytes, coding).lines().filter { line -> line.any { it.code > 127 } }.take(5).map { it.replace(STYLE, "").trim().take(80) }
    }
    AlertDialog(
        onDismissRequest = { onAnswer(null) },
        title = { Text("Which letters are right?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Text("${unread.name} does not say how its letters are stored. Choose the kind with which these lines look right:")
                RayCard { Text(lines.joinToString("\n")) }
                Picker(nameOfCoding(coding), SubtitleFile.CODINGS.map { it.first }, ::nameOfCoding) { coding = it }
            }
        },
        confirmButton = { TextButton({ onAnswer(coding) }) { Text("Use") } },
        dismissButton = { TextButton({ onAnswer(null) }) { Text("Cancel") } },
    )
}

/** What subtitle files write between the words. */
private val STYLE = Regex("<[^>]*>|\\{[^}]*\\}")

private fun nameOfCoding(coding: String) = SubtitleFile.CODINGS.first { it.first == coding }.second
