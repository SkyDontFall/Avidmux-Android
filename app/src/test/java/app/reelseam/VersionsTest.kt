// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.reelseam.engine.Project
import app.reelseam.engine.ProjectSegment
import app.reelseam.engine.ProjectSource
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionsTest : ScreenTest() {
    private fun project(last: Int, video: String = "a.mp4") =
        Project(listOf(ProjectSource("content://$video", video, 1, 100)), listOf(ProjectSegment(0, 0, last)), 0, 0, 0)

    @Test
    fun versionsAreFewAndNotTooClose() {
        val versions = Versions(File(screen.activity.cacheDir, "versions-test"))
        fun lasts() = versions.all().map { Project.fromJson(it.file.readText()).segments[0].last }
        versions.add(project(10), onlyIfDue = true, now = 1_000_000)
        versions.add(project(11), onlyIfDue = true, now = 1_000_000 + VERSION_EVERY_MS - 1)
        assertEquals(listOf(10), lasts())
        versions.add(project(11), onlyIfDue = true, now = 1_000_000 + VERSION_EVERY_MS)
        // Saving keeps one at once, but not the same twice.
        versions.add(project(12), onlyIfDue = false, now = 1_000_000 + VERSION_EVERY_MS + 1)
        versions.add(project(12), onlyIfDue = false, now = 1_000_000 + VERSION_EVERY_MS + 2)
        assertEquals(listOf(12, 11, 10), lasts())
        // Another video has its own times.
        versions.add(project(13, "b.mp4"), onlyIfDue = true, now = 1_000_000 + VERSION_EVERY_MS + 3)
        assertEquals(4, versions.all().size)
        for (i in 0..<MOST_VERSIONS + 5) versions.add(project(20 + i), onlyIfDue = false, now = 2_000_000L + i)
        assertEquals(MOST_VERSIONS, versions.all().size)
        assertEquals(20 + MOST_VERSIONS + 4, lasts().first())
    }

    /** A full storage would else keep the half of each try. */
    @Test
    fun aVersionThatCannotBeKeptLeavesNothing() {
        val folder = File(screen.activity.cacheDir, "versions-full")
        val versions = Versions(folder)
        // A folder of this name is in the way.
        File(folder, "1000.new").mkdirs()
        File(folder, "900.new").writeText("the app was stopped here")
        assertThrows(IOException::class.java) { versions.add(project(10), onlyIfDue = false, now = 1000) }
        assertEquals(0, folder.list()!!.size)
    }

    @Test
    fun aVersionOpensAsTheEditWasAndIsNotSaved() {
        open("h264_bf.mp4")
        mark(30..59)
        press("Delete marked part")
        waitFor("kept") { model.versions.all().isNotEmpty() }
        val then = draft
        mark(0..9)
        press("Delete marked part")
        assertTrue(draft.timeline != then.timeline)
        screen.onNodeWithContentDescription("Open").performClick()
        screen.waitForIdle()
        choose("Earlier versions of edits…")
        waitFor("listed") { screen.onAllNodesWithContentDescription("Open h264_bf.mp4", substring = true).fetchSemanticsNodes().isNotEmpty() }
        picture("versions")
        screen.onAllNodesWithContentDescription("Open h264_bf.mp4", substring = true).onFirst().performScrollTo().performClick()
        screen.waitForIdle()
        // What is open is not saved, so Android's usual question comes first.
        choose("Replace")
        waitFor("opened") { state.opening == null && state.draft?.timeline?.frameCount == then.timeline.frameCount }
        assertEquals(then.timeline.segments.map { it.frames }, draft.timeline.segments.map { it.frames })
        assertEquals(null, state.projectFile)
        assertTrue(state.hasUnsavedEdits)
    }
}
