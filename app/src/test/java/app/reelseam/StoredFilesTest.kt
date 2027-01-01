// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import app.reelseam.engine.EffectFile
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The list where the user deletes the app's copies of files for effects. */
class StoredFilesTest : ScreenTest() {
    private val storage get() = EffectStorage(screen.activity.application as App, model.versions)
    private fun kept() = EffectFile.folder.list().orEmpty().toSet()
    private fun used() = storage.all(state).files.associate { it.file.name to it }

    private fun lut(name: String): File = File(host.documents, name).apply {
        // Another comment, so another file to the app.
        writeText("# $name\nLUT_3D_SIZE 2\n0 0 0\n1 0 0\n0 1 0\n1 1 0\n0 0 1\n1 0 1\n0 1 1\n1 1 1\n")
    }

    /** Puts that LUT on the whole edit and returns the app's copy. */
    private fun choose(lut: File): EffectFile {
        model.chooseLut(host.document(lut.name), draft.timeline.all, null)
        waitFor("the look") { draft.timeline.segments[0].effects.grade.lut?.label == lut.name }
        return draft.timeline.segments[0].effects.grade.lut!!
    }

    @Test
    fun onlyWhatTheUserChoosesIsDeleted() {
        val one = EffectFile.store("1".byteInputStream(), "one.srt")
        val other = EffectFile.store("other".byteInputStream(), "other.srt")
        open("h264_bf.mp4")
        val undone = choose(lut("undone.cube"))
        val shown = choose(lut("shown.cube"))
        assertTrue("undo needs it", used().getValue(undone.name).isNeeded)
        assertEquals(listOf("shown.cube"), used().getValue(shown.name).labels)

        screen.onNodeWithContentDescription("About and licenses").performClick()
        choose("Stored effect files")
        waitFor("listed") { screen.onAllNodesWithText("4 files", substring = true).fetchSemanticsNodes().isNotEmpty() }
        picture("stored_files")
        screen.onNodeWithText("Delete selected").assertIsNotEnabled()
        fun row(text: String) = screen.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring = true)).let { screen.onNodeWithText(text, substring = true) }
        row("shown.cube").assertIsNotEnabled()

        // Nothing goes without the question, and only what was chosen.
        screen.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Select all without a known use"))
        choose("Select all without a known use")
        screen.onNodeWithText("Delete selected (2", substring = true).assertIsEnabled().performClick()
        screen.waitForIdle()
        picture("stored_files_question")
        choose("Cancel")
        assertEquals(setOf(one.name, other.name, undone.name, shown.name), kept())
        screen.onNodeWithText("Delete selected (2", substring = true).performClick()
        choose("Delete")
        waitFor("deleted") { kept() == setOf(undone.name, shown.name) }

        // Also not if it came into use since it was chosen.
        storage.delete(setOf(shown.file, undone.file, lut("else.cube")), state)
        assertEquals(setOf(undone.name, shown.name), kept())
        assertTrue(File(host.documents, "else.cube").exists())
    }

    /** What a saved project uses is known as long as it is among the recent ones. Without its file it opens and says so, and adding the file again repairs it. */
    @Test
    fun aProjectWithoutItsFileSaysSo() {
        open("h264_bf.mp4")
        val lut = lut("look.cube")
        val file = choose(lut)
        val project = File(host.documents, "Trip.reelseam").apply { writeText("") }
        model.saveProject(host.document("Trip.reelseam"))
        waitFor("saved") { state.projectFile != null && !state.hasUnsavedEdits }
        open("insert.mp4")
        val stored = used().getValue(file.name)
        assertFalse(stored.isNeeded)
        assertTrue("${stored.uses}", "the project “Trip.reelseam”" in stored.uses)
        assertEquals(0, storage.all(state).unread)

        storage.delete(setOf(file.file), state)
        assertFalse(file.file.exists())
        open(host.document("Trip.reelseam"))
        waitFor("said") { state.message?.contains("“look.cube”") == true }
        assertEquals(file, draft.timeline.segments[0].effects.grade.lut)
        model.dismissMessage()
        assertEquals(file, choose(lut))
        assertTrue(file.file.exists())

        open("insert.mp4")
        assertTrue(project.delete())
        assertEquals(1, storage.all(state).unread)
    }
}
