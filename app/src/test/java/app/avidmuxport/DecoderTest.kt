// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaFormat
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.avidmuxport.engine.VideoSource
import app.avidmuxport.engine.breakPhoneDecoder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.MediaCodecInfoBuilder
import org.robolectric.shadows.MediaCodecInfoBuilder.CodecCapabilitiesBuilder
import org.robolectric.shadows.ShadowMediaCodecList

/** The choice between software and the phone's decoder, for which FFmpeg's stands in here. */
class DecoderTest : ScreenTest() {
    @After
    fun repair() {
        breakPhoneDecoder()
        ShadowMediaCodecList.reset()
    }

    /** Gives this phone a chip that decodes H.264 with 8 bits up to this size. */
    private fun addChip(width: Int = 1920, height: Int = 1080) {
        val can = CodecCapabilitiesBuilder.newBuilder().setMediaFormat(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height))
            .setProfileLevels(
                arrayOf(CodecProfileLevel.AVCProfileMain, CodecProfileLevel.AVCProfileHigh)
                    .map { p -> CodecProfileLevel().apply { profile = p; level = CodecProfileLevel.AVCLevel51 } }.toTypedArray(),
            )
            .setColorFormats(intArrayOf(CodecCapabilities.COLOR_FormatYUV420SemiPlanar)).build()
        ShadowMediaCodecList.addCodec(
            MediaCodecInfoBuilder.newBuilder().setName("chip.avc").setIsHardwareAccelerated(true).setIsVendor(true).setCapabilities(can).build(),
        )
    }

    private fun openSheet() {
        choose("Export…")
        waitFor("sheet") { screen.onAllNodesWithText("Frame-exact").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun openSettings() {
        // The first one is for the rotation.
        screen.onAllNodesWithText("Change").onLast().performScrollTo().performClick()
        screen.waitForIdle()
    }

    private fun says(text: String) {
        waitFor(text) { screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithText(text, substring = true).performScrollTo()
    }

    private fun choosePhones() {
        waitFor("offered") { screen.onAllNodes(hasText("The phone's") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithText("The phone's").performScrollTo().performClick()
        screen.waitForIdle()
        assertTrue(model.settings.value.phoneDecoder)
    }

    private fun export(button: String = "Re-encode and export"): ExportState {
        waitFor("ready") { screen.onAllNodes(hasText(button) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithText(button).run { if (button.startsWith("Re")) performScrollTo() else this }.assertIsEnabled().performClick()
        waitFor("done") { model.exportState.value.let { it !is ExportState.Running && it != ExportState.Idle } }
        return model.exportState.value
    }

    /** The number of frames and the width of what was saved. */
    private fun saved(state: ExportState): Pair<Int, Int> {
        assertTrue("$state", state is ExportState.Saved)
        return screen.activity.contentResolver.openFileDescriptor((state as ExportState.Saved).uri, "r")!!.use { VideoSource.open(it) }
            .use { it.index.count to it.info.width }
    }

    @Test
    fun theChoiceIsRememberedAndTheResultIsTheSame() {
        addChip()
        open("h264_bf.mp4")
        openSheet()
        openSettings()
        choosePhones()
        picture("decoder")
        assertTrue("still there when the app starts again", SettingsStore(RuntimeEnvironment.getApplication()).settings.value.phoneDecoder)
        screen.onNodeWithText("Hide").performScrollTo().performClick()
        says("Automatic, decoded by the phone")
        val result = export()
        assertEquals(150 to 640, saved(result))
        assertTrue((result as ExportState.Saved).encoded!!.edit.phoneDecoder)
        assertTrue("Decoding h264 640×360, 8-bit with chip.avc" in (RuntimeEnvironment.getApplication() as App).log.text())
    }

    @Test
    fun aDecoderThatFailsLeavesNoFileAndSoftwareIsOffered() {
        addChip()
        open("h264_bf.mp4")
        model.change { it.copy(phoneDecoder = true) }
        // After what the app compares first, so in the middle of the export.
        breakPhoneDecoder(failAt = 140)
        openSheet()
        val failed = export()
        assertTrue("$failed", failed is ExportState.Failed && "The phone's H.264 decoder stopped at frame 140." in failed.message)
        assertTrue("nothing stays behind", host.media.entries.isEmpty())
        waitFor("message") { screen.onAllNodesWithText("Nothing was saved.", substring = true).fetchSemanticsNodes().isNotEmpty() }
        picture("decoder_failed")
        val result = export("Export with software")
        assertFalse((result as ExportState.Saved).encoded!!.edit.phoneDecoder)
        assertEquals(150 to 640, saved(result))
        assertTrue("only this export uses software", model.settings.value.phoneDecoder)
    }

    @Test
    fun aDecoderThatShowsSomethingWrongIsNotUsedAgain() {
        addChip()
        open("h264_bf.mp4")
        model.change { it.copy(phoneDecoder = true) }
        breakPhoneDecoder(changeAt = 5)
        openSheet()
        val failed = export()
        assertTrue("$failed", failed is ExportState.Failed && "shows frame 5 differently" in failed.message && failed.software != null)
        assertTrue("nothing stays behind", host.media.entries.isEmpty())
        breakPhoneDecoder()
        model.dismissExport()
        openSheet()
        says("Decodes in software, as the phone's decoder cannot be used here. It showed some frames wrong")
        assertFalse((export() as ExportState.Saved).encoded!!.edit.phoneDecoder)
    }

    @Test
    fun everyVideoOfTheEditCounts() {
        addChip()
        open("h264_bf.mp4", "hevc_bf.mp4")
        model.change { it.copy(phoneDecoder = true) }
        openSheet()
        says("hevc_bf.mp4: This phone has no chip that decodes HEVC.")
        // What is not exported does not count.
        mark(0..99)
        openSheet()
        says("Automatic, decoded by the phone")
    }

    @Test
    fun theReasonIsSaidWhereThePhoneCannotDecode() {
        addChip(320, 240)
        open("hevc_bf.mp4")
        openSheet()
        openSettings()
        says("The phone's decoder cannot be used here. This phone has no chip that decodes HEVC.")
        screen.onNodeWithText("The phone's").assertIsNotEnabled()
        picture("decoder_missing")
        open("h264_10.mp4")
        model.change { it.copy(phoneDecoder = true) }
        openSheet()
        says("Decodes in software, as the phone's decoder cannot be used here. This phone has no chip that decodes 10-bit H.264.")
        screen.onAllNodesWithText("decoded by the phone", substring = true).assertCountEquals(0)
        open("h264_bf.mp4")
        openSheet()
        says("The phone's H.264 decoder does not take 640×360.")
    }
}
