// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.reelseam.addon.AddOn
import app.reelseam.engine.Draft
import app.reelseam.engine.ShownCaption
import app.reelseam.engine.captionAt
import app.reelseam.engine.with
import java.util.Locale

/** How long a text is that the user adds, until it gets other times. */
private const val NEW_US = 2_000_000L

/** Offers to write down what is said, or says what is missing for it. */
@Composable
fun MakeCaptions(state: EditorState, model: EditorViewModel, onStarted: () -> Unit) {
    val context = LocalContext.current
    var found by remember { mutableStateOf(findAddOn(context, AddOn.CAPTIONS)) }
    // The user may have installed it meanwhile.
    LifecycleResumeEffect(Unit) {
        found = findAddOn(context, AddOn.CAPTIONS)
        onPauseOrDispose {}
    }
    Heading("Captions from speech")
    when (val addOn = found) {
        is FoundAddOn.Ready -> {
            val tracks = state.soundTracks
            if (tracks.isEmpty()) return Small("There is no sound to listen to.")
            var number by rememberSaveable { mutableStateOf(state.heardNumber) }
            var language by rememberSaveable { mutableStateOf<String?>(null) }
            fun name(l: String?) = l?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH) } ?: "Automatic"
            Small("The add-on writes down what is said, on this phone and without the internet. It makes mistakes, so read the result.")
            Setting("Language") { Picker(name(language), listOf(null) + addOn.languages.sortedBy(::name), ::name) { language = it } }
            if (tracks.size > 1) Setting("Listen to") { Picker("Audio track ${number + 1}", tracks.indices.toList(), { "Audio track ${it + 1}" }) { number = it } }
            RayTertiaryButton({ tracks.getOrNull(number)?.let { onStarted(); model.makeCaptions(addOn, it, language) } }, Modifier.fillMaxWidth()) { Text("Make captions") }
        }
        else -> {
            Small(
                if (addOn is FoundAddOn.Unusable) addOn.why
                else "ReelSeam can write down what is said, on this phone and without the internet. For this it needs the free add-on “ReelSeam Captions” (about 65 MB), which is an app of its own.",
            )
            RayTertiaryButton({
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, "$APP_SOURCE/releases".toUri()))
                } catch (_: ActivityNotFoundException) {
                    model.cannotBrowse()
                }
            }, Modifier.fillMaxWidth()) { Text("Open the download page") }
        }
    }
}

/** The [texts] of subtitle track [number], to be read and, if they are [current], corrected: the numbers of old ones can be those of others. */
@Composable
fun CaptionSheet(state: EditorState, draft: Draft, number: Int, texts: List<ShownCaption>, current: Boolean, model: EditorViewModel, onDismiss: () -> Unit, onGoTo: () -> Unit) = Sheet("Texts of track ${number + 1}", onDismiss) {
    var changing by remember { mutableStateOf<ShownCaption?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    val here = draft.timeline.startUs(draft.frame)
    val position = rememberLazyListState(texts.indexOfLast { it.fromUs <= here }.coerceAtLeast(0))
    val save = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { it?.let { uri -> model.saveCaptions(number, uri) } }
    state.message?.let { Notice(it, model::dismissMessage) }
    if (texts.isEmpty()) Small("No text of this track is in the edit.")
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.6f).dp), position) {
        itemsIndexed(texts) { _, shown ->
            Column(Modifier.fillMaxWidth().clickable(current, "Change") { changing = shown }.padding(vertical = 8.dp)) {
                Text("${formatTime(shown.fromUs)} – ${formatTime(shown.toUs)}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(shown.caption.text, style = MaterialTheme.typography.bodyMedium)
            }
            HorizontalDivider()
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton({ adding = true }) { Text("Add text at the current frame…") }
        TextButton({ save.launch((state.main?.name?.substringBeforeLast('.') ?: "Captions") + ".srt") }) { Text("Save as SRT…") }
    }
    Small("The SRT file gets the texts of the marked part, with times that count from its start.")

    changing?.let { shown ->
        CaptionDialog(shown.caption.text, shown.fromUs, shown.toUs, draft.timeline.durationUs, false, { changing = null }, {
            changing = null
            onGoTo()
            model.goToTime(shown.fromUs)
        }) { text, from, to ->
            changing = null
            model.changeCaptions(number) { timeline, all ->
                val new = when {
                    text == null -> null
                    // The times of the file are more exact than what the user sees, and a text that is seen only in part keeps the rest.
                    from == null && to == null -> shown.caption.copy(text = text)
                    else -> timeline.captionAt(shown.video, from ?: shown.fromUs, to ?: shown.toUs, text) ?: shown.caption.copy(text = text)
                }
                all.with(shown.video, shown.index, new)
            }
        }
    }
    if (adding) CaptionDialog("", here, minOf(here + NEW_US, draft.timeline.durationUs), draft.timeline.durationUs, true, { adding = false }, {}) { text, from, to ->
        adding = false
        val start = from ?: here
        model.changeCaptions(number) { timeline, all ->
            // A text for the edit itself, if the track has such, or else for the video that is seen then.
            val video = if (null in all.files) null else timeline.run { segments[segmentAt(frameAt(start))].source }
            timeline.captionAt(video, start, to ?: (start + NEW_US), text.orEmpty())?.let { all.with(video, null, it) } ?: all
        }
    }
}

/** Gives [onDone] the text, or null to remove it, and each time that has changed. */
@Composable
private fun CaptionDialog(start: String, fromUs: Long, toUs: Long, lengthUs: Long, isNew: Boolean, onDismiss: () -> Unit, onGoTo: () -> Unit, onDone: (String?, Long?, Long?) -> Unit) = TypingDialog(onDismiss) { tight ->
    var text by rememberSaveable { mutableStateOf(start) }
    var from by rememberSaveable { mutableStateOf(formatTime(fromUs)) }
    var to by rememberSaveable { mutableStateOf(formatTime(toUs)) }
    val a = parseTime(from)
    val b = parseTime(to)
    val fits = a != null && b != null && a < b && a < lengthUs
    Column(Modifier.padding(horizontal = 24.dp, vertical = if (tight) 8.dp else 24.dp), Arrangement.spacedBy(if (tight) 4.dp else 12.dp)) {
        if (!tight) Text(if (isNew) "Add a text" else "Change the text", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Text") }, minLines = if (tight) 1 else 2, maxLines = if (tight) 1 else 5)
        if (!tight) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(from, { from = it }, Modifier.weight(1f), label = { Text("From") }, singleLine = true, isError = !fits)
            OutlinedTextField(to, { to = it }, Modifier.weight(1f), label = { Text("To") }, singleLine = true, isError = !fits)
        }
        FlowRow(Modifier.align(Alignment.End)) {
            if (!isNew) {
                TextButton({ onDone(null, null, null) }) { Text("Remove") }
                TextButton(onGoTo) { Text("Go to") }
            }
            TextButton(onDismiss) { Text("Cancel") }
            TextButton({ onDone(text.trim(), a.takeIf { from != formatTime(fromUs) }, b.takeIf { to != formatTime(toUs) }) }, enabled = fits && text.isNotBlank()) { Text(if (isNew) "Add" else "Save") }
        }
    }
}
