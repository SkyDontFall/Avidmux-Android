// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.graphics.Color
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.reelseam.engine.Container
import app.reelseam.engine.Effects
import app.reelseam.engine.Level
import app.reelseam.engine.StillDecoder
import app.reelseam.engine.VideoEncoder
import app.reelseam.engine.VideoInfo
import app.reelseam.engine.VideoSettings
import app.reelseam.engine.VideoSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A marked part is exported as it is in the whole edit, also if it has only a second video. */
class MarkedPartTest : ScreenTest() {
    /** Exports with the sheet. */
    private fun export(container: Container): ExportState.Saved {
        model.choose(state.export.copy(container = container, video = VideoSettings(VideoEncoder.X264, kbps = 5_000)))
        choose("Export…")
        val button = "Re-encode and export"
        waitFor("ready") { screen.onAllNodesWithText(button).fetchSemanticsNodes().isNotEmpty() }
        waitFor("enabled") { runCatching { screen.onNodeWithText(button).assertIsEnabled() }.isSuccess }
        screen.onNodeWithText(button).performScrollTo().performClick()
        runCatching { screen.onNodeWithText("Export anyway").performClick() }
        waitFor("saved") { model.exportState.value.let { it !is ExportState.Running && it != ExportState.Idle } }
        return model.exportState.value.let { it as? ExportState.Saved ?: throw AssertionError("$it") }
    }

    /** The result, which is opened beside its original. */
    private fun exported(container: Container): VideoInfo {
        export(container)
        screen.onNodeWithText("Compare").performClick()
        waitFor("comparison") { state.comparison != null && state.opening == null }
        return state.comparison!!.result.info
    }

    @Test
    fun anHdrPartOfANormalEditIsNormal() {
        open("h264_bf.mp4", "hdr10.mkv")
        mark(draft.timeline.framesOf(1))
        assertFalse("the app shows normal colors", state.output!!.isHdr)
        assertFalse(exported(Container.Mkv).isHdr)
    }

    @Test
    fun aPartHasTheSizeOfTheEdit() {
        open("h264_bf.mp4", "rot90.mp4")
        val wanted = Effects.NONE.sizeOf(state.main!!.source.info)
        mark(draft.timeline.framesOf(1))
        assertEquals(wanted, Effects.NONE.sizeOf(exported(Container.Mp4)))
        val picture = StillDecoder(state.comparison!!.result).use { it.render(5) }
        val left = (0 until picture.width).takeWhile { x ->
            (0 until picture.height step 8).all { y -> picture.getPixel(x, y).let { Color.red(it) + Color.green(it) + Color.blue(it) } < 60 }
        }.size
        assertTrue("$left: fitted with bars, not stretched", left > picture.width / 5)
    }

    /** Else each frame would be copied before it is encoded. */
    @Test
    fun aPartOfTheSameSizeNeedsNoOutput() {
        open("h264_bf.mp4", "h264_nobf.mkv", "rot90.mp4")
        val (main, same, turned) = draft.timeline.segments.map { it.source }
        for (part in listOf(main, same)) assertNull(draft.exportOutput(main, part))
        assertEquals(draft.usualSize(main), draft.exportOutput(main, turned)!!.size)
    }

    /** What a job exports is decided again when its turn comes. */
    @Test
    fun aFasterPartHasTheRateOfTheEdit() {
        open("h264_bf.mp4", "insert.mp4")
        mark(draft.timeline.framesOf(1))
        model.changeSpeed(draft.timeline.framesOf(1), null, 200)
        mark(draft.timeline.framesOf(1))
        screen.activity.contentResolver.openFileDescriptor(export(Container.Mp4).uri, "r")!!.use { VideoSource.open(it) }.use {
            assertEquals(25.0, it.index.run { count * 1e6 / durationUs }, 0.01)
        }
    }

    @Test
    fun aNormalizedFileIsMeasuredAgainIfAnotherPartOfItPlays() {
        open("h264_bf.mp4")
        model.addSounds(listOf(host.clip("sounds/beep.mp3")))
        waitFor("sound added") { state.opening == null && state.soundTracks.size == 2 }
        mark(75..149)
        fun stale(track: Int) = state.soundTracks[track].needsMeasuring(draft.exportSegments, draft.exportStartUs)
        for (track in 0..1) {
            model.normalize(track)
            waitFor("measured") { state.measuring == null && (state.soundTracks[track].level as? Level.Normalized)?.measured != null }
            assertFalse(stale(track))
        }
        press("More")
        choose("Keep only the marked part")
        assertEquals(listOf(false, true), listOf(stale(0), stale(1)))
    }
}
