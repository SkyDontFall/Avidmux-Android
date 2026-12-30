// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.net.Uri
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.espresso.Espresso
import app.reelseam.engine.Fact
import app.reelseam.engine.Footage
import app.reelseam.engine.SubtitleFile
import app.reelseam.engine.SubtitleTrack
import app.reelseam.engine.SubtitlesFrom
import app.reelseam.engine.VideoSource
import app.reelseam.engine.subtitles
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Subtitle tracks: those of the videos and those that the user adds, and what exports make of them. */
class SubtitleTest : ScreenTest() {
    private fun openSubtitles() {
        press("More")
        choose("Subtitles…")
    }

    private fun shows(text: String) = screen.onAllNodesWithText(text, substring = true).onFirst().performScrollTo()
    private fun hides(text: String) = screen.onNodeWithText(text, substring = true).assertDoesNotExist()

    /** Closes the sheet as the "Back" gesture does. */
    private fun close() {
        Espresso.pressBack()
        screen.waitForIdle()
    }

    private fun add(name: String, text: String): List<SubtitleTrack> {
        File(host.documents, name).writeText(text)
        return add(host.document(name))
    }

    private fun add(uri: Uri): List<SubtitleTrack> {
        val before = draft.subtitleTracks.size
        model.addSubtitles(uri)
        waitFor("added") { draft.subtitleTracks.size > before || state.message != null || state.unreadSubtitles != null }
        return draft.subtitleTracks
    }

    private fun openExport(type: String) {
        choose("Export…")
        waitForSheet { screen.onAllNodesWithText("Lossless").fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithText(type).performScrollTo().performClick()
        repeat(30) { screen.waitForIdle(); Thread.sleep(10) }
    }

    /** Language, name, "on at first", number and first text of each subtitle track in the new file. */
    private fun export(button: String = "Re-encode and export"): List<List<Any>> {
        screen.onNodeWithText(button).performScrollTo().assertIsEnabled().performClick()
        waitFor("exported") { model.exportState.value.let { it !is ExportState.Running && it != ExportState.Idle } }
        val result = model.exportState.value
        assertTrue("$result", result is ExportState.Saved)
        saved = (result as ExportState.Saved).uri
        return screen.activity.contentResolver.openFileDescriptor(saved, "r")!!.use { file ->
            VideoSource.open(file).use { video -> video.info.subtitles.map { listOf(it.language, it.name, it.isDefault, it.text!!.count, it.text!!.begin) } }
        }.also { model.dismissExport() }
    }

    private lateinit var saved: Uri

    @Test
    fun theTracksOfTheVideoAreKept() {
        open("described.mkv")
        openSubtitles()
        shows("Track 1: ")
        shows("SRT, 7 texts, the first is “Cue 0 second line”.")
        shows("ASS, 7 texts")
        picture("subtitles")
        assertNull(draft.subtitles)
        close()
        openExport("MKV")
        shows("Keeps 2 subtitle tracks: ")
        hides("fonts and effects")
        val before = draft.timeline.segments[0].source.info.subtitles.map { it.language to it.text!!.codec }
        assertEquals(before.map { it.first }, export().map { it[0] })
        openExport("MP4")
        shows("MP4 files keep the words of ASS subtitles, but not their places, fonts and effects.")
        assertEquals(2, export().size)
        openExport("TS")
        shows("TS files made by this app hold no subtitles, so 2 subtitle tracks will be missing.")
        assertEquals(emptyList<Any>(), export())
    }

    @Test
    fun aFileIsAddedAndFollowsTheCuts() {
        open("h264_bf.mp4")
        openSubtitles()
        shows("There are no subtitles yet.")
        shows("Their times count from the start of the video.")
        val texts = List(4) { "${it + 1}\n00:00:0$it,000 --> 00:00:0$it,900\nText $it\n" }.joinToString("\n")
        add("film.en.srt", texts)
        shows("Track 1: English")
        shows("film.en.srt: SRT, 4 texts, the first is “Text 0”.")
        screen.onNodeWithText("On at first").performScrollTo().assertIsSelected()
        picture("subtitles_added")
        screen.onNodeWithText("Language…").performScrollTo().performClick()
        screen.onNodeWithText("Language or code").performTextInput("spanish")
        screen.onNodeWithText("Spanish (spa)").performClick()
        shows("Track 1: Spanish")
        screen.onNodeWithText("On at first").performScrollTo().performClick().assertIsNotSelected()
        close()

        mark(0..49)
        press("Delete marked part")
        openExport("MP4")
        shows("Keeps 1 subtitle track: Spanish")
        assertEquals(listOf(listOf("spa", "", false, 2, "Text 2")), export())

        // Each step can be undone: the cut, the switch, the language, and adding it.
        repeat(4) { model.undo() }
        assertEquals(emptyList<Any>(), draft.subtitleTracks)
        model.redo()
        assertEquals(1, draft.subtitleTracks.size)
    }

    @Test
    fun tracksCanBeRemovedAndComeBack() {
        open("described.mp4")
        openSubtitles()
        screen.onNodeWithText("Remove").performScrollTo().performClick()
        shows("All subtitles are removed. Exports will have none.")
        close()
        openExport("MP4")
        hides("subtitle track")
        assertEquals(emptyList<Any>(), export())
        openSubtitles()
        screen.onNodeWithText("Add video track").performScrollTo().performClick()
        screen.onNodeWithText("Track 1: German").performClick()
        assertEquals(1, draft.subtitleTracks.size)
        screen.onNodeWithText("Back to the video's own tracks").performScrollTo().performClick()
        assertNull(draft.subtitles)
    }

    @Test
    fun anAddedFileBelongsToTheVideoAtTheCurrentFrame() {
        open("h264_bf.mp4", "described.mp4")
        model.goTo(draft.timeline.all.last)
        openSubtitles()
        shows("An added file belongs to the video at the current frame: described.mp4.")
        shows("h264_bf.mp4: no subtitles in this track.")
        add("more.srt", "1\n00:00:00,500 --> 00:00:01,000\nMine\n")
        shows("It belongs to described.mp4.")
        picture("subtitles_two_videos")
        close()
        openExport("MP4")
        assertEquals(listOf("Cue 0 second line", "Mine"), export().map { it[4] })
        mark(draft.timeline.segments[0].frames)
        press("More")
        choose("Keep only the marked part")
        openSubtitles()
        shows("Its video is no longer in the edit, so nothing of it is exported.")
    }

    @Test
    fun oneTrackHasATextForEachVideo() {
        open("h264_bf.mp4", "insert.mp4")
        val (first, second) = draft.timeline.segments.map { it.source }
        fun file(text: String, at: Int) = SubtitleFile("Captions.srt", "1\n00:00:0$at,200 --> 00:00:0$at,700\n$text\n\n")
        fun export(files: Map<Footage?, SubtitleFile>): List<Any> {
            model.changeSubtitles { listOf(SubtitleTrack(SubtitlesFrom.Added(files), "eng", "", true)) }
            openExport("MKV")
            return export().single()
        }
        assertEquals(listOf("eng", "", true, 2, "In one"), export(mapOf(first to file("In one", 1), second to file("In two", 0))))
        // The start of the marked part is the start of the new file, also for texts that belong to no video.
        mark(draft.timeline.frameAt(1_000_000)..draft.timeline.lastFrame)
        assertEquals(listOf("eng", "", true, 1, "In all"), export(mapOf(null to file("In all", 1))))
    }

    @Test
    fun oldFilesAskWhichLettersAreRight() {
        open("h264_bf.mp4")
        openSubtitles()
        add(host.document("old.srt", "texts/windows.srt"))
        screen.onNodeWithText("Which letters are right?").assertExists()
        shows("Café „Zürich“ €")
        picture("subtitles_letters")
        screen.onNodeWithText("Western").performClick()
        screen.onNodeWithText("Cyrillic").performClick()
        shows("Cafй")
        screen.onNodeWithText("Cyrillic").performClick()
        screen.onAllNodesWithText("Western").onLast().performClick()
        screen.onNodeWithText("Use").performClick()
        waitFor("added") { draft.subtitleTracks.isNotEmpty() }
        shows("Café „Zürich“ € second line")
        add(host.document("new.srt", "texts/utf16.srt"))
        assertEquals("no question for Unicode", null, state.unreadSubtitles)
        assertEquals(2, draft.subtitleTracks.size)
        add(host.document("old.srt", "texts/windows.srt"))
        screen.onNodeWithText("Cancel").performClick()
        assertEquals(2, draft.subtitleTracks.size)
    }

    @Test
    fun otherFilesAreRefused() {
        open("h264_bf.mp4")
        for ((name, text) in listOf("a.txt" to "Just words\n", "b.srt" to "", "c.srt" to "1\n00:00:00,500 --> 00:00:01,000\n\n")) {
            assertEquals(emptyList<Any>(), add(name, text))
            assertTrue(state.message, state.message!!.startsWith("$name was not added."))
            model.dismissMessage()
        }
        File(host.documents, "long.srt").writeText("1\n00:00:00,500 --> 00:00:01,000\n" + "Hello ".repeat(700_000))
        assertEquals(emptyList<Any>(), add(host.document("long.srt")))
        assertEquals("long.srt was not added. It is too large.", state.message)
        model.dismissMessage()
        for (clip in listOf("images/png/img_000.png", "noaudio.mp4")) {
            assertEquals(clip, emptyList<Any>(), add(host.document("x.srt", clip)))
            assertTrue(state.message, state.message!!.startsWith("x.srt was not added."))
            model.dismissMessage()
        }
    }

    @Test
    fun thePlaceInSubtitlesIsPrivateToo() {
        open("h264_bf.mp4")
        add("flight.srt", "1\n00:00:00,000 --> 00:00:01,000\nISO 100, GPS (12.9716, 77.5946, 20)\n")
        openSubtitles()
        shows("Its text says where the camera was.")
        close()
        openExport("MKV")
        shows("In the subtitles")
        shows("Leaves out 1 subtitle track, as the text says where the camera was.")
        picture("subtitles_place")
        assertEquals(emptyList<Any>(), export())
        openExport("MKV")
        screen.onNodeWithText("Keep the place").performScrollTo().performClick()
        shows("Keeps 1 subtitle track: Undetermined")
        assertEquals("ISO 100, GPS (12.9716, 77.5946, 20)", export().single()[4])

        // The same for a video that has such subtitles.
        model.choose(state.export.copy(leaveOut = setOf(Fact.Place)))
        model.open(listOf(saved))
        model.answerReceived(EditorViewModel.Received.Replace)
        waitFor("opened") { state.opening == null && state.main!!.uri == saved }
        openExport("MP4")
        shows("In the subtitles")
        assertEquals(emptyList<Any>(), export())
    }

    @Test
    fun aProjectBringsThemBack() {
        open("h264_bf.mp4")
        add("film.srt", "1\n00:00:00,500 --> 00:00:01,000\nHello\n")
        assertTrue(state.hasUnsavedEdits)
        val track = draft.subtitleTracks.single().run { listOf(language, name, isDefault, (from as SubtitlesFrom.Added).files.values.map { it.name to it.text }) }
        model.saveProject(host.document("subtitles.reelseam"))
        waitFor("saved") { state.done != null }
        File(host.documents, "film.srt").delete()
        open("noaudio.mp4")
        model.open(listOf(host.document("subtitles.reelseam")))
        waitFor("opened") { state.opening == null && draft.subtitles != null }
        val back = draft.subtitleTracks.single()
        assertEquals(track, back.run { listOf(language, name, isDefault, (from as SubtitlesFrom.Added).files.values.map { it.name to it.text }) })
        assertEquals("Hello", back.infoIn(draft.timeline.segments.map { it.source }).values.single().begin)
    }
}
