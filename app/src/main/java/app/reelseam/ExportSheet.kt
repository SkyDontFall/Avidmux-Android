// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.reelseam.engine.Container
import app.reelseam.engine.Conversion
import app.reelseam.engine.CopyPlan
import app.reelseam.engine.Draft
import app.reelseam.engine.Edit
import app.reelseam.engine.EngineException
import app.reelseam.engine.ExportChoices
import app.reelseam.engine.ExportMode
import app.reelseam.engine.Exporter
import app.reelseam.engine.Extras
import app.reelseam.engine.FrameRate
import app.reelseam.engine.Look
import app.reelseam.engine.MovedCut
import app.reelseam.engine.NewPicture
import app.reelseam.engine.OutputPicture
import app.reelseam.engine.PlannedTrack
import app.reelseam.engine.Segment
import app.reelseam.engine.SizePlan
import app.reelseam.engine.Sound
import app.reelseam.engine.Tag
import app.reelseam.engine.Timeline
import app.reelseam.engine.VideoInfo
import app.reelseam.engine.VideoSettings
import app.reelseam.engine.lengthUs
import app.reelseam.engine.planSize
import app.reelseam.engine.problem
import app.reelseam.engine.stores
import app.reelseam.engine.storesChapters
import app.reelseam.engine.withoutHdr
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Exports the marked part, or everything if nothing is marked. */
@Composable
fun ExportSheet(
    state: EditorState,
    draft: Draft,
    settings: Settings,
    onChoose: (ExportChoices) -> Unit,
    onUsual: (VideoSettings) -> Unit,
    onPhoneDecoder: (Boolean) -> Unit,
    onExport: (Edit, Container) -> Unit,
    onSave: (ExportJob) -> Unit,
    onGoTo: (Int) -> Unit,
    onDismiss: () -> Unit,
    /** The saved presets. It calls what it is given when one was applied. */
    presets: @Composable (applied: () -> Unit) -> Unit = {},
) {
    val exported = draft.exportFrames
    val segments = remember(draft) { draft.exportSegments }
    val main = remember(draft) { state.mainOf(segments) }
    val info = main.source.info
    val output = remember(draft) { state.output }
    /** For the frame-exact export. */
    val encoded = remember(draft) { draft.exportOutput(state.main!!.source, main.source) }
    val container = state.export.container ?: Container.defaultFor(info)
    val look = if (container.storesLook) state.export.look else Look()
    val names = remember(draft) { draft.exportChapters().size }
    /** With a [plan], for a copy that moves cuts. */
    fun extras(plan: CopyPlan? = null) = Extras(
        state.export.leaveOut, if (state.export.chapters && container.storesChapters) draft.exportChapters(plan) else emptyList(), draft.subtitles, state.export.tags,
    )
    /** Counts the presets that were applied. Fields then start again with what they set. */
    var applied by remember { mutableIntStateOf(0) }
    OptionsSheet("Export", info, container, { onChoose(state.export.copy(container = it)) }, onDismiss) {
        presets { applied++ }
        if (container.isRaw) Text(remember(draft) { rawLimits(segments, draft.exportRate(state.main!!.source)) }, style = MaterialTheme.typography.bodyMedium)
        LookSettings(state.export.look, container, state.picture) { onChoose(state.export.copy(look = it)) }
        if (container.storesLook && !container.androidTurns && (info.rotation + look.turn) % 360 != 0) Warning(
            "The file only says that the picture is turned. Android itself ignores that in ${container.label} files, so many galleries and " +
                "players will show it the wrong way round. MP4 and MOV files do not have this problem.",
        )
        Text(
            draft.exportText + (if (exported == draft.timeline.all) "" else ", frames ${exported.first}–${exported.last}") +
                ": ${formatTime(segments.lengthUs)}" +
                if (segments.size > 1) " in ${segments.size} segments" else "",
        )
        // Another app can send a video while this is open.
        key(state.main, applied) { NameField(state.exportName!!) { onChoose(state.export.copy(name = it)) } }
        val texts = remember(draft) { draft.subtitleTracks.flatMap { it.infoIn(segments.map { s -> s.source }.distinct()).values } }
        FactSettings(info, container, texts, state.export.leaveOut) { onChoose(state.export.copy(leaveOut = it)) }
        if (names > 0 && !container.isRaw) SwitchRow(
            "Save named markers as chapters", if (names == 1) "1 chapter" else "$names chapters",
            if (container.storesChapters) null else "${container.label} files cannot hold chapters.",
            state.export.chapters && container.storesChapters, container.storesChapters,
        ) { onChoose(state.export.copy(chapters = it)) }
        SubtitlePlan(draft, segments, container, state.export.leaveOut)
        key(state.main, applied) { TagSettings(container, state.export.tags) { onChoose(state.export.copy(tags = it)) } }
        val usual = settings.video
        val video = state.export.video ?: usual
        val decoding = decoding(state, segments, settings.phoneDecoder)
        val rate = remember(draft) { draft.exportRate(state.main!!.source) }
        CopyChoice(state, draft, segments, main, container, look, { edit, plan -> onExport(edit.copy(extras = extras(plan)), container) }, onGoTo)
        ReencodeChoice(
            title = "Frame-exact",
            about = "Keeps exactly the frames you chose.",
            draft = draft,
            edit = remember(draft, look, video, rate) {
                Edit(main.source, segments, ExportMode.Reencode, tracks = draft.sound, startUs = draft.exportStartUs, look = look, video = video, output = encoded, rate = rate, layers = draft.exportLayers)
            },
            container = container,
            wanted = state.export.sound,
            onSound = { onChoose(state.export.copy(sound = it)) },
            isReady = decoding.isKnown || !decoding.wanted,
            onExport = { onExport(it.copy(extras = extras(), phoneDecoder = decoding.byPhone), container) },
            settings = { EncoderSettings(video, usual, info, encoded, decoding, { onChoose(state.export.copy(video = it)) }, onUsual, onPhoneDecoder) },
        ) {
            if (decoding.wanted) decoding.problem?.let {
                Text("Decodes in software, as the phone's decoder cannot be used here. $it", style = MaterialTheme.typography.bodyMedium)
            }
            if (encoded != null || rate != null) Text(
                listOfNotNull(encoded?.size?.toString(), rate?.let { "${it.label} frames per second" }).joinToString(", ", "The result has ", "."),
                style = MaterialTheme.typography.bodyMedium,
            )
            colorText(state, draft, encoded)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            val others = segments.map { it.source }.filter { it != main.source }.distinct()
            if (others.isNotEmpty()) {
                val silent = draft.sound == null && info.audio.isNotEmpty() && others.any { it.info.audio.isEmpty() }
                Text(
                    (if (encoded == null) "Parts from other videos are fitted into the frame of ${main.name} without cropping."
                    else "Parts in another shape than ${encoded.size} are fitted as you chose under Effects.") +
                        if (silent) " Parts without sound will be silent." else "",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        val count = exported.count()
        var format by remember { mutableStateOf(PictureFormat.Png) }
        val sizes = segments.map { it.source.info.pictureSize(format, output) }.distinct()
        Choice(
            title = "Pictures",
            description = "Saves every ${if (exported == draft.timeline.all) "" else "marked "}frame as a picture, " +
                (sizes.singleOrNull() ?: "each in the size of its video") + ".",
            problem = ("There are $count frames. Pictures can be saved for up to $MAX_PICTURES frames at a " +
                "time; mark a shorter part.").takeIf { count > MAX_PICTURES },
            button = if (count == 1) "Save 1 picture" else "Save $count pictures",
            onClick = { onSave(ExportJob.Pictures(exported.map { draft.timeline.sourceFrame(it, state.outputFor(format), draft.layers) }, exported.first, state.exportName!!, format)) },
        ) {
            Chips(PictureFormat.entries, format, { it.label }) { format = it }
            when {
                format == PictureFormat.Jpeg -> segments.firstNotNullOfOrNull { jpegLoss(it.source.info, output) }?.let { Warning(it) }
                output?.isHdr ?: segments.any { it.source.info.isHdr } -> Text(
                    "HDR video: the pictures may look flat in apps that ignore their color information.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        // Neither these files nor the sheet can hold HDR.
        val normal = output.withoutHdr(state.main!!.source)
        val layers = remember(draft) { draft.exportLayers }
        AnimationChoice(info, segments, normal, layers, output?.isHdr ?: info.isHdr) { onSave(ExportJob.Moving(segments, it, state.exportName!!, normal, layers)) }
        val aspect = output?.size?.aspect ?: info.displayAspect
        ContactSheetChoice(aspect, draft.timeline, exported) { sheet, type ->
            onSave(ExportJob.Sheet(sheet, draft.timeline, exported, aspect, type, state.exportName!!, normal, draft.layers))
        }
    }
}

/** The name of the file, without its ending. What Android does not allow in names is replaced at once, so that the user sees it. */
@Composable
private fun NameField(now: String, onName: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(now) }
    OutlinedTextField(
        text, { text = fileName(it); onName(text) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name") },
        placeholder = { Text(now) }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        supportingText = if (keyboardIsTight()) null else ({ Text("A file that is already there is kept. Android then adds a number to this name.") }),
    )
}

/** What the user can write into the file, by FFmpeg's names. */
private val TAGS = linkedMapOf("title" to "Title", "artist" to "Artist", "comment" to "Comment", "copyright" to "Copyright")

/** Texts that go into the new file, instead of what the original says there. */
@Composable
private fun TagSettings(container: Container, tags: Map<String, String>, onTags: (Map<String, String>) -> Unit) {
    val possible = TAGS.filterKeys { container.stores(Tag(it, "")) }
    if (possible.isEmpty()) return
    var now by remember { mutableStateOf(tags) }
    Advanced("File tags") {
        for ((key, name) in possible) OutlinedTextField(
            now[key].orEmpty(), { text -> now = now + (key to text); onTags(now.filterValues { it.isNotBlank() }) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(name) },
        )
        Small("Empty ones stay as in the original, or are left out as chosen above.")
    }
}

/** Why what this edit exports cannot be a copy, or null if effects do not matter. */
val Draft.effectsProblem: String?
    get() {
        val names = exportSegments.flatMap { it.effects.names + it.motion.names }.distinct() + listOfNotNull("size".takeIf { canvas != null }, "frame rate".takeIf { rate != null },
            "normal colors".takeIf { sdr && exportSegments.any { it.source.info.isHdr } }) + mixes
        return if (names.isEmpty()) null
        else "Effects change the picture itself, so it has to be encoded again. This edit uses: ${names.joinToString()}."
    }

/** What an export of this edit holds. */
val Draft.exportText: String get() = if (exportFrames == timeline.all) "The whole edit" else "The marked part"

/** [problem] says why the picture cannot be copied. */
private class CopyCheck(val problem: String?, val risky: Boolean, val sound: List<PlannedTrack>)

/** Says so if Android itself would not find everything in the result. */
@Composable
private fun AndroidWarning(container: Container, video: String, sound: List<PlannedTrack>) {
    if (container.isRaw) return
    val hidden = Exporter.hiddenFromAndroid(container, video, sound).ifEmpty { return }.map(::codecLabel).distinct()
    Warning(
        (if (container == Container.Flv) "Android itself cannot read FLV files."
        else "Android itself does not find ${listOfNames(hidden, "or")} in ${container.label} files.") +
            " Many galleries and players depend on that and will not show or play it. Players that read such files themselves can.",
    )
}

@Composable
private fun CopyChoice(
    state: EditorState, draft: Draft, segments: List<Segment>, main: OpenVideo, container: Container, look: Look,
    onExport: (Edit, CopyPlan) -> Unit, onGoTo: (Int) -> Unit,
) {
    val plan = remember(segments) { CopyPlan.of(segments) }
    val edit = remember(draft, plan, look) {
        plan?.let { Edit(main.source, it.segments, ExportMode.Copy, tracks = draft.sound, startUs = it.startUs(draft.exportStartUs), look = look, layers = draft.exportLayers) }
    }
    val check by produceState<CopyCheck?>(null, edit, container) {
        value = null
        value = withContext(Dispatchers.IO) {
            try {
                val problem = draft.effectsProblem ?: Exporter.joinProblem(segments, container) { state.videos.getValue(it).name }
                val copied = problem == null && edit != null
                CopyCheck(problem, copied && Exporter.isRiskyJoin(segments), if (copied) Exporter.planSound(edit, container) else emptyList())
            } catch (e: EngineException) {
                CopyCheck(e.message, false, emptyList())
            }
        }
    }
    val moves = plan?.moves.orEmpty()
    val converts = check?.sound.orEmpty().any { it.format != null }
    Choice(
        title = "Lossless",
        description = when {
            container.isRaw -> "Does not re-encode: the picture is copied exactly."
            converts -> "The picture is copied exactly, the sound is converted."
            else -> "Does not re-encode: picture and sound are copied exactly."
        } +
            " Can only cut at certain keyframes.",
        problem = check?.problem ?: "This part has no place where the video can be cut cleanly.".takeIf { plan == null },
        ready = check != null,
        isMain = true,
        button = when (moves.size) {
            0 -> if (converts) "Copy picture, convert sound" else "Export without re-encoding"
            1 -> "Move 1 cut and export"
            else -> "Move ${moves.size} cuts and export"
        },
        onClick = { if (edit != null) onExport(edit, plan!!) },
    ) {
        if (plan == null) return@Choice
        if (moves.isEmpty()) RayBadge("Lossless cut ready", ReelColors.AccentGreen)
        if (moves.isEmpty()) Text("All cuts are clean and stay where they are.", style = MaterialTheme.typography.bodyMedium)
        else {
            Text(
                if (segments.size > 1) "These cuts are not at clean places and would move to the nearest ones:"
                else "These ends are not at clean places and would move outward, so that nothing you chose is lost:",
                style = MaterialTheme.typography.bodyMedium,
            )
            val shown = remember(segments) { Timeline.of(segments) }
            for (move in moves) {
                val range = shown.framesOf(move.segment)
                MovedCutRow(move, segments, draft.timeline, draft.exportFrames.first + if (move.isEnd) range.last else range.first, onGoTo)
            }
            if (plan.vanished > 0) Warning(
                (if (plan.vanished == 1) "One cut" else "${plan.vanished} cuts") +
                    " would disappear: with the ends moved, nothing is left out there.",
            )
        }
        Text(
            "Length ${formatTime(plan.segments.lengthUs)}" +
                if (moves.isEmpty()) "" else " instead of ${formatTime(segments.lengthUs)}",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
        )
        if (container.isRaw && main.source.info.rotation != 0) Warning("This video is stored turned, and a raw stream cannot say so. The copy will lie on its side.")
        check?.let {
            SoundPlanText(it.sound, draft, segments, container)
            AndroidWarning(container, main.source.info.codec, it.sound)
        }
        if (check?.risky == true) Warning(
            "These parts were encoded with different settings. The settings are stored inside the video, " +
                "and some players may stop or show errors where they change.",
        )
    }
}

/** [frame] is where the cut is in the edit. */
@Composable
private fun MovedCutRow(move: MovedCut, segments: List<Segment>, timeline: Timeline, frame: Int, onGoTo: (Int) -> Unit) {
    val index = segments[move.segment].source.index
    val us = if (move.isEnd) index.endUs(move.possible) - index.endUs(move.chosen) else index.startUs(move.possible) - index.startUs(move.chosen)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            (if (segments.size > 1) "Segment ${move.segment + 1} " else "") +
                (if (move.isEnd) "ends at ${formatTime(timeline.endUs(frame))}" else "starts at ${formatTime(timeline.startUs(frame))}") +
                " (frame $frame): ${frames(abs(move.shift))} ${if (move.shift < 0) "earlier" else "later"}, ${formatTime(abs(us))}",
            Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary,
        )
        TextButton({ onGoTo(frame) }) { Text("Go to") }
    }
}

/** What will happen to the sound, unless it is simply copied as it is. */
@Composable
private fun SoundPlanText(plan: List<PlannedTrack>, draft: Draft, segments: List<Segment>, container: Container) {
    if (container.isRaw) return
    val style = MaterialTheme.typography.bodyMedium
    val reasons = plan.mapNotNull { it.reason }.distinct()
    when {
        plan.isEmpty() -> if (segments.any { it.source.info.audio.isNotEmpty() }) Warning("The result has no sound, as all audio tracks are removed.")
        draft.sound == null && plan.all { it.format == null } -> {}
        draft.sound == null && reasons.size == 1 && plan.all { it.reason != null } ->
            Text("The sound will be converted to ${Exporter.usualCodec(container).label}. ${reasons[0]}", style = style)
        else -> plan.forEachIndexed { i, p -> Text(p.text(i), style = style) }
    }
    if (plan.any { p -> p.track.needsMeasuring(segments, draft.exportStartUs) }) Text("The volume of a normalized track is measured again first.", style = style)
}

@Composable
private fun OptionsSheet(
    title: String, info: VideoInfo, container: Container, onContainer: (Container) -> Unit, onDismiss: () -> Unit,
    choices: @Composable ColumnScope.() -> Unit,
) = Sheet(title, onDismiss) {
    Text("File type")
    Chips(Container.entries, container, { it.label }, onContainer)
    leftOutText(info.others)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    choices()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val state = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    ModalBottomSheet(
        onDismiss, sheetState = state, shape = RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp),
        dragHandle = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                HorizontalDivider()
                if (!keyboardIsTight()) BottomSheetDefaults.DragHandle(color = ReelColors.Stone)
            }
        },
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            content()
        }
    }
}

/** Whether the keyboard leaves hardly more room than for the field one types into. In landscape that can be less than 100 dp. */
@Composable
fun keyboardIsTight(): Boolean {
    val keyboard = with(LocalDensity.current) { WindowInsets.ime.getBottom(this).toDp() }
    return keyboard > 0.dp && LocalConfiguration.current.screenHeightDp.dp - keyboard < 280.dp
}

/** A dialog with a field to type into. It stays above the keyboard, and [content] leaves out what does not fit if that is tight. */
@Composable
fun TypingDialog(onDismiss: () -> Unit, content: @Composable (tight: Boolean) -> Unit) =
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val tight = keyboardIsTight()
        Surface(
            Modifier.safeDrawingPadding().padding(horizontal = 24.dp).widthIn(max = if (tight) 560.dp else 360.dp),
            MaterialTheme.shapes.extraLarge, MaterialTheme.colorScheme.surfaceContainerHigh, border = BorderStroke(1.dp, ReelColors.Hairline),
        ) { content(tight) }
    }

@Composable
fun <T> Chips(all: List<T>, chosen: T, label: (T) -> String, onChoose: (T) -> Unit) = Chips(all, chosen, label, { true }, onChoose)

@Composable
fun <T> Chips(all: List<T>, chosen: T, label: (T) -> String, isPossible: (T) -> Boolean, onChoose: (T) -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        all.forEach { RayChip(it == chosen, { onChoose(it) }, { Text(label(it)) }, enabled = isPossible(it)) }
    }

@Composable
fun Warning(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)

/** What raw streams of these segments lack. */
private fun rawLimits(segments: List<Segment>, chosen: FrameRate?): String {
    val first = segments[0].beginUs(1)
    val steady = chosen != null || segments.all { s -> (0..<s.count).all { abs(s.beginUs(it + 1) - s.beginUs(it) - first) < 2_000 } }
    val rate = chosen?.run { pictures.toDouble() / seconds } ?: (segments.sumOf { it.frames.count() } * 1e6 / segments.lengthUs)
    return "Only the picture, for other programs: no sound, no title, and nothing that says when each frame is shown. " +
        (if (steady) "The other program must be told the frame rate: ${plain((rate * 1000).roundToInt() / 1000.0)} frames per second."
        else "The frames of this part last for different times, which gets lost.") +
        " Most Android apps cannot open such files. They are saved in Download/ReelSeam."
}

/** Looks for the phone's decoders for these segments in the background. */
@Composable
private fun decoding(state: EditorState, segments: List<Segment>, wanted: Boolean): Decoding {
    val context = LocalContext.current
    val sources = segments.map { it.source }.distinct()
    val found by produceState<Result<String?>?>(null, sources) {
        val decoders = PhoneDecoders(context)
        value = withContext(Dispatchers.IO) {
            Result.success(
                sources.firstNotNullOfOrNull { source ->
                    decoders.problem(source.info)?.let { if (sources.size > 1) "${state.videos.getValue(source).name}: $it" else it }
                },
            )
        }
    }
    return Decoding(wanted, found?.getOrNull(), found != null)
}

/** What re-encoding will do to a video, found out in the background as it tries the phone's encoder. */
private class Reencoding(val picture: NewPicture, val problem: String?, val warnings: List<String>, val size: SizePlan?)

@Composable
private fun ReencodeChoice(
    title: String, about: String, draft: Draft, edit: Edit, container: Container, wanted: Sound, onSound: (Sound) -> Unit,
    isReady: Boolean, onExport: (Edit) -> Unit, settings: @Composable () -> Unit, details: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val plan by produceState<Reencoding?>(null, edit, container, wanted) {
        value = null
        value = withContext(Dispatchers.IO) {
            val picture = Exporter.newPicture(edit, container)
            // Where the sound cannot be read, that is said anyway.
            val size = try { Exporter.planSize(edit.copy(sound = wanted), container) } catch (_: EngineException) { null }
            Reencoding(
                picture, Exporter.encodeProblem(edit, container) ?: size?.problem(edit.video.fileSize!!),
                Exporter.reencodeWarnings(edit, container) + listOfNotNull(sizeWarning(size, picture, edit.video.encoder), memoryWarning(edit.video.encoder, picture, freeMemory(context))),
                size,
            )
        }
    }
    /** What happens to the sound if as much as possible is kept, or why it cannot be read. */
    val kept by produceState<Result<List<PlannedTrack>>?>(null, edit, container) {
        value = null
        value = withContext(Dispatchers.IO) {
            try {
                Result.success(Exporter.planSound(edit.copy(sound = Sound.Original), container))
            } catch (e: EngineException) {
                Result.failure(e)
            }
        }
    }
    val untouched = edit.tracks == null
    var asking by remember { mutableStateOf(false) }
    val warnings = plan?.warnings.orEmpty()
    val export = { onExport(edit.copy(sound = wanted)) }
    Choice(
        title = title,
        isMain = draft.effectsProblem != null,
        description = "$about Re-encodes the picture" +
            plan?.takeIf { it.problem == null }?.picture?.run { " to ${codecLabel(codec)}, $width×$height" }.orEmpty() +
            ", which takes longer and loses some quality.",
        problem = plan?.problem ?: kept?.exceptionOrNull()?.message,
        ready = plan != null && kept != null && isReady,
        button = "Re-encode and export",
        onClick = { if (warnings.isEmpty()) export() else asking = true },
        settings = { if (Exporter.encodeProblem(container) == null) settings() },
    ) {
        details()
        plan?.size?.let { Text("For this size, the picture gets about ${bitrateLabel(it.kbps / 10 * 10)}.", style = MaterialTheme.typography.bodyMedium) }
        kept?.getOrNull()?.let { sound ->
            val copies = sound.any { it.format == null }
            if (untouched && copies) Chips(
                Sound.entries, wanted, { if (it == Sound.Original) "Keep original sound" else "Convert to ${Exporter.usualCodec(container).label}" }, onSound,
            )
            if (!untouched || !copies || sound.any { it.format != null } && wanted == Sound.Original) SoundPlanText(sound, draft, edit.segments, container)
            if (copies && (!untouched || wanted == Sound.Original)) Text(
                (if (untouched) "The original sound" else "Copied sound") +
                    " can only be cut between its packets, so it may start or stop up to 50 ms from the picture.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        plan?.let { AndroidWarning(container, it.picture.codec, if (untouched && wanted == Sound.Converted) emptyList() else kept?.getOrNull().orEmpty()) }
        warnings.forEach { Warning(it) }
    }
    if (asking) Question(
        "The result will differ", warnings.joinToString("\n\n"), "Export anyway", { asking = false; export() }, { asking = false },
    )
}

private const val MAX_PICTURES = 300

private fun VideoInfo.pictureSize(format: PictureFormat, output: OutputPicture?): String =
    (output?.size?.toString() ?: if (rotation % 180 == 0) "$width×$height" else "$height×$width") +
        if ((if (output?.conversion == Conversion.Video) 8 else (output?.main?.info ?: this).bitDepth) > 8 && format == PictureFormat.Png) ", 16 bits per channel" else ", 8 bits per channel"

/** What a JPEG of this video cannot hold, or null when nothing is missing. With an [output], that counts instead. */
fun jpegLoss(info: VideoInfo, output: OutputPicture?): String? = (output?.main?.info ?: info).run {
    when {
        output?.conversion == Conversion.Video -> null
        isHdr -> "JPEG cannot hold this HDR video's $bitDepth-bit brightness range, so the picture is converted to normal " +
            "colors (SDR). PNG keeps everything."
        bitDepth > 8 -> "JPEG holds 8 bits per channel and this video has $bitDepth, so smooth areas such as skies may " +
            "show bands. PNG keeps everything."
        else -> null
    }
}

/** What happens to HDR in this export, or null if there is nothing to say. */
private fun colorText(state: EditorState, draft: Draft, output: OutputPicture?): String? {
    val hdr = draft.exportSegments.any { it.source.info.isHdr }
    return when {
        !hdr || output == null || output.isHdr -> null
        output.conversion == Conversion.Video -> "HDR is converted to normal colors (SDR)."
        else -> "HDR parts are converted to normal colors (SDR), like those of ${state.videos.getValue(output.main).name}."
    }
}

@Composable
fun Choice(
    title: String, description: String, problem: String?, button: String, onClick: () -> Unit,
    ready: Boolean = true, isMain: Boolean = false, settings: @Composable () -> Unit = {}, details: @Composable () -> Unit,
) {
    RayCard(contentPadding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(description, style = MaterialTheme.typography.bodyMedium)
            // They may be what solves the problem.
            settings()
            if (problem == null) details()
            else Text(problem, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            // Only one of all the choices is the white one.
            if (isMain) RayPrimaryButton(onClick, Modifier.fillMaxWidth(), ready && problem == null) { Text(button) }
            else RayTertiaryButton(onClick, Modifier.fillMaxWidth(), ready && problem == null) { Text(button) }
        }
    }
}

private fun frames(n: Int) = if (n == 1) "1 frame" else "$n frames"
