// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class PresetScreenTest : ScreenTest() {
    private fun openSheet() {
        choose("Export…")
        waitForSheet { screen.onAllNodesWithText("Lossless").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun tap(text: String) {
        screen.onNodeWithText(text).performScrollTo().performClick()
        screen.waitForIdle()
    }

    @Test
    fun namesAreMadeFromThePattern() {
        val day = LocalDate.of(2026, 3, 5)
        assertEquals("a_2026-03-05_07", nameFrom("{name}_{date}_{index}", "a", 7, 12, day))
        assertEquals("{index}", nameFrom("{name}", "{index}"))
        assertEquals("a", nameFrom("  ", "a"))
        assertEquals("x_y", nameFrom("x/y", "a"))
    }

    @Test
    fun aPresetSavedFromOneVideoAppliesToAnother() {
        open("h264_bf.mp4")
        model.chooseSize(app.reelseam.engine.PictureSize(320, 320))
        model.savePreset("Square", "{name}_square", reencodes = false)
        model.undo() // Nothing is unsaved then, so the next video opens at once.
        open("h264.mpg")
        openSheet()
        tap("Square")
        waitFor("applied") { draft.canvas == app.reelseam.engine.PictureSize(320, 320) }
        assertEquals("h264_square", state.exportName)
        screen.onNode(hasText("h264_square")).performScrollTo()
        picture("presets")
        model.undo()
        screen.waitForIdle()
        assertEquals(null, draft.canvas)
        tap("Remove “Square”")
        assertEquals(emptyList<Any>(), model.presets.value)
    }
}
