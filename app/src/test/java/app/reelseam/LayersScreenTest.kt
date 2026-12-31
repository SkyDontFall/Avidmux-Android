// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.app.Activity
import android.content.Intent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import app.reelseam.engine.LayerContent
import app.reelseam.engine.seenSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Adding layers, placing them by hand and by numbers, tracks and split screen. */
@Config(shadows = [HostParcelFileDescriptor::class, HostSurfaceTexture::class])
class LayersScreenTest : ScreenTest() {
    private val layers get() = draft.layers.flatMap { it.layers }
    private val one get() = layers.single()

    private fun tap(text: String) {
        screen.onAllNodes(hasText(text) and hasClickAction()).onFirst().performScrollTo().performClick()
        screen.waitForIdle()
    }

    private fun layersPanel() {
        open("golden/bars.mp4")
        press("More")
        tap("Layers…")
    }

    /** Taps [button] and answers the file browser with this clip. */
    private fun add(button: String, clip: String) {
        val count = layers.size
        val uri = host.document(clip.substringAfterLast('/'), clip)
        tap(button)
        val asked = shadowOf(screen.activity).nextStartedActivityForResult
        screen.runOnUiThread { shadowOf(screen.activity).receiveResult(asked.intent, Activity.RESULT_OK, Intent().setData(uri)) }
        waitFor("added $clip: ${state.message}") { layers.size > count && state.opening == null }
    }

    private fun type(field: String, value: String) {
        screen.onNodeWithContentDescription(field).performScrollTo().performTextReplacement(value)
        screen.onNodeWithContentDescription(field).performImeAction()
        screen.waitForIdle()
    }

    private fun drag(on: String, x: Float, y: Float) {
        waitFor("still picture") { state.picture != null && screen.onAllNodesWithContentDescription(on).fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithContentDescription(on).performTouchInput {
            down(center)
            repeat(5) { moveBy(Offset(width * x / 5, height * y / 5)) }
            up()
        }
        screen.waitForIdle()
    }

    private fun addsAndPlaces() {
        layersPanel()
        add("Add picture", "images/png/img_001.png")
        assertTrue(one.content is LayerContent.Image)
        assertEquals(5_000_000L, one.content.lengthUs)
        picture("layers_picture")

        // By hand: a little to the right snaps to the middle, further to the third.
        drag("Layer on the picture", 0.01f, 0f)
        assertEquals(0.5, one.style.placing.x.at(0), 0.001)
        drag("Layer on the picture", 0.17f, 0f)
        assertEquals(2.0 / 3, one.style.placing.x.at(0), 0.001)
        assertEquals(0.5, one.style.placing.y.at(0), 0.001)

        // By numbers, each one undo step.
        model.changeLayer(one, one.scaled(0.4, 0))
        screen.waitForIdle()
        assertEquals(0.4, one.style.placing.scale.at(0), 0.001)
        model.undo()
        screen.waitForIdle()
        assertEquals(1.0, one.style.placing.scale.at(0), 0.001)
    }

    @Test
    fun aPictureIsAddedAndPlaced() = addsAndPlaces()

    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun aPictureIsAddedAndPlacedInLandscape() = addsAndPlaces()

    private fun locksAndOrders() {
        layersPanel()
        add("Add picture", "golden/transparent.gif")
        assertTrue(one.content is LayerContent.Animation)
        tap("Add text")
        screen.onNodeWithText("Text").performTextReplacement("Hello")
        choose("Add")
        waitFor("text") { layers.size == 2 }
        assertEquals("one above the other", 2, draft.layers.size)
        assertTrue(draft.layers[1].layers.single().content is LayerContent.Text)

        tap("Send down")
        assertTrue(draft.layers[0].layers.single().content is LayerContent.Text)

        // The lock of the upper track, which holds the animation now.
        tap("Lock")
        assertTrue(draft.layers[1].locked)
        val moving = draft.layers[1].layers.single()
        model.selectLayer(moving)
        screen.waitForIdle()
        assertTrue(screen.onAllNodesWithText("This track is locked", substring = true).fetchSemanticsNodes().isNotEmpty())
        drag("Layer on the picture", 0.3f, 0.3f)
        model.changeLayer(moving, moving.scaled(0.5, 0))
        model.raiseLayer(moving, false)
        model.changeLayer(moving, null)
        screen.waitForIdle()
        assertEquals("a locked track stays", moving, draft.layers[1].layers.single())

        tap("Hide")
        tap("Mute")
        assertTrue(draft.layers[1].run { hidden && muted })
        picture("layers_tracks")
    }

    @Test
    fun aLockedTrackCannotMove() = locksAndOrders()

    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun aLockedTrackCannotMoveInLandscape() = locksAndOrders()

    /** Text of a layer has the limits of a title, beyond which it cannot be made. */
    @Test
    fun textKeepsToItsLimits() {
        layersPanel()
        tap("Add text")
        fun typed(text: String, button: String) {
            screen.onNode(hasSetTextAction() and hasText("Text")).performTextReplacement(text)
            choose(button)
        }
        typed("a".repeat(2001), "Add")
        assertTrue("too long", layers.isEmpty())
        typed("a".repeat(2000), "Add")
        waitFor("text") { layers.size == 1 }
        fun text() = one.content as LayerContent.Text
        for ((size, now) in listOf("10" to 10, "9" to 10, "500" to 500, "501" to 500)) {
            type("Text size in ", size)
            assertEquals(size, now, text().size)
        }
        tap("Change text")
        typed("b".repeat(2001), "Change")
        assertEquals('a', text().text.first())
        typed("b".repeat(2000), "Change")
        assertEquals('b', text().text.first())
    }

    private fun splits() {
        layersPanel()
        add("Add video", "golden/cam_a.mp4")
        tap("Main video as layer")
        assertEquals(2, layers.size)
        assertTrue("the copy is below and silent", (draft.layers[0].layers.single().content as LayerContent.Video).segment.motion.silent)
        tap("Choose…")
        choose("Side by side")
        waitFor("split") { state.split != null }
        val (left, right) = layers.map { it.style }
        assertEquals(listOf(0.25, 0.75), listOf(left, right).map { it.placing.x.at(0) })
        for (style in listOf(left, right)) assertEquals("half of the width is seen", 0.5, style.crop.width * style.placing.scale.at(0), 0.001)
        picture("layers_split")

        drag("Borders of the split screen", 0.2f, 0f)
        waitFor("border") { state.split?.borders?.single()?.let { it > 0.6 } == true && layers[0].style.placing.x.at(0) > 0.3 }
        val border = state.split!!.borders.single()
        assertEquals(0.7, border, 0.05)
        assertEquals(border / 2, layers[0].style.placing.x.at(0), 0.001)
        model.undo()
        screen.waitForIdle()
        assertEquals(0.25, layers[0].style.placing.x.at(0), 0.001)
    }

    @Test
    fun theScreenIsSplitAndItsBorderDragged() = splits()

    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun theScreenIsSplitInLandscape() = splits()

    @Test
    fun layersStayWhenThePhoneTurnsAndComeBackFromAProject() {
        layersPanel()
        add("Add picture", "images/png/img_001.png")
        turn("w800dp-h360dp-land")
        assertTrue(screen.onAllNodesWithText("Delete layer").fetchSemanticsNodes().isNotEmpty())
        type("Opacity in %", "50")
        assertEquals(50.0, one.style.placing.opacity.at(0), 0.001)
        type("Length in s", "1.5")
        assertEquals(1_500_000L, one.content.lengthUs)
        tap("Delete layer")
        assertEquals(emptyList<Any>(), draft.layers)
        model.undo()
        screen.waitForIdle()

        model.saveProject(host.document("layers.reelseam"))
        waitFor("saved") { state.projectFile != null }
        val before = draft.layers
        open("noaudio.mp4")
        waitFor("other") { state.main?.name == "noaudio.mp4" }
        model.open(listOf(host.document("layers.reelseam")))
        waitFor("project") { state.projectFile != null && state.opening == null }
        assertEquals(before, draft.layers)
        assertNull(state.message)
    }

    @Test
    fun aVideoLayerEndsWithAFrame() {
        layersPanel()
        add("Add video", "golden/cam_a.mp4")
        val whole = one.content.lengthUs
        val half = one.withLength(whole / 2)
        assertTrue(half.content.lengthUs in whole / 4..whole / 2 + 50_000)
        assertEquals("never longer than the source", whole, half.withLength(whole * 3).content.lengthUs)
        assertEquals(state.main!!.source.info.seenSize.width, draft.usualSize(state.main!!.source).width)
    }
}
