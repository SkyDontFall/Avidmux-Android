// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import app.avidmuxport.engine.Container
import app.avidmuxport.engine.Effort
import app.avidmuxport.engine.Quality
import app.avidmuxport.engine.VideoEncoder
import app.avidmuxport.engine.VideoSettings
import app.avidmuxport.engine.VideoSource
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** The settings of encoders. encoder_test in the engine looks at what each encoder makes. */
class EncoderTest : ScreenTest() {
    private val passes get() = File(RuntimeEnvironment.getApplication().cacheDir, "passes")

    private fun openSheet(change: Boolean = true) {
        choose("Export…")
        waitFor("sheet") { screen.onAllNodesWithText("Frame-exact").fetchSemanticsNodes().isNotEmpty() }
        if (change) {
            // The first one is for the rotation.
            screen.onAllNodesWithText("Change").onLast().performScrollTo().performClick()
            screen.waitForIdle()
        }
    }

    /** Where a menu is open, the last text is in it. */
    private fun click(text: String) {
        val nodes = screen.onAllNodesWithText(text)
        if (nodes.fetchSemanticsNodes().size == 1) nodes.onLast().performScrollTo()
        nodes.onLast().performClick()
        screen.waitForIdle()
    }

    private fun pick(now: String, wanted: String) {
        screen.onAllNodesWithText(now).onFirst().performScrollTo().performClick()
        screen.waitForIdle()
        screen.onAllNodesWithText(wanted).onLast().performClick()
        screen.waitForIdle()
    }

    private fun says(text: String) {
        waitFor(text) { screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithText(text, substring = true).performScrollTo()
    }

    private fun export(): VideoSource {
        waitFor("ready") { screen.onAllNodes(hasText("Re-encode and export") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithText("Re-encode and export").performScrollTo().assertIsEnabled().performClick()
        waitFor("saved") { model.exportState.value.let { it !is ExportState.Running && it != ExportState.Idle } }
        val result = model.exportState.value
        assertTrue("$result", result is ExportState.Saved)
        assertEquals("notes of two passes are left", emptyList<String>(), passes.list().orEmpty().toList())
        return screen.activity.contentResolver.openFileDescriptor((result as ExportState.Saved).uri, "r")!!.use { VideoSource.open(it) }
    }

    @Test
    fun theFileIsAsTheSettingsSay() {
        open("h264_bf.mp4")
        mark(10..129)
        openSheet(change = false)
        says("to H.264, 640×360")
        screen.onNodeWithText("Automatic").performScrollTo()
        openSheetSettings()
        pick("Automatic", "x265 (HEVC)")
        says("to HEVC, 640×360")
        picture("encoder")
        click("By bitrate")
        says("so it encodes twice")
        screen.onAllNodesWithText("Android may stop the app", substring = true).assertCountEquals(0)
        val field = screen.onNode(hasSetTextAction() and hasText("Bitrate", substring = true))
        field.performScrollTo().performTextReplacement("0.3")
        screen.onAllNodesWithText("Set").onLast().performScrollTo().performClick()
        click("Fast")
        pick("Unchanged", "240p")
        pick("2 seconds", "second")
        says("to HEVC, 426×240")
        picture("encoder_bitrate")
        assertEquals(
            VideoSettings(VideoEncoder.X265, 300, effort = Effort.Fast, keyframes = 1, side = 240), state.export.video,
        )
        screen.onNodeWithText("Hide").performScrollTo().performClick()
        screen.waitForIdle()
        says("x265 (HEVC), 0.3 Mbit/s in two passes, fast, 240p, a keyframe every second")
        export().use {
            assertEquals("hevc", it.info.codec)
            assertEquals(426 to 240, it.info.width to it.info.height)
            assertEquals(120, it.index.count)
            val keys = it.index.keyframesIn(0..119)
            assertTrue("$keys", keys.zipWithNext().all { (a, b) -> b - a <= 25 } && keys.last() >= 95)
            assertTrue("${it.info.videoBitrate}", it.info.videoBitrate in 200_000..330_000)
        }
    }

    @Test
    fun aFileSizeCanBeChosen() {
        open("h264_bf.mp4")
        openSheet()
        click("By file size")
        says("With the sound, the file gets no larger than this.")
        says("For this size, the picture gets about")
        assertEquals(VideoSettings(fileSize = 25_000_000), state.export.video)
        fun type(size: String) {
            screen.onNode(hasSetTextAction() and hasText("File size", substring = true)).performScrollTo().performTextReplacement(size)
            screen.onAllNodesWithText("Set").onLast().performScrollTo().performClick()
        }
        type("0.15")
        says("is little for 640×360, so the picture will look blocky or blurred.")
        picture("encoder_file_size")
        pick("Automatic", "x264 (H.264)")
        says("It looks at the whole video first, so it encodes twice.")
        // The bitrate and the size exclude each other.
        click("By bitrate")
        assertEquals(VideoSettings(VideoEncoder.X264, kbps = 8000), state.export.video)
        click("By file size")
        type("0.6")
        screen.onNodeWithText("Hide").performScrollTo().performClick()
        says("x264 (H.264), at most 0.6 MB")
        export().use { assertEquals(150, it.index.count) }
        val saved = model.exportState.value as ExportState.Saved
        val size = screen.activity.contentResolver.openFileDescriptor(saved.uri, "r")!!.use { it.statSize }
        assertTrue("$size", size in 480_000..600_000)

        open("sounds/surround.mkv")
        openSheet()
        click("By file size")
        type("0.1")
        says("there is no room for the picture")
        screen.onNodeWithText("Re-encode and export").performScrollTo().assertIsNotEnabled()
    }

    private fun openSheetSettings() {
        screen.onAllNodesWithText("Change").onLast().performScrollTo().performClick()
        screen.waitForIdle()
    }

    @Test
    fun whatDoesNotGoTogetherIsSaidAndCanBeChanged() {
        open("h264_bf.mp4")
        openSheet()
        pick("Automatic", "SVT-AV1 (AV1)")
        says("to AV1")
        click("MOV")
        says("MOV files cannot hold AV1 video. Choose another encoder or file type.")
        screen.onNodeWithText("Re-encode and export").performScrollTo().assertIsNotEnabled()
        picture("encoder_problem")
        pick("SVT-AV1 (AV1)", "x264 (H.264)")
        says("to H.264")
        waitFor("no problem") { screen.onAllNodesWithText("cannot hold AV1", substring = true).fetchSemanticsNodes().isEmpty() }
        // No encoder makes video for MPG files, so there is nothing to set.
        click("MPG")
        says("MPG files need MPEG-1 or MPEG-2 video")
        screen.onAllNodesWithText("Encoder settings").assertCountEquals(0)
    }

    @Test
    fun anEncoderThatNeedsTooMuchMemoryIsNotStartedWithoutAsking() {
        freeMemoryIs(50_000_000)
        open("h264_bf.mp4")
        openSheet()
        pick("Automatic", "SVT-AV1 (AV1)")
        says("Android may stop the app")
        pick("Unchanged", "240p")
        waitFor("enough") { screen.onAllNodesWithText("Android may stop the app", substring = true).fetchSemanticsNodes().isEmpty() }
    }

    /** This computer has none of a phone's encoders with a chip. */
    @Test
    fun onlyEncodersThatThePhoneHasAreOffered() {
        open("h264_bf.mp4")
        openSheet()
        screen.onAllNodesWithText("Automatic").onFirst().performScrollTo().performClick()
        screen.waitForIdle()
        for ((label, times) in mapOf("The phone's H.264 encoder" to 1, "The phone's HEVC encoder" to 0, "The phone's AV1 encoder" to 0, "libvpx (VP9)" to 1))
            screen.onAllNodesWithText(label).assertCountEquals(times)
    }

    @Test
    fun settingsCanBeKeptForEveryVideo() {
        open("h264_bf.mp4")
        openSheet()
        screen.onAllNodesWithText("Use for every video").assertCountEquals(0)
        pick("Automatic", "x264 (H.264)")
        click("Small file")
        click("Use for every video")
        val kept = VideoSettings(VideoEncoder.X264, quality = Quality.Small)
        assertEquals(kept, model.settings.value.video)
        assertEquals("the edit has no choice of its own", null, state.export.video)
        screen.onAllNodesWithText("Use for every video").assertCountEquals(0)
        assertEquals("still there when the app starts again", kept, SettingsStore(RuntimeEnvironment.getApplication()).settings.value.video)
        click("High")
        assertEquals(kept.copy(quality = Quality.High), state.export.video)
        click("Reset")
        assertEquals(kept, state.export.video)
        click("By bitrate")
        click("Two passes")
        assertEquals(kept.copy(kbps = 8000, twoPasses = true), state.export.video)
        model.dismissExport()
        export().use { assertEquals("h264" to 150, it.info.codec to it.index.count) }
    }

    @Test
    fun aProjectKeepsItsSettings() {
        open("h264_bf.mp4")
        val video = VideoSettings(VideoEncoder.Vpx, 1500, Quality.High, Effort.Slow, true, 5, 480)
        model.choose(state.export.copy(container = Container.Mkv, video = video))
        val file = host.document("a.avidmuxport", "h264_bf.mp4")
        model.saveProject(file)
        waitFor("saved") { state.projectFile != null }
        model.choose(state.export.copy(video = null))
        model.open(listOf(file))
        waitFor("opened") { state.opening == null && state.export.video != null }
        assertEquals(video, state.export.video)
    }

    /** Android can end the app at any time, also between two passes. */
    @Test
    fun notesFromAnExportThatWasKilledAreDeleted() {
        val left = File(passes, "1/passes").apply { parentFile!!.mkdirs(); writeText("notes") }
        ExportManager(RuntimeEnvironment.getApplication(), DiagnosticLog(RuntimeEnvironment.getApplication()))
        waitFor("deleted") { !left.exists() && !passes.exists() }
    }
}
