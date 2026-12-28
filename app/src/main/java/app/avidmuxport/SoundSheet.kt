// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.ui.platform.LocalContext
import app.avidmuxport.engine.Beats
import app.avidmuxport.engine.Ducking
import android.media.MediaCodecList
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.avidmuxport.engine.AudioTrack
import app.avidmuxport.engine.Channels
import app.avidmuxport.engine.Compression
import app.avidmuxport.engine.Container
import app.avidmuxport.engine.Draft
import app.avidmuxport.engine.Edit
import app.avidmuxport.engine.Encoding
import app.avidmuxport.engine.EngineException
import app.avidmuxport.engine.ExportMode
import app.avidmuxport.engine.Exporter
import app.avidmuxport.engine.Languages
import app.avidmuxport.engine.Level
import app.avidmuxport.engine.PlannedTrack
import app.avidmuxport.engine.Segment
import app.avidmuxport.engine.SoundCodec
import app.avidmuxport.engine.SoundShape
import app.avidmuxport.engine.SoundContainer
import app.avidmuxport.engine.SoundFrom
import app.avidmuxport.engine.SoundTrack
import app.avidmuxport.engine.changed
import app.avidmuxport.engine.channelsFor
import app.avidmuxport.engine.duplicated
import app.avidmuxport.engine.formatFor
import app.avidmuxport.engine.moved
import app.avidmuxport.engine.removed
import app.avidmuxport.engine.soundModel
import app.avidmuxport.engine.sourceTrack
import app.avidmuxport.engine.trackFor
import app.avidmuxport.engine.withDefault
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The audio tracks of the result, and everything that can be done with them. */
@Composable
fun SoundSheet(state: EditorState, draft: Draft, model: EditorViewModel, onDismiss: () -> Unit) {
    val main = state.main ?: return
    val segments = draft.timeline.segments
    val tracks = state.soundTracks
    val videoTracks = soundModel(main.source, segments).info.audio
    Sheet("Audio", onDismiss) {
        Small(
            if (draft.sound == null) "Exports have the audio tracks of ${main.name}. Changes here can be undone like any other."
            else "Exports have these audio tracks. Playing lets you hear one of them.",
        )
        state.message?.let { Notice(it, model::dismissMessage) }
        if (tracks.isEmpty()) Text(
            if (videoTracks.isEmpty()) "These videos have no sound." else "All audio tracks are removed. Exports will have no sound.",
            color = if (videoTracks.isEmpty()) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
        )
        val mixed = tracks.count { it.mixed }
        if (mixed > 0) Small(
            if (mixed == 1) "Mark a second track with \"Mix\" to hear them together."
            else "The $mixed tracks marked \"Mix\" are heard and exported as one. Where that gets too loud, it is turned down, and the export says by how much.",
        )
        tracks.forEachIndexed { i, track -> TrackCard(state, draft, main, tracks, i, track, model, onDismiss) }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            if (videoTracks.isNotEmpty()) Picker(
                "Add video track", videoTracks.indices.toList(), { "Track ${it + 1}: ${describe(videoTracks[it])}" }, Modifier.weight(1f),
            ) { n ->
                val new = SoundTrack.allOf(videoTracks) { SoundFrom.Videos(it) }[n]
                model.changeSound { all -> all + new.copy(isDefault = all.isEmpty()) }
            }
            val files = rememberLauncherForActivityResult(OpenMultipleDocuments()) { uris: List<Uri> -> model.addSounds(uris) }
            FilledTonalButton({ files.launch(arrayOf("audio/*", "video/*", "application/ogg", "application/octet-stream")) }, Modifier.weight(1f)) {
                Text("Add audio file")
            }
        }
        Small("Added files start with the edited video and run on across its cuts.")
        RecordButton(model, onDismiss)
        BeatSettings(state, draft, model)
        if (draft.sound != null) TextButton({ model.resetSound() }, Modifier.align(Alignment.End)) { Text("Back to the video's own tracks") }
        state.opening?.let {
            LinearProgressIndicator({ it }, Modifier.fillMaxWidth())
            TextButton(model::cancelOpening, Modifier.align(Alignment.End)) { Text("Cancel") }
        }
    }
    state.measuring?.let { progress ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Looking for the highest peak…") },
            text = { LinearProgressIndicator({ progress }, Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(model::cancelMeasuring) { Text("Cancel") } },
        )
    }
}

private fun describe(track: AudioTrack): String =
    track.label + if (track.language.isEmpty() || track.language == SoundTrack.UNKNOWN_LANGUAGE) "" else ", ${Languages.nameOf(track.language)}"

@Composable
private fun TrackCard(
    state: EditorState, draft: Draft, main: OpenVideo, tracks: List<SoundTrack>, i: Int, track: SoundTrack, model: EditorViewModel,
    onExport: () -> Unit,
) {
    val segments = draft.timeline.segments
    val source = track.sourceTrack(main.source, segments)
    fun change(edit: (SoundTrack) -> SoundTrack) = model.changeSound { it.changed(i, edit) }
    var open by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 12.dp), Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Track ${i + 1}: ${Languages.nameOf(track.language)}", Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                var more by remember { mutableStateOf(false) }
                Box {
                    IconButton({ more = true }) { Icon(painterResource(R.drawable.ic_more), "More for track ${i + 1}") }
                    DropdownMenu(more, onDismissRequest = { more = false }) {
                        @Composable
                        fun item(label: String, enabled: Boolean = true, action: () -> Unit) =
                            DropdownMenuItem(text = { Text(label) }, enabled = enabled, onClick = { more = false; action() })
                        item("Move up", i > 0) { model.changeSound { it.moved(i, i - 1) } }
                        item("Move down", i < tracks.lastIndex) { model.changeSound { it.moved(i, i + 1) } }
                        item("Duplicate") { model.changeSound { it.duplicated(i) } }
                        if (track.from is SoundFrom.Added) item("Line up with the video's sound") { model.lineUpTrack(i) }
                        item("Save as audio file…") { model.pause(); saving = true }
                        item("Remove") { model.changeSound { it.removed(i) } }
                    }
                }
            }
            Small(sourceText(state, track, source))
            for (note in notes(state, draft, track)) Small(note)
            Small(resultText(track, source))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(state.heardNumber == i, { model.hear(i) }, { Text("Hear this") })
                FilterChip(track.isDefault, { model.changeSound { it.withDefault(i) } }, { Text("Default") })
                if (tracks.size > 1 || track.mixed) FilterChip(track.mixed, { change { it.copy(mixed = !it.mixed) } }, { Text("Mix") })
                FilterChip(open, { open = !open }, { Text(if (open) "Fewer settings" else "Settings") })
            }
            if (open) TrackSettings(draft, track, source, { model.normalize(i) }, { model.editCurve(i); onExport() }, ::change)
        }
    }
    if (saving) SaveSoundSheet(state, draft, i, { edit, file ->
        saving = false
        model.exportSound(edit, i, file)
        onExport() // the editor below shows the progress and the outcome
    }) { saving = false }
}

/** Where the sound comes from. */
private fun sourceText(state: EditorState, track: SoundTrack, source: AudioTrack?): String = when (val from = track.from) {
    is SoundFrom.Videos -> "Track ${from.track + 1} of the video" + (source?.let { ": ${it.label}" } ?: "")
    is SoundFrom.Added -> "${state.sounds[from.file]?.name ?: "Added file"}: ${source?.label}, ${formatTime(from.file.durationUs)}"
    is SoundFrom.Layer -> error("only in exports")
}

/** Where this track differs from what one would expect. */
private fun notes(state: EditorState, draft: Draft, track: SoundTrack): List<String> = when (val from = track.from) {
    is SoundFrom.Videos -> draft.timeline.segments.map { it.source }.distinct().mapNotNull { video ->
        val name = state.videos[video]?.name
        when (val used = video.trackFor(from.track)) {
            from.track -> null
            null -> "$name has no sound, so its parts will be silent."
            else -> "$name has only ${video.info.audio.size} audio track${if (video.info.audio.size > 1) "s" else ""}. Its parts use track ${used + 1}."
        }
    }
    is SoundFrom.Added -> {
        val end = from.file.durationUs + track.shiftMs * 1000L
        val length = draft.timeline.durationUs
        listOfNotNull(
            when {
                end <= 0 || track.shiftMs * 1000L >= length -> "Moved this far, nothing of it is heard."
                end < length - 50_000 -> "It ends ${formatTime(length - end)} before the video. The rest will be silent."
                end > length + 50_000 -> "It is ${formatTime(end - length)} longer than the video. The rest is cut off."
                else -> null
            },
        )
    }
    is SoundFrom.Layer -> emptyList()
}

/** What exports do with it, as far as the settings alone say. */
private fun resultText(track: SoundTrack, source: AudioTrack?): String = when {
    track.encoding == null && !track.isProcessed -> "Copied without loss where possible" + if (track.shiftMs == 0) "." else ", moved by ${track.shiftMs} ms."
    else -> "Converted to ${track.formatFor(source ?: AudioTrack("", 2, 48000, "")).label}." +
        if (track.encoding == null) " Its settings change the sound itself, so it cannot be copied." else ""
}

@Composable
private fun TrackSettings(
    draft: Draft, track: SoundTrack, source: AudioTrack?, onNormalize: () -> Unit, onCurve: () -> Unit, change: ((SoundTrack) -> SoundTrack) -> Unit,
) {
    var choosingLanguage by remember { mutableStateOf(false) }
    var mapping by remember { mutableStateOf(false) }
    Setting("Language") { TextButton({ choosingLanguage = true }) { Text(Languages.nameOf(track.language)) } }
    NumberSetting(
        "Move by", "ms", track.shiftMs.toString(), "Later if positive, earlier if negative. " +
            if (track.from is SoundFrom.Added) "Against the edited video." else "Against the picture it belongs to; removed parts stay out.",
        { it.toDoubleOrNull()?.toInt()?.takeIf { ms -> ms in -SoundTrack.MAX_SHIFT_MS..SoundTrack.MAX_SHIFT_MS } },
    ) { ms -> change { it.copy(shiftMs = ms) } }

    val level = track.level
    NumberSetting(
        "Volume", "dB", if (level is Level.Gain) plain(level.gainDb) else "", "From −30 to +30 dB. 0 leaves it as it is.",
        { it.toDoubleOrNull()?.takeIf { db -> db in -Level.MAX_DB..Level.MAX_DB } },
    ) { db -> change { it.copy(level = Level.Gain(db)) } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        FilterChip(level is Level.Normalized, {
            if (level is Level.Normalized) change { it.copy(level = Level.None) } else onNormalize()
        }, { Text("Normalize") })
        if (level is Level.Normalized) {
            val stale = track.needsMeasuring(draft.exportSegments)
            if (stale) TextButton(onNormalize) { Text("Measure again") }
        }
    }
    if (level is Level.Normalized) Small(normalText(level, track.needsMeasuring(draft.exportSegments)))

    val shape = track.shape
    fun shaped(edit: (SoundShape) -> SoundShape) = change { it.copy(shape = edit(it.shape)) }
    Setting("Compression") { Picker(shape.compression.label, Compression.entries, Compression::label) { c -> shaped { it.copy(compression = c) } } }
    Small("Brings loud and quiet parts closer together, for speech or a noisy place. It comes before the volume and normalizing. The waveform shows the sound without it and the bands.")
    @Composable
    fun band(name: String, db: Int, set: (SoundShape, Int) -> SoundShape) = Setting(name) {
        Picker(dbName(db), SoundShape.BAND.reversed().toList(), ::dbName) { v -> shaped { set(it, v) } }
    }
    band("Bass", shape.bassDb) { it, v -> it.copy(bassDb = v) }
    band("Middle", shape.middleDb) { it, v -> it.copy(middleDb = v) }
    band("Treble", shape.trebleDb) { it, v -> it.copy(trebleDb = v) }
    Setting("Pitch") { Picker(semitones(shape.pitch), SoundShape.PITCH.reversed().toList(), ::semitones) { v -> shaped { it.copy(pitch = v) } } }
    if (track.from is SoundFrom.Added) {
        Setting("Tempo") { Picker(tempoName(track.tempo), TEMPOS, ::tempoName) { v -> change { it.copy(tempo = v) } } }
        Small("The pitch stays when the tempo changes, and the length when the pitch changes. The file starts where it is moved to, and its tempo counts from there.")
    } else Small("The length stays when the pitch changes. The sound of the videos follows the speed of their parts.")

    Setting("Fade in") { Picker(fadeName(track.fadeInMs), TRACK_FADES, ::fadeName) { ms -> change { it.copy(fadeInMs = ms) } } }
    Setting("Fade out") { Picker(fadeName(track.fadeOutMs), TRACK_FADES, ::fadeName) { ms -> change { it.copy(fadeOutMs = ms) } } }
    Small("At the start and the end of what is exported. Fades of the picture fade the sound of their part too, unless that is turned off there.")
    Setting("Volume curve") {
        TextButton(onCurve) { Text("Change on the timeline") }
        if (track.curve.isNotEmpty()) TextButton({ change { it.copy(curve = emptyList()) } }) { Text("Remove") }
    }
    Small(
        if (track.curve.isEmpty()) "Points on the waveform that make the sound louder or quieter, from −40 to +12 dB, after the volume."
        else "${track.curve.size} point${if (track.curve.size > 1) "s" else ""}, from ${decibels(track.curve.minOf { it.db })} to ${decibels(track.curve.maxOf { it.db })}. " +
            "They stay at their time when parts are cut or moved.",
    )

    DuckingSettings(track, change)

    val codec = track.encoding?.codec
    val many = source != null && source.channels > 6
    Setting("Channels") {
        val counts = Channels.COUNTS.filter { it <= (codec?.maxChannels ?: 6) }
        val now = when (val c = track.channels) {
            Channels.Same -> if (many) "Stereo mix" else "As they are"
            is Channels.Mix -> "Mix to ${Channels.label(c.count)}"
            is Channels.Map -> "Chosen, ${Channels.label(c.inputs.size)}"
        }
        Picker(now, listOf<Int?>(null) + counts + listOf(-1), {
            when (it) { null -> if (many) "Stereo mix" else "As they are"; -1 -> "Choose each channel…"; else -> "Mix to ${Channels.label(it)}" }
        }) { n ->
            when (n) {
                null -> change { it.copy(channels = Channels.Same) }
                -1 -> mapping = true
                else -> change { it.copy(channels = Channels.Mix(n)) }
            }
        }
    }
    Setting("Sample rate") {
        val rates = SoundTrack.RATES.filter { codec == null || codec.takesRate(it) }
        fun name(rate: Int?) = rate?.let(::kilohertz) ?: "As it is"
        Picker(name(track.rate), listOf<Int?>(null) + rates, ::name) { rate -> change { it.copy(rate = rate) } }
    }
    Setting("Format") {
        fun name(c: SoundCodec?) = c?.label ?: if (track.isProcessed) "Automatic (AAC)" else "Copy"
        Picker(name(codec), listOf<SoundCodec?>(null) + SoundCodec.entries, ::name) { c ->
            change { t ->
                val count = when (val ch = t.channels) { Channels.Same -> 0; is Channels.Mix -> ch.count; is Channels.Map -> ch.inputs.size }
                t.copy(
                    encoding = c?.let { Encoding(it) }, rate = t.rate?.takeIf { c == null || c.takesRate(it) },
                    channels = if (c != null && count > c.maxChannels) Channels.Mix(2) else t.channels,
                )
            }
        }
        if (codec != null && source != null) {
            val format = track.formatFor(source)
            if (codec.isLossless) Picker("${format.bits}-bit", Encoding.BITS, { "$it-bit" }) { bits -> change { it.copy(encoding = Encoding(codec, bits = bits)) } }
            else Picker("${format.kbps} kbit/s", codec.bitratesFor(format.channels, format.rate), { "$it kbit/s" }) { k ->
                change { it.copy(encoding = Encoding(codec, kbps = k)) }
            }
        }
    }
    if (codec != null) {
        val without = Container.entries.filter { !it.isRaw && codec !in Exporter.codecsFor(it) }
        if (without.isNotEmpty()) Small("${codec.label} is not offered in ${listOfNames(without.map { it.label }, "or")} files.")
        val playable by produceState(true, codec) { value = withContext(Dispatchers.Default) { canPlay(codec) } }
        if (!playable) Text(
            "This phone cannot decode ${codec.label}. Many other phones cannot either, so the result may be silent there.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
        )
    }

    if (choosingLanguage) TypingDialog({ choosingLanguage = false }) { tight ->
        LanguageEntry(tight, { choosingLanguage = false }) { code -> choosingLanguage = false; change { it.copy(language = code) } }
    }
    if (mapping) MappingDialog(track, source, codec?.maxChannels ?: 6, { mapping = false }) { inputs ->
        mapping = false
        change { it.copy(channels = Channels.Map(inputs)) }
    }
}

/** Records the voice while the edit plays. The microphone is asked for only here. */
@Composable
private fun RecordButton(model: EditorViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var refused by remember { mutableStateOf(false) }
    fun record() {
        onDismiss()
        model.record()
    }
    val ask = rememberLauncherForActivityResult(RequestPermission()) { granted -> if (granted) record() else refused = true }
    FilledTonalButton({
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) record()
        else ask.launch(Manifest.permission.RECORD_AUDIO)
    }) { Text("Record voice") }
    Small(
        if (refused) "Without the permission for the microphone, nothing is recorded. Android's settings of the app can allow it."
        else "Plays from the current frame and records until you stop. With headphones, the microphone does not hear the video.",
    )
}

/** The beats of the music, which dragged things snap to. */
@Composable
private fun BeatSettings(state: EditorState, draft: Draft, model: EditorViewModel) {
    val beats = draft.beats
    Setting("Beats") {
        if (state.soundTracks.isNotEmpty()) TextButton({ model.findBeatsIn(state.heardNumber) }) { Text("Find in track ${state.heardNumber + 1}") }
        if (beats != null) TextButton({ model.changeBeats { null } }) { Text("Remove beats") }
    }
    Small(
        if (beats == null) "Beats show on the timeline, and markers and parts snap to them."
        else "${beats.within(draft.timeline.durationUs).size} beats on the timeline.",
    )
    NumberSetting(
        "Tempo", "per minute", beats?.perMinute?.let(::plain).orEmpty(), "By hand, ${plain(Beats.TEMPO.start)} to ${plain(Beats.TEMPO.endInclusive)}",
        { it.toDoubleOrNull()?.takeIf { n -> n in Beats.TEMPO } },
    ) { n -> model.changeBeats { it.copy(perMinute = n) } }
    if (beats == null) return
    if (beats.perMinute != null && beats.found.isNotEmpty()) TextButton({ model.changeBeats { it.copy(perMinute = null) } }) { Text("Use the found beats") }
    val most = Beats.MOST_SHIFT_US / 1000
    NumberSetting("Shift beats", "ms", "${beats.shiftUs / 1000}", "Later if positive", { it.toLongOrNull()?.takeIf { ms -> ms in -most..most } }) { ms ->
        model.changeBeats { it.copy(shiftUs = ms * 1000) }
    }
}

/** Quieter while someone speaks in the sound that this track is mixed with. */
@Composable
private fun DuckingSettings(track: SoundTrack, change: ((SoundTrack) -> SoundTrack) -> Unit) {
    val ducking = track.ducking
    Setting("Ducking") {
        FilterChip(ducking != null, { change { it.copy(ducking = if (ducking == null) Ducking() else null) } }, { Text("Quieter while someone speaks") })
    }
    if (ducking == null) return
    Small("Speech is looked for in the other tracks marked \"Mix\" and in the sound of layers.")
    @Composable
    fun number(name: String, unit: String, now: Int, range: IntRange, set: (Ducking, Int) -> Ducking) =
        NumberSetting(name, unit, "$now", "${range.first} to ${range.last}", { it.toIntOrNull()?.takeIf { n -> n in range } }) { n ->
            change { it.copy(ducking = set(ducking, n)) }
        }
    number("Depth", "dB", ducking.depthDb, Ducking.DEPTH) { d, n -> d.copy(depthDb = n) }
    number("Attack", "ms", ducking.attackMs, Ducking.ATTACK_MS) { d, n -> d.copy(attackMs = n) }
    number("Release", "ms", ducking.releaseMs, Ducking.RELEASE_MS) { d, n -> d.copy(releaseMs = n) }
}

private fun dbName(db: Int) = if (db == 0) "As it is" else if (db > 0) "+$db dB" else "−${-db} dB"

private fun semitones(n: Int) = when {
    n == 0 -> "As it is"
    abs(n) == 1 -> (if (n > 0) "+1" else "−1") + " semitone"
    else -> (if (n > 0) "+$n" else "−${-n}") + " semitones"
}

private val TEMPOS = listOf(25, 33, 50, 67, 75, 80, 90, 100, 110, 125, 150, 175, 200, 250, 300, 400)
private fun tempoName(percent: Int) = if (percent == 100) "As it is" else "$percent %"

private val TRACK_FADES = listOf(0, 500, 1000, 2000, 3000, 5000, 10_000)
private fun fadeName(ms: Int) = if (ms == 0) "None" else "${plain(ms / 1000.0)} s"

private fun normalText(level: Level.Normalized, stale: Boolean): String {
    val peak = level.measured ?: return "The peak is measured when exporting."
    val db = peak.db ?: return "There is only silence, which is left alone."
    return "Highest peak ${decibels(db)}, so the volume changes by ${decibels(level.gainDb)} to reach ${decibels(Level.NORMAL_DB)}." +
        if (stale) " The edit has changed since, so the peak is measured again when exporting." else ""
}

/** Whether the phone has a decoder. PCM needs none. */
private fun canPlay(codec: SoundCodec): Boolean {
    val type = when (codec) {
        SoundCodec.Aac -> "audio/mp4a-latm"
        SoundCodec.Ac3 -> "audio/ac3"
        SoundCodec.Flac -> "audio/flac"
        SoundCodec.Opus -> "audio/opus"
        SoundCodec.Mp3 -> "audio/mpeg"
        SoundCodec.Pcm -> return true
    }
    return MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { c -> !c.isEncoder && c.supportedTypes.any { it.equals(type, ignoreCase = true) } }
}

@Composable
fun Small(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun Setting(name: String, content: @Composable () -> Unit) =
    FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        // With large text the controls go to the next line, so that the name keeps its words whole.
        Text(name, Modifier.weight(1f).align(Alignment.CenterVertically), style = MaterialTheme.typography.bodyMedium)
        content()
    }

/** A number that counts once the user confirms it, so that typing makes one undo step only. */
@Composable
fun <T : Any> NumberSetting(name: String, unit: String, now: String, hint: String, read: (String) -> T?, onSet: (T) -> Unit) {
    var text by remember(now) { mutableStateOf(now) }
    val value = read(text.trim().replace(',', '.').replace('−', '-'))
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        OutlinedTextField(
            text, { text = it }, Modifier.weight(1f).semantics { contentDescription = "$name in $unit" }, singleLine = true,
            isError = text != now && value == null, label = { Text("$name ($unit)") },
            supportingText = if (keyboardIsTight()) null else ({ Text(hint) }),
            // Number keyboards of some phones have no minus.
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { value?.let(onSet) }),
        )
        TextButton({ value?.let(onSet) }, enabled = text != now && value != null) { Text("Set") }
    }
}

/** A button that shows the current choice and opens a menu with all of them. */
@Composable
fun <T> Picker(now: String, all: List<T>, label: (T) -> String, modifier: Modifier = Modifier, onChoose: (T) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box(modifier) {
        FilledTonalButton({ menu = true }, if (modifier == Modifier) Modifier else Modifier.fillMaxWidth()) { Text(now) }
        DropdownMenu(menu, onDismissRequest = { menu = false }) {
            for (choice in all) DropdownMenuItem(text = { Text(label(choice)) }, onClick = { menu = false; onChoose(choice) })
        }
    }
}

/** What is in the dialog for choosing a language. */
@Composable
fun LanguageEntry(tight: Boolean, onDismiss: () -> Unit, onChoose: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val found = remember(text) { Languages.search(text) }
    val position = rememberLazyListState()
    val languages: @Composable (Modifier) -> Unit = { modifier ->
        LazyColumn(modifier, position) {
            items(found, { it.code }) { TextButton({ onChoose(it.code) }, Modifier.fillMaxWidth()) { Text("${it.name} (${it.code})", Modifier.weight(1f)) } }
            if (found.isEmpty()) item { Small("No language matches.") }
        }
    }
    Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Always in this place, as the keyboard would close if it moved to another one.
            OutlinedTextField(text, { text = it }, Modifier.weight(1f), singleLine = true, label = { Text("Language or code", maxLines = 1) })
            if (tight) languages(Modifier.weight(1f).heightIn(max = 72.dp))
            TextButton(onDismiss) { Text("Cancel") }
        }
        if (!tight) languages(Modifier.weight(1f, fill = false).heightIn(max = 400.dp))
    }
}

/** Chooses the input for each output channel. */
@Composable
private fun MappingDialog(track: SoundTrack, source: AudioTrack?, maxChannels: Int, onDismiss: () -> Unit, onChoose: (List<Int?>) -> Unit) {
    val have = source?.channels ?: 2
    val names = Channels.names(have)
    val before = (track.channels as? Channels.Map)?.inputs
    val start = before ?: (source?.let(track::channelsFor) ?: 2).let { n -> List(if (n in Channels.COUNTS) n else 2) { i -> i.takeIf { it < have } } }
    var inputs by remember { mutableStateOf(start.take(maxChannels)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose each channel") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Chips(Channels.COUNTS.filter { it <= maxChannels }, inputs.size, Channels::label) { n -> inputs = List(n) { inputs.getOrNull(it) ?: it.takeIf { c -> c < have } } }
                inputs.forEachIndexed { out, input ->
                    fun name(n: Int?) = n?.let { names.getOrElse(it) { _ -> "Channel ${it + 1}" } } ?: "Silence"
                    Setting(Channels.names(inputs.size)[out]) {
                        Picker(name(input), (0..<have).toList<Int?>() + null, ::name) { n -> inputs = inputs.toMutableList().apply { this[out] = n } }
                    }
                }
            }
        },
        confirmButton = { TextButton({ onChoose(inputs) }) { Text("Use") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

/** What an export does to one track, for reading before it starts. */
fun PlannedTrack.text(number: Int?): String =
    (number?.let { "Track ${it + 1}, ${Languages.nameOf(track.language)}: " } ?: "") +
        (format?.let { "converted to ${it.label}." } ?: "copied (${source?.label}).") + reason?.let { " $it" }.orEmpty()

/** Asks before saving one track of the exported part as an audio file. */
@Composable
private fun SaveSoundSheet(state: EditorState, draft: Draft, track: Int, onSave: (Edit, SoundContainer) -> Unit, onDismiss: () -> Unit) {
    val segments: List<Segment> = remember(draft) { draft.exportSegments }
    val edit = remember(draft) {
        Edit(state.mainOf(segments).source, segments, ExportMode.Copy, tracks = state.soundTracks, startUs = draft.exportStartUs, layers = draft.exportLayers)
    }
    val plan by produceState<Result<Pair<PlannedTrack, SoundContainer>>?>(null, edit) {
        value = withContext(Dispatchers.IO) {
            try {
                Result.success(Exporter.planSoundFile(edit, track))
            } catch (e: EngineException) {
                Result.failure(e)
            }
        }
    }
    val (planned, file) = plan?.getOrNull() ?: (null to null)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save track ${track + 1} as audio file") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(draft.exportText + ", ${formatTime(edit.durationUs)}, to Music/AvidmuxPort.")
                plan?.exceptionOrNull()?.let { Text(it.message!!, color = MaterialTheme.colorScheme.error) }
                if (planned != null) Text("${file!!.label} file, ${planned.text(null)}")
                if (file?.opensInAndroid == false) Text(
                    "Android itself may not open ${file.label} files. Players with a reader of their own can.",
                    color = MaterialTheme.colorScheme.error,
                )
                Small("To save it in another format, choose that in the settings of the track.")
            }
        },
        confirmButton = { Button({ onSave(edit, file!!) }, enabled = file != null) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
