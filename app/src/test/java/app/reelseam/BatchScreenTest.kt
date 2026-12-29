// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.reelseam.engine.VideoSource
import app.reelseam.engine.whole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment

class BatchScreenTest : ScreenTest() {
    private val exports get() = (RuntimeEnvironment.getApplication() as App).exports

    private fun tap(text: String) {
        screen.onAllNodesWithText(text).onFirst().performScrollTo().performClick()
        screen.waitForIdle()
    }

    private fun shows(text: String) = screen.onNode(hasText(text, substring = true)).performScrollTo()

    @Test
    fun oneTemplateRunsOverVideosOfMixedRatesAndLeavesOutAShortOne() {
        open("h264_bf.mp4")
        val second = draft.timeline.frameCount / 6
        // Takes out the second second.
        mark(second..<2 * second)
        press("Delete marked part")
        choose("Export…")
        waitForSheet { screen.onAllNodesWithText("Lossless").fetchSemanticsNodes().isNotEmpty() }
        tap("Templates and batch export…")
        tap("Save the cuts of this edit as a template")
        picture("template")
        // The name cannot be typed in a test of a sheet, so the template is saved directly.
        model.saveTemplate("No second second", app.reelseam.engine.Template.usualFromEnd(draft))
        waitFor("saved") { model.templates.value.size == 1 }

        val videos = listOf("h264_bf.mp4", "pairs/other_rate.mp4", "size_1280x720.mp4").map(host::clip)
        model.batch.change { it.copy(videos = videos) }
        waitFor("looked at") { model.batch.state.value.items?.size == 3 }
        val items = model.batch.state.value.items!!
        assertEquals(listOf(true, true, false), items.map { it.job != null })
        assertTrue(items[2].problem!!, "too short" in items[2].problem!!)
        screen.waitForIdle()
        shows("Left out. It is too short")
        picture("batch")
        tap("Add 2 exports to the queue")
        waitFor("exported") { exports.queue.jobs.value.let { jobs -> jobs.size == 2 && jobs.all { it.state == JobState.Done } } }
        val lengths = exports.queue.jobs.value.map { job ->
            screen.activity.contentResolver.openFileDescriptor(android.net.Uri.parse(job.output), "r")!!.use { VideoSource.open(it) }
                .use { it.index.durationUs / 1_000_000.0 }
        }
        // A second shorter than 6 and 4 seconds, as far as a copy can cut there.
        assertTrue("$lengths", lengths[0] in 4.0..6.0 && lengths[1] in 2.0..4.0)
        assertNull(model.state.value.message)
    }
}
