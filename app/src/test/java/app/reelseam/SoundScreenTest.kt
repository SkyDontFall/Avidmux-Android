// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.geometry.Offset
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import app.reelseam.engine.CurvePoint
import app.reelseam.engine.Channels
import app.reelseam.engine.SoundShape
import app.reelseam.engine.Compression
import app.reelseam.engine.Container
import app.reelseam.engine.Edit
import app.reelseam.engine.Encoding
import app.reelseam.engine.ExportChoices
import app.reelseam.engine.ExportMode
import app.reelseam.engine.Level
import app.reelseam.engine.SoundCodec
import app.reelseam.engine.SoundContainer
import app.reelseam.engine.SoundFrom
import app.reelseam.engine.SoundReader
import app.reelseam.engine.SoundSource
import app.reelseam.engine.VideoSource
import app.reelseam.engine.changed
import app.reelseam.engine.removed
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** The audio tracks of an edit: the audio sheet, exports, added files and projects. */
class SoundScreenTest : ScreenTest() {
    private fun openAudio() {
        press("Audio: ${state.soundTracks.size} track" + if (state.soundTracks.size == 1) "" else "s, you hear track ${state.heardNumber + 1}")
        screen.onNodeWithText("Add audio file").performScrollTo().assertIsEnabled()
    }

    private fun tap(text: String) {
        screen.onAllNodesWithText(text).onFirst().performScrollTo().performClick()
        screen.waitForIdle()
    }

    /** Without scrolling, for dialogs and the row below the timeline. */
    private fun click(text: String) {
        screen.onAllNodesWithText(text).onFirst().performClick()
        screen.waitForIdle()
    }

    private fun shows(text: String) = screen.onAllNodesWithText(text, substring = true).onFirst().performScrollTo()

    private fun finished(): ExportState.Saved {
        waitFor("exported") { model.exportState.value.let { it !is ExportState.Running && it != ExportState.Idle } }
        return model.exportState.value.also { assertTrue("$it", it is ExportState.Saved) } as ExportState.Saved
    }

    private fun <T> read(saved: ExportState.Saved, open: (android.os.ParcelFileDescriptor) -> T): T =
        screen.activity.contentResolver.openFileDescriptor(saved.uri, "r")!!.use(open)

    private fun addSound(name: String) {
        val count = state.soundTracks.size
        model.addSounds(listOf(host.clip("sounds/$name")))
        waitFor("sound added") { state.opening == null && state.soundTracks.size > count }
    }

    /** Everything on the audio sheet and the export sheet can be reached on a screen that is wide and low. */
    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun landscape() {
        open("sounds/surround.mp4")
        addSound("beep.mp3")
        picture("landscape_editor")
        openAudio()
        picture("landscape_audio")
        tap("Settings")
        for (text in listOf("Language", "Move by", "Volume", "Normalize", "Channels", "Sample rate", "Format")) shows(text).assertIsDisplayed()
        picture("landscape_settings")
        tap("Stereo mix".takeIf { screen.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() } ?: "As they are")
        choose("Choose each channel…")
        picture("landscape_channels")
        for (channel in Channels.names(6)) screen.onAllNodesWithText(channel).onFirst().performScrollTo().assertIsDisplayed()
        picture("landscape_channels_end")
        screen.onNodeWithText("Use").assertIsDisplayed()
    }

    /** The keyboard of the phone on which this was found leaves 93 dp below the status bar. */
    @Test
    @Config(qualifiers = "w800dp-h393dp-land-xxhdpi")
    fun aTallKeyboardLeavesRoomForWhatOneTypesInto() {
        open("sounds/surround.mp4")
        openAudio()
        tap("Settings")
        val field = screen.onNodeWithContentDescription("Volume in dB").performScrollTo()
        keyboard(300)
        field.performScrollTo()
        picture("landscape_keyboard_volume")
        // The second "Set" is that of the volume, after "Move by".
        for (node in listOf(field, screen.onAllNodesWithText("Set")[1])) {
            val all = node.getUnclippedBoundsInRoot()
            assertEquals(all, node.getBoundsInRoot())
            assertTrue("$all", all.bottom <= 93.dp)
        }
        keyboard(0)
        shows("0 leaves it as it is").assertIsDisplayed()
    }

    /** What is in the dialogs, without the dialogs: with a text field in a dialog, Compose never gets idle on the desktop. */
    @Test
    @Config(qualifiers = "w800dp-h393dp-land-xxhdpi")
    fun dialogsForTypingFitAboveATallKeyboard() {
        var time = 0L
        var language = ""
        fun show(content: @Composable () -> Unit) {
            screen.runOnUiThread { screen.activity.setContent { MaterialTheme { Box(Modifier.size(560.dp, 93.dp)) { content() } } } }
            screen.waitForIdle()
        }
        show { TimeEntry(5_000_000, true, {}) { time = it } }
        screen.onNode(hasSetTextAction()).performTextReplacement("0:03")
        picture("landscape_keyboard_time")
        for (text in listOf("Cancel", "Go")) screen.onNodeWithText(text).assertWhole()
        choose("Go")
        assertEquals(3_000_000, time)

        show { LanguageEntry(true, {}) { language = it } }
        screen.onNode(hasSetTextAction()).performTextReplacement("ger")
        picture("landscape_keyboard_language")
        for (text in listOf("Cancel", "German (deu)")) screen.onNodeWithText(text).assertWhole()
        choose("German (deu)")
        assertEquals("deu", language)
    }

    private fun SemanticsNodeInteraction.assertWhole() = assertIsDisplayed().run { assertEquals(getUnclippedBoundsInRoot(), getBoundsInRoot()) }

    /** The activity stays when the phone turns, and so does everything in it. */
    @Test
    fun turningThePhoneKeepsTheSheetOpen() {
        open("h264_bf.mp4")
        openAudio()
        tap("Settings")
        screen.onNodeWithContentDescription("Volume in dB").performScrollTo().performTextReplacement("-6")
        for (way in listOf("+land", "+port")) {
            turn(way)
            screen.onNodeWithContentDescription("Volume in dB").performScrollTo().assertTextContains("-6")
        }
    }

    @Test
    fun tracksAreChosenAndExported() {
        open("sounds/languages.mkv")
        openAudio()
        picture("audio")
        shows("Exports have the audio tracks of languages.mkv.")
        shows("Track 1: English")
        shows("Track 2: German")
        shows("Track 3: Undetermined")
        assertEquals(listOf(false, true, false), state.soundTracks.map { it.isDefault })

        press("More for track 1")
        tap("Remove")
        press("More for track 2")
        tap("Move up")
        assertEquals(listOf(2, 1), state.soundTracks.map { it.from.track })
        assertTrue(state.hasUnsavedEdits)
        // The dialog for this cannot be tested here: with a text field in a dialog, Compose never gets idle on the desktop.
        model.changeSound { all -> all.changed(0) { it.copy(language = "fra") } }
        screen.waitForIdle()
        assertEquals(listOf("fra", "ger"), state.soundTracks.map { it.language })
        tap("Default")
        picture("audio_changed")

        model.export(Edit(state.main!!.source, draft.markedSegments, ExportMode.Copy, tracks = draft.sound), Container.Mp4)
        read(finished(), VideoSource::open).use { out ->
            assertEquals(listOf("fra", "ger"), out.info.audio.map { it.language })
            assertEquals(listOf(true, false), out.info.audio.map { it.isDefault })
            assertEquals(listOf("aac", "aac"), out.info.audio.map { it.codec })
        }
        repeat(4) { model.undo() }
        assertNull(draft.sound)
        assertFalse(state.hasUnsavedEdits)
        model.redo()
        assertEquals(2, state.soundTracks.size)
        model.reset()
        assertNull(draft.sound)
    }

    @Test
    fun withoutTracksTheExportSaysThatItIsSilent() {
        open("h264_bf.mp4")
        openAudio()
        press("More for track 1")
        tap("Remove")
        shows("All audio tracks are removed. Exports will have no sound.")
        model.changeSound { it }
        assertEquals(emptyList<Any>(), state.soundTracks)
        assertNull("nothing to hear", state.heardTrack)
    }

    @Test
    fun videosWithFewerTracksAreNamed() {
        open("two_audio.mp4", "h264_bf.mp4", "noaudio.mp4")
        openAudio()
        shows("h264_bf.mp4 has only 1 audio track. Its parts use track 1.")
        shows("noaudio.mp4 has no sound, so its parts will be silent.")
    }

    @Test
    fun soundIsConvertedWhileThePictureIsCopied() {
        open("h264_bf.mp4")
        openAudio()
        tap("Settings")
        shows("Copied without loss where possible.")
        screen.onNodeWithContentDescription("Volume in dB").performScrollTo().performTextReplacement("-6,5")
        tapSet()
        assertEquals(Level.Gain(-6.5), state.soundTracks.single().level)
        shows("Converted to AAC, stereo, 48 kHz")
        shows("Its settings change the sound itself, so it cannot be copied.")
        tap("Automatic (AAC)")
        tap("FLAC")
        shows("Converted to FLAC, stereo, 48 kHz, 16-bit.")
        screen.onNodeWithText("is only offered in", substring = true).assertDoesNotExist()
        picture("audio_settings")
        // What Android finds in each kind of file, see SoundTracksTest.
        model.changeSound { all -> all.changed(0) { it.copy(encoding = Encoding(SoundCodec.Pcm)) } }
        shows("PCM is not offered in MP4, TS, MPG or FLV files.")
        model.changeSound { all -> all.changed(0) { it.copy(encoding = Encoding(SoundCodec.Ac3), channels = Channels.Mix(1)) } }
        shows("AC3 is not offered in MKV, MOV, MPG or FLV files.")
        screen.waitForIdle()
        screen.activity.onBackPressedDispatcher.onBackPressed()
        val edit = Edit(state.main!!.source, draft.markedSegments, ExportMode.Copy, tracks = draft.sound)
        model.export(edit, Container.Mp4)
        val saved = finished()
        assertNull(saved.note)
        read(saved, VideoSource::open).use { out ->
            assertEquals("h264", out.info.codec)
            assertEquals(150, out.index.count)
            out.info.audio.single().run { assertEquals(Triple("ac3", 1, 48000), Triple(codec, channels, sampleRate)) }
        }
    }

    private fun tapSet() {
        for (i in 0..<screen.onAllNodesWithText("Set").fetchSemanticsNodes().size) {
            val node = screen.onAllNodesWithText("Set")[i]
            if (runCatching { node.assertIsEnabled() }.isSuccess) { node.performScrollTo().performClick(); break }
        }
        screen.waitForIdle()
    }

    @Test
    fun normalizingMeasuresTheMarkedPartAndTellsWhenItIsOutdated() {
        open("sounds/quiet.mp4")
        openAudio()
        tap("Settings")
        tap("Normalize")
        waitFor("measured") { state.measuring == null && state.soundTracks.single().level is Level.Normalized }
        val level = state.soundTracks.single().level as Level.Normalized
        // Made with a peak of 0.02, which is −34 dBFS.
        assertEquals(-34.0, level.measured!!.db!!, 0.7)
        assertEquals(33.0, level.gainDb, 0.7)
        shows("Highest peak −3")
        picture("normalized")
        mark(8..20) // between two beeps
        shows("The edit has changed since, so the peak is measured again when exporting.")
        model.export(Edit(state.main!!.source, draft.markedSegments, ExportMode.Reencode, tracks = draft.sound), Container.Mkv)
        assertTrue(finished().note!!.startsWith("Track 1 had changed and was measured again: "))
    }

    /** Pitch, fades and the volume curve: set in the sheet, the curve with a finger on the waveform, each an undo step. */
    @Test
    fun pitchFadesAndTheVolumeCurve() {
        open("h264_bf.mp4")
        openAudio()
        tap("Settings")
        model.changeSound { it.changed(0) { t -> t.copy(shape = t.shape.copy(pitch = 3), fadeInMs = 1000) } }
        screen.waitForIdle()
        shows("+3 semitones")
        shows("1 s")
        shows("Its settings change the sound itself, so it cannot be copied.")
        tap("Change on the timeline")
        assertTrue("the curve is being changed", state.curving)
        shows("Volume curve of track 1")
        val timeline = screen.onNodeWithContentDescription("Position")
        // The middle of the waveform is −14 dB: +12 at the top, −40 at the bottom.
        timeline.performTouchInput { down(Offset(centerX, height - (8 + 24).dp.toPx())); up() }
        val added = state.soundTracks.single().curve.single()
        assertEquals(-14.0, added.db, 0.51)
        assertTrue("$added", added.atUs in 1_000_000..9_000_000)
        timeline.performTouchInput {
            down(Offset(centerX, height - (8 + 24).dp.toPx()))
            repeat(10) { moveBy(Offset(0f, -2.dp.toPx())) }
            up()
        }
        val moved = state.soundTracks.single().curve.single()
        assertEquals("the same time", added.atUs, moved.atUs)
        assertTrue("louder: $moved", moved.db > added.db + 15)
        picture("audio_curve")
        timeline.performTouchInput { down(Offset(centerX, height - (8 + 24 + 20).dp.toPx())); up() }
        assertEquals("a tap on a point removes it", emptyList<CurvePoint>(), state.soundTracks.single().curve)
        timeline.performTouchInput { down(Offset(centerX - 100.dp.toPx(), height - 10.dp.toPx())); up() }
        timeline.performTouchInput { down(Offset(centerX + 100.dp.toPx(), height - 50.dp.toPx())); up() }
        assertEquals(2, state.soundTracks.single().curve.size)
        model.undo()
        assertEquals(1, state.soundTracks.single().curve.size)
        tap("Done")
        assertFalse(state.curving)
        val position = draft.frame
        timeline.performTouchInput { down(Offset(centerX + 100.dp.toPx(), height - 20.dp.toPx())); up() }
        assertEquals("without the curve, the waveform moves the position again", 1, state.soundTracks.single().curve.size)
        assertTrue(draft.frame != position)
    }

    /** Silent parts are marked with how much would go, and go only when the user says so, as one undo step. */
    @Test
    fun silentPartsAreFoundAndRemoved() {
        // A beep of 0.1 s each second: 0.9 s of silence after each, of which 0.1 s stays at each end.
        open("h264_bf.mp4")
        val frames = draft.timeline.frameCount
        choose("Go to…")
        tap("Find silent parts…")
        screen.onAllNodesWithText("In track 1, which you hear, in all of the video.", substring = true).onFirst().assertExists()
        click("0.5 s")
        picture("silences_dialog")
        click("Find")
        waitFor("found") { state.searching == null }
        val found = state.silences!!
        assertEquals(6, found.parts.size)
        for ((k, part) in found.parts.withIndex()) {
            val t = draft.timeline
            assertEquals("start of $k", k + 0.2, t.startUs(part.first) / 1e6, 0.045)
            assertEquals("end of $k", k + 0.9, t.endUs(part.last) / 1e6, 0.045)
        }
        picture("silences_found")
        screen.onAllNodesWithText("6 silent parts: ${formatSeconds(found.goneUs)} would go.", substring = true).onFirst().assertExists()
        assertEquals("nothing is removed yet", frames, draft.timeline.frameCount)
        click("Remove")
        assertNull(state.silences)
        assertEquals(frames - found.parts.sumOf { it.count() }, draft.timeline.frameCount)
        model.undo()
        assertEquals("one undo step", frames, draft.timeline.frameCount)

        // At least 1 s, as the default is, finds none of the gaps of 0.9 s.
        assertTrue("the panel closed for the timeline", screen.onAllNodesWithText("Find silent parts…").fetchSemanticsNodes().isEmpty())
        choose("Go to…")
        tap("Find silent parts…")
        click("Find")
        waitFor("looked") { state.searching == null }
        assertNull(state.silences)
        screen.onAllNodesWithText("There is no silent part of at least 1 s below −40 dB.", substring = true).onFirst().assertExists()
        click("OK") // the message lies over the lowest buttons
        choose("Go to…")
        tap("Find silent parts…")
        click("0.5 s")
        click("Find")
        waitFor("found") { state.searching == null && state.silences != null }
        click("Keep")
        assertNull("kept", state.silences)
        assertEquals(frames, draft.timeline.frameCount)
    }

    /** Normalizing measures after them, so a change asks for a new measurement. */
    @Test
    fun compressionAndBands() {
        open("sounds/loud.mp4")
        openAudio()
        tap("Settings")
        tap("Normalize")
        waitFor("measured") { state.measuring == null && (state.soundTracks.single().level as? Level.Normalized)?.measured != null }
        val plain = (state.soundTracks.single().level as Level.Normalized).measured!!.db!!
        tap("Off")
        tap("Strong")
        assertEquals(Compression.Strong, state.soundTracks.single().shape.compression)
        assertNull("measured again", (state.soundTracks.single().level as Level.Normalized).measured)
        screen.onNodeWithContentDescription("Bass").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(6f) }
        screen.waitForIdle()
        assertEquals(SoundShape(Compression.Strong, bassDb = 6), state.soundTracks.single().shape)
        shows("Its settings change the sound itself, so it cannot be copied.")
        picture("audio_shape")
        tap("Measure again")
        waitFor("measured again") { state.measuring == null && (state.soundTracks.single().level as Level.Normalized).measured != null }
        val compressed = (state.soundTracks.single().level as Level.Normalized).measured!!.db!!
        assertTrue("$plain and $compressed dBFS", compressed < plain - 3)
        model.export(Edit(state.main!!.source, draft.markedSegments, ExportMode.Copy, tracks = draft.sound), Container.Mp4)
        assertNull(finished().note)
    }

    @Test
    fun noiseRemoval() {
        open("sounds/loud.mp4")
        openAudio()
        tap("Settings")
        tap("Normalize")
        waitFor("measured") { state.measuring == null && (state.soundTracks.single().level as? Level.Normalized)?.measured != null }
        screen.onNodeWithContentDescription("Remove noise").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(80f) }
        screen.waitForIdle()
        assertEquals(SoundShape(noise = 80), state.soundTracks.single().shape)
        assertNull("measured again", (state.soundTracks.single().level as Level.Normalized).measured)
        shows("Its settings change the sound itself, so it cannot be copied.")
        picture("audio_noise")
        tap("Measure again")
        waitFor("measured again") { state.measuring == null && (state.soundTracks.single().level as Level.Normalized).measured != null }
        model.export(Edit(state.main!!.source, draft.markedSegments, ExportMode.Copy, tracks = draft.sound), Container.Mp4)
        assertNull(finished().note)
        model.undo()
        model.undo()
        assertEquals("one step for the noise", SoundShape.NONE, state.soundTracks.single().shape)
    }

    @Test
    fun clippingIsReportedAfterTheExport() {
        open("sounds/loud.mp4")
        model.changeSound { all -> all.changed(0) { it.copy(level = Level.Gain(12.0)) } }
        model.export(Edit(state.main!!.source, draft.markedSegments, ExportMode.Copy, tracks = draft.sound), Container.Mp4)
        assertTrue(finished().note!!.contains("audio samples were too loud and were cut off (clipping)."))
        screen.waitForIdle()
        screen.onNodeWithText("audio samples were too loud", substring = true).assertIsDisplayed()
    }

    @Test
    fun anAddedFileStaysWithTheProject() {
        model.open(listOf(host.document("a.mp4", "h264_bf.mp4")))
        waitFor("opened") { state.opening == null && state.draft != null }
        model.addSounds(listOf(host.document("music.mp3", "sounds/beep.mp3")))
        waitFor("added") { state.opening == null && state.soundTracks.size == 2 }
        openAudio()
        shows("music.mp3: MP3, stereo, 48 kHz, 00:08.000")
        shows("It is 00:02.000 longer than the video. The rest is cut off.")
        picture("audio_added")
        model.changeSound { all -> all.removed(0).changed(0) { it.copy(shiftMs = 250, language = "eng") } }
        shows("It is 00:02.250 longer than the video.")
        val sound = draft.sound
        model.saveProject(host.document("cut.reelseam"))
        waitFor("saved") { state.projectFile != null }
        assertFalse(state.hasUnsavedEdits)

        model.open(listOf(host.clip("noaudio.mp4")))
        waitFor("other video") { state.main?.name == "noaudio.mp4" }
        assertTrue("closed with the edit", state.sounds.isEmpty())
        waitFor("closed") { File(host.documents, "music.mp3").renameTo(File(host.documents, "moved.mp3")) }
        model.open(listOf(host.document("cut.reelseam")))
        waitFor("question") { state.missing != null }
        assertTrue(state.missing!!.problem, state.missing!!.problem.startsWith("music.mp3 could not be opened."))
        val first = state.missing
        model.locate(host.clip("sounds/beep.m4a"))
        waitFor("wrong file refused") { state.missing != null && state.missing != first }
        assertTrue(state.missing!!.problem, state.missing!!.problem.startsWith("beep.m4a is not the same audio file: "))
        model.locate(host.document("moved.mp3"))
        waitFor("project") { state.projectFile != null && state.opening == null }
        assertEquals("moved.mp3", state.sounds.values.single().name)
        assertEquals(sound!!.map { it.copy(from = SoundFrom.Videos(0)) }, draft.sound!!.map { it.copy(from = SoundFrom.Videos(0)) })
        assertTrue(state.soundTracks.single().from is SoundFrom.Added)
    }

    @Test
    fun theAudioSheetStaysOpenWhileAFileIsAdded() {
        open("h264_bf.mp4")
        openAudio()
        val file = host.document("insert.mp4", "insert.mp4")
        host.whileReading {
            model.addSounds(listOf(file))
            waitFor("reading") { state.opening != null }
            shows("Cancel").assertIsDisplayed()
            shows("Track 1: ").assertIsDisplayed()
        }
        waitFor("sound added") { state.opening == null && state.soundTracks.size == 2 }
        shows("Track 2: ").assertIsDisplayed()
        shows("insert.mp4: ").assertIsDisplayed()
    }

    @Test
    fun undoKeepsAnAddedFileOpen() {
        open("h264_bf.mp4")
        addSound("beep.flac")
        val source = state.sounds.values.single().source
        model.undo()
        assertNull(draft.sound)
        assertEquals(setOf(source), state.sounds.keys)
        model.redo()
        assertEquals(source, (state.soundTracks[1].from as SoundFrom.Added).file)
        model.undo()
        model.changeSound { it.removed(0) }
        assertTrue("nothing can bring it back", state.sounds.isEmpty())
    }

    @Test
    fun aFileWithoutSoundIsRefused() {
        open("h264_bf.mp4")
        model.addSounds(listOf(host.clip("noaudio.mp4")))
        waitFor("refused") { state.opening == null && state.message != null }
        assertEquals("This file has no sound.", state.message)
        assertNull(draft.sound)
    }

    @Test
    fun onlyTheSoundIsSaved() {
        open("h264_bf.mp4")
        mark(25..99)
        openAudio()
        press("More for track 1")
        tap("Save as audio file…")
        waitFor("planned") { screen.onAllNodesWithText("M4A file, copied (AAC, stereo, 48 kHz).").fetchSemanticsNodes().isNotEmpty() }
        picture("save_audio")
        screen.onNodeWithText("The marked part, 00:03.000, to Music/ReelSeam.").assertIsEnabled()
        screen.onNodeWithText("Save").performClick()
        val saved = finished()
        assertEquals("Music/ReelSeam/h264_bf_audio.m4a", saved.place)
        assertEquals("audio/mp4", saved.mimeType)
        // The sheet would hide the progress and the outcome, which closes by itself.
        screen.waitForIdle()
        screen.onNodeWithText("Add audio file").assertDoesNotExist()
        screen.onNodeWithText("Saved to Music/ReelSeam/h264_bf_audio.m4a").assertIsDisplayed()
        assertEquals("0", host.media.entries.values.single().values.getAsString(MediaStore.MediaColumns.IS_PENDING))
        read(saved, SoundSource::open).use { assertEquals(3_000_000.0, it.durationUs.toDouble(), 50_000.0) }
    }

    @Test
    fun eachKindOfSoundHasItsFileType() {
        val expected = mapOf(
            "aac" to "M4A", "mp3" to "MP3", "ac3" to "AC3", "eac3" to "E-AC3", "flac" to "FLAC", "opus" to "OGG", "vorbis" to "OGG",
            "pcm_s16le" to "WAV", "pcm_s24le" to "WAV", "pcm_s16be" to "MKA", "mp2" to "MKA", "dts" to "MKA", "unknown" to "MKA", "" to "MKA",
        )
        assertEquals(expected, expected.mapValues { SoundContainer.forCopyOf(it.key).label })
    }

    @Test
    fun filesThatAndroidCannotOpenAreAnnounced() {
        open("h264_bf.mp4")
        openAudio()
        press("More for track 1")
        tap("Save as audio file…")
        waitFor("planned") { screen.onAllNodesWithText("M4A file", substring = true).fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithText("Android itself", substring = true).assertDoesNotExist()
        screen.onNodeWithText("Cancel").performClick()
        model.changeSound { all -> all.changed(0) { it.copy(encoding = Encoding(SoundCodec.Ac3)) } }
        press("More for track 1")
        tap("Save as audio file…")
        waitFor("planned") { screen.onAllNodesWithText("AC3 file", substring = true).fetchSemanticsNodes().isNotEmpty() }
        shows("Android itself may not open AC3 files.")
    }

    @Test
    fun aCancelledAudioExportLeavesNothing() {
        open("h264_bf.mp4")
        val long = List(400) { draft.markedSegments[0] }
        model.changeSound { all -> all.changed(0) { it.copy(encoding = Encoding(SoundCodec.Opus)) } }
        // Longer than the edit, so that it lasts long enough to be cancelled.
        model.save(ExportJob.Audio(Edit(state.main!!.source, long, ExportMode.Copy, tracks = draft.sound), 0, app.reelseam.engine.SoundContainer.Ogg, "long"))
        waitFor("running") { (model.exportState.value as? ExportState.Running)?.progress?.let { it > 0 } == true }
        model.cancelExport()
        waitFor("cancelled") { model.exportState.value == ExportState.Idle }
        assertTrue(host.media.entries.isEmpty())
    }

    /** What the player reads, however it asks for it, is a WAV file with exactly the engine's samples. */
    @OptIn(UnstableApi::class)
    @Test
    fun thePlayerGetsTheSamplesOfTheExport() {
        open("h264_bf.mp4", "insert.mp4")
        mark(20..60)
        model.deleteMarked()
        val edit = Edit(state.main!!.source, draft.timeline.segments, ExportMode.Reencode, tracks = state.soundTracks)
        val reader = SoundReader(edit, state.soundTracks[0])
        val (first, count, delay) = Triple(30_000L, 90_000L, 960L)
        val wanted = ShortArray((count * 2).toInt()).also { reader.read(first, it, count.toInt()) }
        val data = SoundData({ SoundReader(edit, state.soundTracks[0]) }, reader.rate, reader.channels, first, count, delay)
        fun bytes(from: Long, length: Int, step: Int): ByteArray {
            val out = ByteArray(length)
            data.open(DataSpec.Builder().setUri(Uri.parse("sound://edit")).setPosition(from).build())
            var at = 0
            while (at < length) data.read(out, at, minOf(step, length - at)).also { if (it == C.RESULT_END_OF_INPUT) return out.copyOf(at) else at += it }
            data.close()
            return out
        }
        val all = bytes(0, 10_000_000, 65_536)
        assertEquals(44 + (count + delay) * 4, all.size.toLong())
        val samples = ShortArray((all.size - 44) / 2).also { ByteBuffer.wrap(all, 44, all.size - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) }
        assertTrue(samples.take(1920).all { it == 0.toShort() })
        assertArrayEquals(wanted, samples.copyOfRange(1920, samples.size))
        val random = Random(1)
        repeat(12) {
            val from = random.nextInt(all.size - 20_000)
            assertArrayEquals("from $from", all.copyOfRange(from, from + 9_999), bytes(from.toLong(), 9_999, 1 + random.nextInt(5000)))
        }
        reader.close()
    }

    /** Hours of 5.1 sound need more than the 4 GB of a plain WAV file. */
    @Test
    fun longSoundGetsALargeHeader() {
        val small = SoundData.wavHeader(48000, 2, 1000)
        assertEquals("RIFF", String(small, 0, 4))
        val samples = 6L * 3600 * 48000
        val large = ByteBuffer.wrap(SoundData.wavHeader(48000, 6, samples)).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RF64", String(large.array(), 0, 4))
        assertEquals(samples * 12, large.getLong(28))
        assertEquals("data", String(large.array(), 72, 4))
    }

    @Test
    fun theExportSheetSaysWhatHappensToEachTrack() {
        open("h264_bf.mp4")
        addSound("beep.mp3")
        model.changeSound { all -> all.changed(0) { it.copy(level = Level.Gain(3.0)) } }
        model.choose(ExportChoices(Container.Mp4))
        choose("Export…")
        waitFor("planned") { screen.onAllNodesWithText("Copy picture, convert sound").fetchSemanticsNodes().isNotEmpty() }
        picture("export_tracks")
        shows("The picture is copied exactly, the sound is converted.")
        shows("Track 1, Undetermined: converted to AAC, stereo, 48 kHz")
        shows("Track 2, Undetermined: copied (MP3, stereo, 48 kHz).")
        screen.onNodeWithText("Copy picture, convert sound").performScrollTo().assertIsEnabled().performClick()
        read(finished(), VideoSource::open).use { assertEquals(listOf("aac", "mp3"), it.info.audio.map { a -> a.codec }) }
    }
}
