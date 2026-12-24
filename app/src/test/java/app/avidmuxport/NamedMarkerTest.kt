// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The two markers that mark nothing, and the markers with names. */
class NamedMarkerTest : ScreenTest() {
    private fun goTo(item: String) {
        screen.onNodeWithText("Go to…").performScrollTo().performClick()
        choose(item)
    }

    private fun names() = draft.named.map { "${it.name} ${it.frame}" }

    @Test
    fun markersAtOnePlaceSwitchOffWhatNeedsAMarkedPart() {
        open("h264_bf.mp4")
        model.goTo(30)
        screen.onNodeWithText("Set start").performScrollTo().performClick()
        screen.onNodeWithText("Set end").performScrollTo().performClick()
        screen.onNodeWithText("Marked: nothing").assertIsDisplayed()
        picture("nothing_marked")
        for (label in listOf("Cut marked part", "Copy marked part", "Delete marked part"))
            screen.onNodeWithContentDescription(label).assertIsNotEnabled()
        press("More")
        screen.onNodeWithText("Keep only the marked part").assertIsNotEnabled()
        choose("Mark everything")
        assertTrue(draft.allMarked)
        model.setEnd()
        assertEquals(0..29, draft.markers.frames)
        model.setStart()
        choose("Export…")
        screen.onNodeWithText("The whole edit: 00:06.000").assertIsDisplayed()
        screen.onNodeWithText("Save 150 pictures").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun namedMarkersAreListedRenamedRemovedAndSaved() {
        open("h264_bf.mp4")
        model.goTo(100); model.nameFrame("Goal")
        model.goTo(50); model.nameFrame("Kick-off")
        assertTrue("work that could be lost", state.hasUnsavedEdits)
        mark(10..19)
        press("Delete marked part")
        assertEquals(listOf("Kick-off 40", "Goal 90"), names())
        screen.onNodeWithText("Go to…").performScrollTo().performClick()
        picture("named_markers")
        choose("Goal, 00:03.600")
        assertEquals(90, draft.frame)
        screen.onNodeWithText("Go to…").performScrollTo().performClick()
        screen.onNodeWithContentDescription("Remove Goal").performScrollTo().performClick()
        assertEquals(listOf("Kick-off 40"), names())
        model.undo()
        assertEquals(listOf("Kick-off 40", "Goal 90"), names())
        model.rename(draft.named[0], "Start")

        val file = host.document("names.avidmux")
        model.saveProject(file)
        waitFor("saved") { state.projectFile != null }
        assertFalse(state.hasUnsavedEdits)
        model.reset()
        assertEquals(emptyList<String>(), names())
        model.undo()
        assertEquals(listOf("Start 40", "Goal 90"), names())
        model.removeName(draft.named[0])
        assertTrue(state.hasUnsavedEdits)
        model.open(listOf(file))
        screen.waitForIdle()
        choose("Replace")
        waitFor("opened again") { state.opening == null && names() == listOf("Start 40", "Goal 90") }
    }

    /** Without the dialog, as a text field in a dialog never becomes idle here. */
    @Test
    fun typingAName() {
        var name = ""
        screen.runOnUiThread {
            screen.activity.setContent { MaterialTheme { Box(Modifier.size(560.dp, 93.dp)) { NameEntry("Marker 1", true, true, {}) { name = it } } } }
        }
        screen.waitForIdle()
        screen.onNode(hasSetTextAction()).performTextReplacement("  ")
        screen.onNodeWithText("Add").assertIsNotEnabled()
        screen.onNode(hasSetTextAction()).performTextReplacement(" Goal ")
        choose("Add")
        assertEquals("Goal", name)
    }
}
