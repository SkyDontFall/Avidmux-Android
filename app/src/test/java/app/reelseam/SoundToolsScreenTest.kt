// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import androidx.annotation.OptIn
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import org.junit.Rule
import org.junit.Before
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.common.util.UnstableApi
import android.media.AudioRecord
import android.Manifest.permission.RECORD_AUDIO
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import app.reelseam.engine.Easing
import app.reelseam.engine.SoundFrom
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord

/** Movement points, key color, ducking, beats, lining up by sound and voice recording. */
@OptIn(UnstableApi::class)
@Config(shadows = [HostParcelFileDescriptor::class, HostSurfaceTexture::class])
class SoundToolsScreenTest : ScreenTest() {
    private val layers get() = draft.layers.flatMap { it.layers }
    private val one get() = layers.single()

    /** Stand-ins for the phone's decoders, so that videos play. */
    @get:Rule(order = 0) val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    @Before
    fun forgetDecoders() = MediaCodecUtil.clearDecoderInfoCache()

    @After
    fun microphone() = ShadowAudioRecord.clearSource()

    private fun tap(text: String) {
        screen.onAllNodes(hasText(text) and hasClickAction()).onFirst().performScrollTo().performClick()
        screen.waitForIdle()
    }

    private fun type(field: String, value: String) {
        screen.onNodeWithContentDescription(field).performScrollTo().performTextReplacement(value)
        screen.onNodeWithContentDescription(field).performImeAction()
        screen.waitForIdle()
    }

    private fun openAudio() {
        press("Audio: ${state.soundTracks.size} track" + if (state.soundTracks.size == 1) "" else "s, you hear track ${state.heardNumber + 1}")
        screen.onNodeWithText("Add audio file").performScrollTo()
    }

    private fun addSound(name: String) {
        val count = state.soundTracks.size
        model.addSounds(listOf(host.clip(name)))
        waitFor("sound added") { state.opening == null && state.soundTracks.size > count }
    }

    private fun addLayer(button: String, clip: String) {
        val count = layers.size
        val uri = host.document(clip.substringAfterLast('/'), clip)
        tap(button)
        val asked = shadowOf(screen.activity).nextStartedActivityForResult
        screen.runOnUiThread { shadowOf(screen.activity).receiveResult(asked.intent, Activity.RESULT_OK, Intent().setData(uri)) }
        waitFor("added $clip: ${state.message}") { layers.size > count && state.opening == null }
    }

    private fun listened() {
        waitFor("listened") { state.searching == null }
        screen.waitForIdle()
    }

    private fun pointsAndKeyColor() {
        open("golden/bars.mp4")
        press("More")
        tap("Layers…")
        addLayer("Add picture", "images/png/img_001.png")

        // The first "None" is that of the key color.
        tap("None")
        tap("Green")
        assertEquals(0x00FF00, one.style.key?.color)
        type("Strength in %", "55")
        assertEquals(55, one.style.key?.strength)

        tap("Movement on the timeline")
        assertTrue(state.pointing)
        model.goTo(25)
        screen.waitForIdle()
        tap("Add point")
        assertEquals("the start too", listOf(0L, 1_000_000L), one.pointTimes)
        tap("Even")
        tap("Slow start")
        assertEquals(Easing.Start, one.easingAt(1_000_000))
        picture("movement_points")

        // A change at another frame makes another point, and the others stay.
        model.goTo(50)
        model.changeLayer(one, one.moved(0.8, 0.5, 2_000_000))
        screen.waitForIdle()
        assertEquals(listOf(0L, 1_000_000L, 2_000_000L), one.pointTimes)
        assertEquals(0.5, one.style.placing.x.at(1_000_000), 0.001)
        assertEquals(0.8, one.style.placing.x.at(2_000_000), 0.001)
        tap("Remove point")
        assertEquals(listOf(0L, 1_000_000L), one.pointTimes)
        tap("Done")
        assertTrue(!state.pointing)
    }

    @Test
    fun movementPointsAndKeyColor() = pointsAndKeyColor()

    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun movementPointsAndKeyColorInLandscape() = pointsAndKeyColor()

    private fun beatsAndDucking() {
        open("golden/cam_a.mp4")
        openAudio()
        type("Tempo in per minute", "120")
        assertEquals(40, draft.beats!!.within(draft.timeline.durationUs).size)
        type("Shift beats in ms", "100")
        assertEquals(100_000L, draft.beats!!.within(draft.timeline.durationUs).first())
        assertTrue("beats are snap targets", draft.timeline.frameAt(600_000) in draft.snapTargets())
        tap("Remove beats")
        assertNull(draft.beats)
        tap("Find in track 1")
        listened()
        assertNotNull("found: ${state.message}", draft.beats)

        tap("Settings")
        tap("Quieter while someone speaks")
        type("Depth in dB", "18")
        type("Attack in ms", "100")
        type("Release in ms", "900")
        assertEquals(app.reelseam.engine.Ducking(18, 100, 900), state.soundTracks[0].ducking)
    }

    @Test
    fun beatsAndDuckingAreSet() = beatsAndDucking()

    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun beatsAndDuckingAreSetInLandscape() = beatsAndDucking()

    @Test
    fun aRecordingIsLinedUpAndOneThatDoesNotFitChangesNothing() {
        open("golden/claps.mp4")
        addSound("golden/claps_early.wav")
        model.lineUpTrack(1)
        listened()
        assertEquals(state.message, -1500.0, state.soundTracks[1].shiftMs.toDouble(), 20.0)
        assertTrue(state.message!!, state.message!!.startsWith("Lined up"))

        // Beeps once a second fit in many places.
        addSound("sounds/beep.mp3")
        val before = draft
        model.lineUpTrack(2)
        listened()
        assertEquals(before, draft)
        assertTrue(state.message!!, state.message!!.contains("nothing was changed"))
    }

    @Test
    fun aVideoLayerIsLinedUp() {
        open("golden/claps.mp4")
        press("More")
        tap("Layers…")
        addLayer("Add video", "golden/claps_late.mp4")
        tap("Line up by sound")
        listened()
        assertEquals(state.message, 2_000_000.0, one.startUs.toDouble(), 20_000.0)
    }

    @Test
    fun refusingTheMicrophoneLeavesTheEditAsItWas() {
        open("golden/bars.mp4")
        val before = draft
        openAudio()
        tap("Record voice")
        val asked = shadowOf(screen.activity).lastRequestedPermission
        assertEquals(RECORD_AUDIO, asked.requestedPermissions.single())
        screen.runOnUiThread {
            screen.activity.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions, intArrayOf(PackageManager.PERMISSION_DENIED))
        }
        screen.waitForIdle()
        screen.onAllNodesWithText("Without the permission", substring = true).onFirst().performScrollTo()
        assertEquals(before, draft)
        assertTrue(!state.recording && !state.playing)
    }

    /** A microphone that gives a tenth of a second of silence each tenth of a second, and after so many [blocks] only an error. */
    private fun speak(blocks: Int = Int.MAX_VALUE) {
        var given = 0
        ShadowAudioRecord.setSourceProvider {
            object : ShadowAudioRecord.AudioRecordSource {
                override fun readInByteArray(data: ByteArray, offset: Int, size: Int, blocking: Boolean): Int {
                    Thread.sleep(100)
                    return if (given++ < blocks) size else AudioRecord.ERROR_DEAD_OBJECT
                }
            }
        }
        shadowOf(screen.activity.application).grantPermissions(RECORD_AUDIO)
    }

    /** What was written before the storage was full is kept. */
    @Test
    fun aRecordingThatCannotBeWrittenAnyMoreIsKeptSoFar() {
        assumeTrue("Only Windows refuses to write what is locked", System.getProperty("os.name")!!.startsWith("Windows"))
        speak()
        open("sounds/long.mp4")
        model.record()
        val folder = File(screen.activity.filesDir, "recordings")
        waitFor("begun") { folder.listFiles()?.singleOrNull()?.length()?.let { it > 44 } == true }
        val file = folder.listFiles()!!.single()
        // In the middle of a block of the recording, some blocks from here.
        FileChannel.open(file.toPath(), StandardOpenOption.READ, StandardOpenOption.WRITE).use { channel ->
            channel.lock(44 + 10 * 9600L + 100, 1_000_000_000, false).use {
                // The writing fails here, while nothing of the app's main thread runs.
                Thread.sleep(2000)
            }
        }
        // It stops by itself, without "Stop recording".
        waitFor("stopped") { !state.recording && !state.playing }
        waitFor("added: ${state.message}") { state.soundTracks.size == 2 }
        assertEquals("The recording ended early, as it could not be written. Is the storage full?", state.message)
        assertEquals(1_000_000.0, state.sounds.values.single().source.durationUs.toDouble(), 1000.0)
    }

    /** As when another app takes the microphone. What was recorded before is kept. */
    @Test
    fun aMicrophoneThatEndsEndsTheRecording() {
        for (blocks in listOf(5, 0)) {
            ShadowAudioRecord.clearSource()
            speak(blocks)
            open("sounds/long.mp4")
            val before = state.soundTracks.size
            model.record()
            waitFor("stopped") { !state.recording && !state.playing }
            waitFor("added: ${state.message}") { blocks == 0 || state.soundTracks.size == before + 1 }
            assertEquals("The recording ended early, as the phone gave no more sound from the microphone. Another app may use it.", state.message)
            if (blocks > 0) assertEquals(500_000.0, state.sounds.values.single().source.durationUs.toDouble(), 1000.0)
            model.dismissMessage()
        }
    }

    private fun records() {
        speak()
        // Long, so that playing does not end by itself.
        open("sounds/long.mp4")
        openAudio()
        tap("Record voice")
        waitFor("recording") { state.recording }
        Thread.sleep(400)
        screen.onNodeWithText("Stop recording").performScrollTo()
        // The app is left.
        screen.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        waitFor("added: ${state.message}") { state.soundTracks.size == 2 }
        val track = state.soundTracks[1]
        assertTrue("$track", track.from is SoundFrom.Added && track.mixed && state.soundTracks[0].mixed)
        assertTrue(!state.recording && !state.playing)
        assertTrue("kept: ${state.sounds.values.single()}", !state.sounds.values.single().temporary)
    }

    @Test
    fun theVoiceIsRecordedUntilTheAppIsLeft() = records()

    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun theVoiceIsRecordedInLandscape() = records()
}
