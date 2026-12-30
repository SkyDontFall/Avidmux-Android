// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The list of exports on the screen: adding while one waits, and what can be done with each. */
class QueueScreenTest : ScreenTest() {
    private val exports get() = (RuntimeEnvironment.getApplication() as App).exports

    private fun export() {
        closePlayProblem()
        // A message about the queue can lie over the button. The controls scroll out from under it.
        scrollControls(10_000f)
        choose("Export…")
        waitForSheet { screen.onAllNodesWithText("Lossless").fetchSemanticsNodes().isNotEmpty() }
        val button = "Export without re-encoding"
        waitFor("ready") { screen.onAllNodes(hasText(button) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithText(button).performScrollTo().performClick()
        screen.waitForIdle()
    }

    private fun scrollControls(by: Float) {
        screen.onNode(hasScrollAction() and hasAnyDescendant(hasText("Export…")))
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, by) }
        screen.waitForIdle()
    }

    private fun openList() {
        closePlayProblem()
        // On a wide screen, the button at the top scrolls with the controls.
        scrollControls(-10_000f)
        screen.onNodeWithContentDescription("Exports").performClick()
        screen.waitForIdle()
    }

    /** In what scrolls, so not the message that lies over the screen. */
    private fun shows(text: String) =
        screen.onAllNodes(hasText(text, substring = true) and hasAnyAncestor(hasScrollAction()))[0].performScrollTo()

    /** [which] counts the jobs of the same name from the top. */
    private fun tap(description: String, which: Int = 0) {
        screen.onAllNodesWithContentDescription(description)[which].performScrollTo().performClick()
        screen.waitForIdle()
    }

    /** Two exports are added while the phone is said to be hot, one is removed, and the other then runs. */
    private fun exportTwiceWhileHot(picture: String) {
        var hot = true
        exports.guard.condition = { if (hot) "the phone is hot" else null }
        open("h264_bf.mp4")
        assertEquals(0, screen.onAllNodesWithContentDescription("Exports").fetchSemanticsNodes().size)
        export()
        waitFor("waits") { (model.exportState.value as? ExportState.Running)?.paused != null }
        // A second one can be added although the first has not run.
        screen.onNodeWithText("Export…").assertIsEnabled()
        export()
        waitFor("both queued") { exports.queue.jobs.value.size == 2 }
        val (first, second) = exports.queue.jobs.value
        openList()
        shows("Waits, as the phone is hot.")
        picture("$picture-waiting")
        tap("Remove: ${second.title}", 1)
        waitFor("removed") { exports.queue.jobs.value.size == 1 }

        hot = false
        exports.guard.recheck()
        waitFor("saved") { exports.queue[first.id]?.state == JobState.Done }
        shows("Saved to ")
        screen.onNodeWithContentDescription("View: ${first.title}").performScrollTo().assertIsEnabled()
        picture("$picture-done")
        screen.onNodeWithText("Remove all finished").performScrollTo().performClick()
        waitFor("cleared") { exports.queue.jobs.value.isEmpty() }
        shows("Nothing waits to be exported.")
    }

    @Test
    fun inPortrait() = exportTwiceWhileHot("queue")

    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun inLandscape() = exportTwiceWhileHot("queue-wide")

    @Test
    fun turningThePhoneKeepsTheListOpenAndTheSwitchLetsTheQueueRun() {
        exports.guard.condition = { "the battery is low" }
        open("h264_bf.mp4")
        export()
        openList()
        for (way in listOf("+land", "+port")) {
            turn(way)
            shows("Waits, as the battery is low.")
        }
        screen.onNodeWithText("Wait when hot or low on battery").performScrollTo().performClick()
        waitFor("saved") { exports.queue.jobs.value.single().state == JobState.Done }
    }
}
