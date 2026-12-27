// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Someone who sets Android to large text on a small phone gets whole words, and buttons of a normal shape. */
@Config(qualifiers = "w339dp-h734dp-port-340dpi", fontScale = 1.5f)
class LargeTextTest : ScreenTest() {
    private val broken = sortedSetOf<String>()

    /** Names can be of any length. They end in "…" if there is too little room. */
    private val names = Regex(".*\\.mp4|Beginning|Middle ü|End|Track \\d: .*")

    /** Notes every text that is cut off, or goes on in the next line in the middle of a word. */
    private fun look(where: String) {
        screen.waitForIdle()
        picture("large_$where")
        val texts = screen.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes()
        for (node in texts) {
            if (SemanticsActions.SetText in node.config) continue // what is typed moves inside its field
            val found = mutableListOf<TextLayoutResult>()
            screen.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(found) }
            for (layout in found) {
                val text = layout.layoutInput.text.text
                val lines = 0..<layout.lineCount
                // A text that needs more lines than it may have ends without a sign.
                val cutOff = layout.getLineEnd(layout.lineCount - 1) < text.length || lines.any { layout.isLineEllipsized(it) || layout.getLineRight(it) - layout.getLineLeft(it) > layout.size.width + 1 || layout.getLineBottom(it) > layout.size.height + 1 }
                if (cutOff && !names.matches(text)) broken += "$where, cut off: $text"
                for (line in 0..<layout.lineCount - 1) {
                    val end = layout.getLineEnd(line)
                    if (end in 1..<text.length && text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit())
                        broken += "$where: ${text.take(end)}|${text.drop(end)}"
                }
            }
        }
    }

    private fun exists(text: String) = screen.onAllNodes(hasText(text) or hasContentDescription(text)).fetchSemanticsNodes().isNotEmpty()

    private fun tap(text: String, which: Int = 0) {
        closePlayProblem()
        val node = screen.onAllNodes(hasText(text) or hasContentDescription(text))[which]
        try { node.performScrollTo() } catch (_: AssertionError) {}
        node.performClick()
        screen.waitForIdle()
    }

    private fun back() {
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        androidx.test.espresso.Espresso.pressBackUnconditionally()
        screen.waitForIdle()
    }

    private fun editor(where: String) {
        look("start $where")
        open("described.mp4", "insert.mp4")
        look("editor $where")
        tap("Go to…"); look("go to $where"); press("Close")
        press("More"); look("more $where")
        screen.onAllNodes(hasText("Show all controls")).onFirst().performScrollTo().performClick()
        look("all controls $where")
    }

    private fun exportSheet(where: String) {
        open("described.mp4")
        tap("Export…"); look("export $where")
        for (n in 0..<screen.onAllNodes(hasText("Change")).fetchSemanticsNodes().size) if (exists("Change")) tap("Change")
        look("export, all open $where")
    }

    private fun soundSheet(where: String) {
        open("described.mp4")
        tap("Audio: 1 track"); look("audio $where")
    }

    private fun effectsPanel(where: String) {
        open("h264_bf.mp4")
        tap("Effects: none"); look("effects $where")
        tap("By hand, straighten"); look("crop $where"); tap("Done")
        tap("Hide an area…"); look("hide $where"); tap("Done")
        tap("Follow from here")
        waitFor("followed") { state.searching == null && state.message != null }
        model.dismissMessage()
        tap("Examine and stabilize")
        waitFor("stabilized") { state.searching == null && state.message != null }
        model.dismissMessage()
        look("followed and stabilized $where")
    }

    private fun picker(where: String) {
        host.media.addForeign("a video of another app.mp4", "h264_bf.mp4", added = 100)
        choose("Open video or project"); choose("From this phone's videos")
        waitFor("list") { exists("Videos on this phone") }
        repeat(30) { Thread.sleep(10); screen.waitForIdle() }
        look("list $where")
    }

    /** What is in the dialogs, without the dialogs: with a text field in a dialog, Compose never gets idle on the desktop. */
    private fun typing(where: String) {
        fun show(what: String, content: @Composable () -> Unit) {
            screen.runOnUiThread { screen.activity.setContent { MaterialTheme { Box(Modifier.size(560.dp, 93.dp)) { content() } } } }
            screen.waitForIdle()
            screen.onNode(hasSetTextAction()).performTextReplacement("1")
            look("$what $where")
        }
        show("time") { TimeEntry(5_000_000, true, {}) {} }
        show("name") { NameEntry("Marker 1", true, true, {}) {} }
        show("language") { LanguageEntry(true, {}) {} }
    }

    /** On a low screen, a long question must be readable to its end. */
    private fun questions(where: String) {
        fun show(what: String, content: @Composable () -> Unit) {
            screen.runOnUiThread { screen.activity.setContent { MaterialTheme { content() } } }
            look("$what $where")
        }
        val gone = "holiday.mp4 could not be opened. The file could not be read: java.io.FileNotFoundException: No item at content://media/external/video/media/12345"
        show("locate a video") { LocateQuestion(MissingVideo("holiday.mp4", gone, null)) {} }
        show("new files") { ReceivedQuestion(2, true) {} }
        show("question") { Question("Save as JPEG?", "$gone $gone", "Save JPEG", {}, {}) }
    }

    private fun whole() = assertEquals("words that are broken", "", broken.joinToString("\n"))

    @Test fun editorInPortrait() { editor("portrait"); whole() }
    @Test fun exportInPortrait() { exportSheet("portrait"); whole() }
    @Test fun audioInPortrait() { soundSheet("portrait"); whole() }
    @Test fun listInPortrait() { picker("portrait"); whole() }
    @Test fun effectsInPortrait() { effectsPanel("portrait"); whole() }
    @Test @Config(qualifiers = "w734dp-h339dp-land-340dpi", fontScale = 1.5f) fun editorInLandscape() { editor("landscape"); whole() }
    @Test @Config(qualifiers = "w734dp-h339dp-land-340dpi", fontScale = 1.5f) fun exportInLandscape() { exportSheet("landscape"); whole() }
    @Test @Config(qualifiers = "w734dp-h339dp-land-340dpi", fontScale = 1.5f) fun audioInLandscape() { soundSheet("landscape"); whole() }
    @Test @Config(qualifiers = "w734dp-h339dp-land-340dpi", fontScale = 1.5f) fun listInLandscape() { picker("landscape"); whole() }
    @Test @Config(qualifiers = "w734dp-h339dp-land-340dpi", fontScale = 1.5f) fun effectsInLandscape() { effectsPanel("landscape"); whole() }
    @Test @Config(qualifiers = "w734dp-h339dp-land-340dpi", fontScale = 1.5f) fun typingInLandscape() { typing("landscape"); whole() }
    /** Android makes dialogs narrow in landscape, the desktop does not. So the whole screen is as large as a dialog on the phone. */
    @Test @Config(qualifiers = "w360dp-h339dp-land-340dpi", fontScale = 1.5f) fun questionsInLandscape() { questions("landscape"); whole() }
}
