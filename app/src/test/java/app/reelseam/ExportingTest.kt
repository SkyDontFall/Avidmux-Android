// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import app.reelseam.engine.VideoSource
import java.io.File
import java.io.RandomAccessFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportingTest : ScreenTest() {
    private fun openSheet() {
        choose("Export…")
        // The sheet finds out in the background what is possible.
        waitForSheet { screen.onAllNodesWithText("Lossless").fetchSemanticsNodes().isNotEmpty() }
        repeat(30) { screen.waitForIdle(); Thread.sleep(10) }
    }

    /** Waits until the sheet has found out that this is possible. */
    private fun ready(button: String): SemanticsNodeInteraction {
        waitFor("ready: $button") { screen.onAllNodes(hasText(button) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        return screen.onNodeWithText(button)
    }

    private fun export(button: String): VideoSource {
        ready(button).performScrollTo().performClick()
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
        open(host.document("mine.mp4", "h264_bf.mp4"))
        before()
        RandomAccessFile(File(host.documents, "mine.mp4"), "rw").use { it.setLength((it.length() * share).toLong()) }
    }

    @Test
    fun aVideoThatCanNoLongerBeReadIsNotExported() {
        openAndShorten(0.7) { openSheet(); ready("Export without re-encoding") }
        ready("Export without re-encoding").performScrollTo().performClick()
        waitFor("stopped") { model.exportState.value.let { it !is ExportState.Running && it != ExportState.Idle } }
        val result = model.exportState.value
        // The queue opens the file again itself, and waits for it to be chosen again.
        assertTrue("$result", result is ExportState.Failed && result.waits && "mine.mp4 could not be opened" in result.message)
        assertTrue("nothing stays behind", host.media.entries.isEmpty())
    }

    @Test
    fun theSheetSaysThatAVideoCanNoLongerBeRead() {
        openAndShorten(0.1) { mark(33..86); press("Delete marked part") }
        openSheet()
        picture("unreadable")
        // Both ways to export a video. Copying a single part would read its file only when it is exported.
        // The preview behind the sheet says it too if its frame was not decoded before.
        val inSheet = hasText("could not be read to its end", substring = true) and hasAnySibling(hasText("Lossless") or hasText("Frame-exact"))
        waitFor("message") { screen.onAllNodes(inSheet).fetchSemanticsNodes().size == 2 }
        screen.onNodeWithText("Move 2 cuts and export").assertIsNotEnabled()
        screen.onNodeWithText("Re-encode and export").assertIsNotEnabled()
    }

    @Test
    fun noMoreThan300PicturesAtATime() {
        open("h264_bf.mp4", "h264_bf.mp4", "insert.mp4")
        mark(0..300)
        openSheet()
        shows("There are 301 frames. Pictures can be saved for up to 300 frames at a time")
        screen.onNodeWithText("Save 301 pictures").assertIsNotEnabled()
    }

    @Test
    fun theLookIsWrittenWithoutEncoding() {
        open("h264_bf.mp4")
        openSheet()
        choose("MOV")
        shows("Rotation and shape")
        screen.onAllNodesWithText("Change").onFirst().performClick()  // the other one is for the encoder
        choose("90° left")
        choose("Other…")
        screen.onNodeWithText("Width to height").performTextReplacement("4:")
        screen.onNodeWithText("Set").assertIsNotEnabled()
        screen.onNodeWithText("Width to height").performTextReplacement("4:5")
        choose("Set")
        picture("look")
        shows("Some players ignore it.")
        export("Export without re-encoding").use {
            assertEquals(270, it.info.rotation)
            assertEquals(4 / 5.0, it.info.displayAspect, 0.005)
            assertEquals(150, it.index.count)
        }
        model.dismissExport()  // its message lies over the button
        openSheet()
        choose("TS")
        shows("TS files cannot store another rotation or shape.")
        export("Export without re-encoding").use { assertEquals(0, it.info.rotation) }
    }

    @Test
    fun aTurnedVideoIsTurnedItselfWhereTheFileCannotSaySo() {
        open("rot90.mp4")
        openSheet()
        choose("TS")
        shows("TS files cannot say that this video is turned, so it would lie on its side.")
        screen.onNodeWithText("Export without re-encoding").assertIsNotEnabled()
        export("Re-encode and export").use {
            assertEquals(0, it.info.rotation)
            assertEquals(360 to 640, it.info.width to it.info.height)
        }
    }

    @Test
    fun rawStreamsSayWhatTheyLack() {
        open("h264_bf.mp4")
        openSheet()
        choose("Raw HEVC")
        shows("Raw HEVC files cannot hold H.264 video.")
        choose("Raw H.264")
        picture("raw")
        shows("The other program must be told the frame rate: 25 frames per second.")
        screen.onNodeWithText("Keep original sound").assertDoesNotExist()
        screen.onNodeWithText("Export without re-encoding").performScrollTo().performClick()
        waitFor("saved") { model.exportState.value is ExportState.Saved }
        assertEquals("Download/ReelSeam/h264_bf.h264", (model.exportState.value as ExportState.Saved).place)
        val entry = host.media.entries.values.single()
        assertEquals("downloads", entry.kind)
        assertTrue("starts with a start code", entry.file.readBytes().take(4) == listOf<Byte>(0, 0, 0, 1))
        open("vfr.mp4")
        openSheet()
        choose("Raw H.264")
        shows("The frames of this part last for different times, which gets lost.")
    }

    /** Waits until so many places of the sheet say this. */
    private fun says(times: Int, text: String) = waitFor("$times times: $text") {
        screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size == times
    }

    @Test
    fun theSheetSaysWhatAndroidDoesNotFind() {
        open("mpeg2.mov")
        openSheet()
        choose("MOV")
        says(1, "Android itself does not find MPEG-2 in MOV files.")  // re-encoded it is found
        choose("FLV")
        says(1, "Android itself cannot read FLV files.")
        says(1, "FLV files cannot hold MPEG-2 video.")
        choose("MPG")
        says(1, "MPG files need MPEG-1 or MPEG-2 video, which this app cannot make.")
        says(0, "Android itself")
        picture("mpg")
        choose("MP4")
        says(2, "Android itself does not find PCM in MP4 files.")  // which is what the clip has
        open("sounds/surround.mkv")
        openSheet()
        says(2, "Android itself does not find AC3 in MKV files.")
        shows("Convert to AAC").performClick()
        says(1, "Android itself does not find AC3 in MKV files.")
        picture("hidden_sound")
        open("two_audio.mp4")
        openSheet()
        screen.onNodeWithText("FLV").performScrollTo().performClick()
        says(2, "FLV files hold only one audio track, and this edit has 2.")
        open("rot90.mp4")
        openSheet()
        says(0, "Android itself")
        shows("MKV").performClick()
        says(1, "Android itself ignores that in MKV files")
        picture("turned_mkv")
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
