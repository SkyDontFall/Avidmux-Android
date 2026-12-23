// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.avidmuxport.engine.VideoSource
import java.io.File
import java.io.RandomAccessFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportingTest : ScreenTest() {
    private fun openSheet() {
        screen.onNodeWithText("Export…").performScrollTo().performClick()
        // The sheet finds out in the background what is possible.
        waitFor("sheet") { screen.onAllNodesWithText("Lossless").fetchSemanticsNodes().isNotEmpty() }
        repeat(30) { screen.waitForIdle(); Thread.sleep(10) }
    }

    private fun export(button: String): VideoSource {
        screen.onNodeWithText(button).performScrollTo().assertIsEnabled().performClick()
        waitFor("exported") { model.exportState.value.let { it !is ExportState.Running && it != ExportState.Idle } }
        val result = model.exportState.value
        assertTrue("$result", result is ExportState.Saved)
        return screen.activity.contentResolver.openFileDescriptor((result as ExportState.Saved).uri, "r")!!.use { VideoSource.open(it) }
    }

    private fun shows(text: String) = screen.onNodeWithText(text, substring = true).performScrollTo()

    @Test
    fun cleanCutsAreExportedAsTheyAre() {
        open("pairs/h264_first.mp4", "pairs/h264_same.mkv")
        mark(30..59)
        press("Delete marked part")
        openSheet()
        shows("All cuts are clean and stay where they are.")
        export("Export without re-encoding").use {
            assertEquals(170, it.index.count)
            assertEquals("h264", it.info.codec)
        }
    }

    @Test
    fun uncleanCutsAreShownBeforeTheyMove() {
        open("h264_bf.mp4")
        mark(33..86)
        press("Delete marked part")
        openSheet()
        picture("export")
        shows("Segment 1 ends at 00:01.320 (frame 32): 3 frames earlier, 00:00.120")
        shows("Segment 2 starts at 00:01.320 (frame 33): 3 frames later, 00:00.120")
        shows("Length 00:03.600 instead of 00:03.840")
        screen.onAllNodesWithText("Go to").onFirst().performScrollTo().performClick()
        screen.waitForIdle()
        assertEquals(32, draft.frame)
        openSheet()
        export("Move 2 cuts and export").use { assertEquals(90, it.index.count) }
        assertEquals("the edit itself stays as it was", 96, draft.timeline.frameCount)
    }

    @Test
    fun differentSettingsAreJoinedWithAWarning() {
        open("pairs/hevc_first.mp4", "pairs/hevc_sets.mp4", "pairs/hevc_first.mp4")
        openSheet()
        picture("risky")
        shows("some players may stop or show errors")
        export("Export without re-encoding").use { assertEquals(300, it.index.count) }
    }

    @Test
    fun differentPicturesAreRefusedWithTheReason() {
        open("h264_bf.mp4", "pairs/other_size.mp4")
        openSheet()
        picture("refused")
        shows("other_size.mp4 cannot follow h264_bf.mp4 without re-encoding: the resolution is 640×352 instead of 640×360.")
        screen.onNodeWithText("Export without re-encoding").assertIsNotEnabled()
    }

    @Test
    fun whenOnlyTheSoundDiffersThePictureIsStillCopied() {
        open("h264_bf.mp4", "pairs/other_layout.mp4")
        openSheet()
        picture("sound_converted")
        shows("The picture is copied exactly, the sound is converted.")
        shows("The parts have different sound: the sound's channel layout is mono instead of stereo.")
        export("Copy picture, convert sound").use {
            assertEquals(250, it.index.count)
            assertEquals(2, it.info.audio.single().channels)
        }
    }

    @Test
    fun reencodingJoinsAnything() {
        open("h264_bf.mp4", "insert.mp4")
        mark(140..159)
        openSheet()
        shows("Parts from other videos are fitted into the frame of h264_bf.mp4")
        export("Re-encode and export").use {
            assertEquals(640, it.info.width)
            assertEquals(20, it.index.count)
        }
    }

    @Test
    fun theSoundIsKeptUnlessThereIsAReason() {
        open("h264_bf.mp4")
        mark(33..86)
        openSheet()
        shows("Keep original sound")
        shows("it may start or stop up to 50 ms from the picture")
        screen.onNodeWithText("Export without re-encoding").assertDoesNotExist()
        model.append(listOf(host.clip("insert.mp4")))
        waitFor("appended") { state.opening == null }
        mark(100..180)
        openSheet()
        shows("The sound will be converted to AAC. The parts come from different videos, so their sound has to be converted to match.")
        screen.onNodeWithText("Keep original sound").assertDoesNotExist()
    }

    /** Opens a video of which only this share is left afterwards, as if its storage had failed. */
    private fun openAndShorten(share: Double, before: () -> Unit) {
        model.open(listOf(host.document("mine.mp4", "h264_bf.mp4")))
        waitFor("opened") { state.opening == null && state.draft != null }
        before()
        RandomAccessFile(File(host.documents, "mine.mp4"), "rw").use { it.setLength((it.length() * share).toLong()) }
    }

    @Test
    fun aVideoThatCanNoLongerBeReadIsNotExported() {
        openAndShorten(0.7) { openSheet() }
        screen.onNodeWithText("Export without re-encoding").performScrollTo().assertIsEnabled().performClick()
        waitFor("stopped") { model.exportState.value.let { it !is ExportState.Running && it != ExportState.Idle } }
        val result = model.exportState.value
        assertTrue("$result", result is ExportState.Failed && "could not be read to its end" in result.message)
        assertTrue("nothing stays behind", host.media.entries.isEmpty())
    }

    @Test
    fun theSheetSaysThatAVideoCanNoLongerBeRead() {
        openAndShorten(0.1) { mark(33..86); press("Delete marked part") }
        openSheet()
        picture("unreadable")
        // Both ways to export a video. Copying a single part would read its file only when it is exported.
        waitFor("message") { screen.onAllNodesWithText("could not be read to its end", substring = true).fetchSemanticsNodes().size == 2 }
        screen.onNodeWithText("Move 2 cuts and export").assertIsNotEnabled()
        screen.onNodeWithText("Re-encode and export").assertIsNotEnabled()
    }

    @Test
    fun noMoreThan300PicturesAtATime() {
        open("h264_bf.mp4", "h264_bf.mp4", "insert.mp4")
        mark(0..300)
        openSheet()
        shows("301 frames are marked. Pictures can be saved for up to 300 frames at a time")
        screen.onNodeWithText("Save 301 pictures").assertIsNotEnabled()
    }

    @Test
    fun picturesAreNumberedByTheEdit() {
        open("h264_bf.mp4", "insert.mp4")
        mark(148..151)
        openSheet()
        screen.onNodeWithText("Save 4 pictures").performScrollTo().performClick()
        waitFor("saved") { model.exportState.value is ExportState.Saved }
        assertEquals(
            (148..151).map { "h264_bf_frame%06d.png".format(it) },
            host.media.entries.values.map { it.values.getAsString("_display_name") },
        )
    }
}
