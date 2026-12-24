// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.avidmuxport.engine.Fact
import app.avidmuxport.engine.VideoSource
import app.avidmuxport.engine.tagsOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a video says about itself: seen, left out or kept in new files, and its chapters. */
class PrivateDataTest : ScreenTest() {
    private fun openSheet() {
        choose("Export…")
        waitFor("sheet") { screen.onAllNodesWithText("Lossless").fetchSemanticsNodes().isNotEmpty() }
        repeat(30) { screen.waitForIdle(); Thread.sleep(10) }
    }

    private fun switch(title: String) =
        screen.onNode(hasText(title) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).performScrollTo()

    private fun shows(text: String) = screen.onNodeWithText(text, substring = true).performScrollTo()

    /** What the new file tells. */
    private fun export(button: String = "Export without re-encoding"): Map<Fact, List<String>> {
        screen.onNodeWithText(button).performScrollTo().assertIsEnabled().performClick()
        waitFor("exported") { model.exportState.value.let { it !is ExportState.Running && it != ExportState.Idle } }
        val result = model.exportState.value
        assertTrue("$result", result is ExportState.Saved)
        return screen.activity.contentResolver.openFileDescriptor((result as ExportState.Saved).uri, "r")!!.use { file ->
            VideoSource.open(file).use { video ->
                chapters = video.info.chapters.map { it.name to it.startUs / 1000 }
                Fact.entries.associateWith { fact -> video.info.tagsOf(fact).map { it.value } }.filterValues { it.isNotEmpty() }
            }
        }.also { model.dismissExport() }
    }

    private var chapters = emptyList<Pair<String, Long>>()

    @Test
    fun thePlaceIsLeftOutUnlessTheUserWantsIt() {
        open("described.mov")
        openSheet()
        switch("Keep the place").assertIsOff()
        shows("12.9716°, 77.5946°")
        shows("The new file does not say where this was.")
        shows("Keeps date, title, comment and people, leaves out camera of the original")
        screen.onNodeWithText("MOV").performScrollTo().performClick()
        shows("Keeps date, title, comment, people and camera of the original")
        picture("private_data")
        val told = export()
        assertEquals(setOf(Fact.Date, Fact.Title, Fact.Comment, Fact.Person, Fact.Device), told.keys)
        assertEquals(listOf("Secret title", "Secret track"), told[Fact.Title])
        assertEquals(listOf("Secret make", "Secret model"), told[Fact.Device])

        openSheet()
        switch("Keep the place").performClick()
        switch("Keep the place").assertIsOn()
        shows("Everyone who gets the new file can see where this was.")
        assertEquals(listOf("+12.9716+077.5946/"), export()[Fact.Place])
    }

    @Test
    fun eachFactCanBeLeftOut() {
        open("described.mkv")
        openSheet()
        shows("Keeps date, title, comment and people of the original")
        screen.onAllNodesWithText("Change")[1].performScrollTo().performClick()
        for (title in listOf("Title", "People")) switch(title).assertIsOn().performClick()
        switch("Date").assertIsOn()
        shows("Keeps date and comment, leaves out title and people of the original")
        picture("facts")
        screen.onNodeWithText("Re-encode and export").performScrollTo()
        assertEquals(setOf(Fact.Date, Fact.Comment), export("Re-encode and export").keys)
    }

    @Test
    fun whatAFileTypeCannotStoreIsSaid() {
        open("described.mkv")
        openSheet()
        screen.onNodeWithText("TS").performScrollTo().performClick()
        screen.waitForIdle()
        switch("Keep the place").assertIsOff().assertIsNotEnabled()
        shows("Keeps title, leaves out date, comment and people of the original")
        shows("TS files cannot hold chapters.")
        screen.onNodeWithText("Raw H.264").performScrollTo().performClick()
        screen.waitForIdle()
        screen.onNodeWithText("Keep the place").assertDoesNotExist()
        screen.onNodeWithText("Save named markers as chapters").assertDoesNotExist()
    }

    @Test
    fun aVideoThatTellsNothingShowsNoSwitches() {
        open("h264_bf.mp4")
        openSheet()
        screen.onNodeWithText("Keep the place").assertDoesNotExist()
        screen.onNodeWithText("of the original", substring = true).assertDoesNotExist()
        screen.onNodeWithText("Save named markers as chapters").assertDoesNotExist()
    }

    @Test
    fun chaptersComeAndGoWithTheFrames() {
        for (clip in listOf("described.mp4", "described.mov", "described.mkv")) {
            open(clip)
            assertEquals(clip, listOf("Beginning" to 0, "Middle ü" to 50, "End" to 110), draft.named.map { it.name to it.frame })
            assertTrue("opening is no change", !state.hasUnsavedEdits)
        }
        model.goTo(60); model.nameFrame("Mine")
        mark(20..49)
        press("Delete marked part")
        openSheet()
        shows("4 chapters")
        switch("Save named markers as chapters").assertIsOn()
        export("Re-encode and export")
        assertEquals(listOf("Beginning" to 0L, "Middle ü" to 800L, "Mine" to 1200L, "End" to 3200L), chapters)

        openSheet()
        switch("Save named markers as chapters").performClick()
        export("Re-encode and export")
        assertEquals(emptyList<Any>(), chapters)

        model.append(listOf(host.clip("described.mp4")))
        waitFor("added") { state.opening == null }
        assertEquals(listOf(0, 20, 30, 80, 120, 170, 230), draft.named.map { it.frame })
    }

    @Test
    fun theInformationSheetTellsWhatIsInTheFile() {
        open("described.mkv")
        press("More")
        choose("About this video")
        waitFor("details") { screen.onAllNodesWithText("H.264, High", substring = true).fetchSemanticsNodes().isNotEmpty() }
        picture("information")
        for (text in listOf("25 per second", "every 00:01.200", "8 bits per channel, 4:2:0", "AAC, LC", "Subtitles, German", "Secret.txt", "Attached file", "00:02.000", "Middle ü", "Secret comment"))
            shows(text)
    }

    @Test
    fun theInformationSheetKnowsHdr() {
        open("hdr10.mkv")
        press("More")
        choose("About this video")
        waitFor("details") { screen.onAllNodesWithText("Main 10", substring = true).fetchSemanticsNodes().isNotEmpty() }
        shows("BT.2020, PQ")
        shows("brightest point 1000 nits")
        picture("information_hdr")
    }
}
