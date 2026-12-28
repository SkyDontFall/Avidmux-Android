// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.avidmuxport.engine.TransitionKind
import app.avidmuxport.engine.VideoSource
import app.avidmuxport.engine.seenSize
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Photos that become an edit, with transitions, and tracks that are mixed. */
@Config(shadows = [HostParcelFileDescriptor::class, HostSurfaceTexture::class])
class SlideshowTest : ScreenTest() {
    private fun exists(text: String) = screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun tap(text: String) {
        screen.onAllNodesWithText(text).onFirst().performScrollTo().performClick()
        screen.waitForIdle()
    }

    /** Picks these pictures of the clips through the menu, as Android answers. */
    private fun pick(vararg numbers: Int) {
        val uris = numbers.map { host.document("p$it.png", "images/png/img_00$it.png") }
        choose("Open video or project")
        choose("Slideshow from photos…")
        val asked = shadowOf(screen.activity).nextStartedActivityForResult
        val data = ClipData.newRawUri("photos", uris[0])
        for (uri in uris.drop(1)) data.addItem(ClipData.Item(uri))
        screen.runOnUiThread { shadowOf(screen.activity).receiveResult(asked.intent, Activity.RESULT_OK, Intent().apply { clipData = data }) }
        waitFor("sheet") { exists("Make slideshow") && exists("p${numbers[0]}.png") }
    }

    private fun made() = waitFor("made") { state.opening == null && state.draft != null }

    private fun shown(frame: Int): Int {
        model.goTo(frame)
        waitFor("picture") { state.pictureFrame == draft.timeline.sourceFrame(draft.frame, state.output) }
        return numberIn(state.picture!!)
    }

    @Test
    fun photosInOrderWithTransitionsAreSavedAndOpenedAgain() {
        pick(1, 2, 3, 4)
        // The second photo to the front, and the last one goes.
        screen.onAllNodesWithText("Up")[1].performClick()
        screen.onAllNodesWithText("Remove")[3].performScrollTo().performClick()
        picture("slideshow_sheet")
        tap("Make slideshow")
        made()
        assertNull(state.message)
        assertEquals(listOf("p2", "p1", "p3").map { "$it 0..0" }, parts())
        val t = draft.timeline
        assertEquals(List(2) { TransitionKind.Crossfade }, t.segments.drop(1).map { it.transition!!.kind })
        assertEquals("three times 3 s, less two half seconds", 8_000_000L, t.durationUs)
        assertEquals(listOf(2, 3), listOf(0, t.lastFrame).map(::shown))
        assertNull(state.playbackProblem)
        picture("slideshow_editor")
        model.goTo(0)
        press("Play")
        waitFor("plays on") { draft.frame > 3 || state.soundProblem != null }
        assertNull(state.soundProblem)
        model.pause()
        assertEquals("Transitions −1 s", draft.transitionsText())

        model.saveProject(host.document("show.avidmux"))
        waitFor("saved") { state.projectFile != null }
        val before = draft
        open("noaudio.mp4")
        waitFor("other") { state.main?.name == "noaudio.mp4" }
        model.open(listOf(host.document("show.avidmux")))
        waitFor("project") { state.projectFile != null && state.opening == null }
        assertEquals(before.timeline.segments.map { it.motion to it.transition }, draft.timeline.segments.map { it.motion to it.transition })
        assertEquals(before.canvas, draft.canvas)
        assertEquals(3, shown(draft.timeline.lastFrame))
    }

    @Test
    fun aSlowZoomMovesAndShortPhotosKeepTheirTransitions() {
        pick(1, 2, 3)
        choose("3 s")
        choose("1 s")
        tap("Slow zoom")
        tap("Make slideshow")
        made()
        val t = draft.timeline
        assertEquals(List(3) { 30 }, t.segments.map { it.count })
        assertEquals("both transitions fit", 2, t.transitionCount)
        t.segments.forEach { assertNotNull(it.effects.zoom) }
        assertEquals("photos are no recent videos", emptyList<String>(), state.recents.map { it.name })

        choose("Export…")
        waitForSheet { exists("to be encoded") }
        picture("slideshow_export")
        waitFor("ready") { runCatching { screen.onNodeWithText("Re-encode and export").assertIsEnabled() }.isSuccess }
        screen.onNodeWithText("Re-encode and export").performScrollTo().performClick()
        choose("Export anyway")
        waitFor("exported") { model.exportState.value.let { it !is ExportState.Running && it != ExportState.Idle } }
        val result = model.exportState.value
        assertTrue("$result", result is ExportState.Saved)
        screen.activity.contentResolver.openFileDescriptor((result as ExportState.Saved).uri, "r")!!.use { VideoSource.open(it) }.use { video ->
            assertEquals(t.frameCount, video.index.count)
            assertEquals(640, video.info.width)
        }
    }

    @Test
    fun transitionsAreChangedAtACut() {
        open("h264_bf.mp4", "insert.mp4")
        val cutsOnly = draft.timeline.durationUs
        model.goTo(draft.timeline.lastFrame)
        press("More")
        tap("Transitions…")
        screen.onNodeWithText("None").performClick()
        choose("Wipe")
        assertEquals(TransitionKind.Wipe, draft.timeline.segments[1].transition!!.kind)
        assertEquals(cutsOnly - 500_000, draft.timeline.durationUs)
        assertNotNull("says how much shorter", draft.transitionsText())
        picture("transitions_sheet")
        screen.onNodeWithText("Wipe").performClick()
        choose("None")
        assertNull(draft.timeline.segments[1].transition)
        assertNull("removed on purpose", state.message)
    }

    /** Pictures 4 to 10 of this folder are stored turned or mirrored, as their Exif data says, and are picture 0 when upright. */
    @Test
    fun photosAreTurnedUprightByExif() {
        val photos = listOf(0, 4, 5, 6, 7, 8, 9, 10).map { host.clip("images/mixed_jpg/img_%03d.jpg".format(it)) }
        model.slideshow(photos, 1, null, false)
        made()
        assertEquals(List(photos.size) { state.main!!.source.info.seenSize }, draft.timeline.segments.map { it.source.info.seenSize })
    }

    private fun mixesTwoTracks() {
        open("h264_bf.mp4")
        press("Audio: 1 track")
        screen.onNodeWithText("Add video track").performScrollTo().performClick()
        screen.onAllNodesWithText("Track 1: ", substring = true)[1].performClick()
        screen.waitForIdle()
        tap("Mix")
        assertEquals(listOf(true, false), state.soundTracks.map { it.mixed })
        screen.onAllNodesWithText("Mix")[1].performScrollTo().performClick()
        screen.waitForIdle()
        assertEquals(listOf(true, true), state.soundTracks.map { it.mixed })
        picture("mixed_tracks")
    }

    @Test
    fun twoTracksAreMixed() = mixesTwoTracks()

    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun landscape() {
        pick(1, 2)
        picture("landscape_slideshow_sheet")
        tap("Make slideshow")
        made()
        picture("landscape_slideshow")
        press("More")
        tap("Transitions…")
        tap("Use on every cut")
        picture("landscape_transitions")
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun landscapeMix() = mixesTwoTracks()

    @Test
    fun theSheetStaysWhenThePhoneTurns() {
        pick(1, 2)
        screen.onAllNodesWithText("Down")[0].performClick()
        turn("w800dp-h360dp-land")
        tap("Make slideshow")
        made()
        assertEquals(listOf("p2 0..0", "p1 0..0"), parts())
    }
}
