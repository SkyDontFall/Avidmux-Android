// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import app.reelseam.engine.EffectFile
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Intro, outro and watermark on a wide and on a high video. */
class BrandingTest : ScreenTest() {
    private fun logo(): Uri = File(screen.activity.cacheDir, "logo.png").also { file ->
        val bitmap = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }.let(Uri::fromFile)

    /** With [joins], the intro and outro can be joined to it without re-encoding. */
    private fun addEach(video: String, joins: Boolean) {
        open(video)
        model.setBrand(Branding.Intro, host.clip("h264_bf.mp4"))
        model.setBrand(Branding.Outro, host.clip("h264_bf.mp4"))
        model.setBrand(Branding.Watermark, logo())
        waitFor("kept") { model.brand.files.value.size == 3 }
        val frames = draft.timeline.frameCount
        val main = state.main

        for (kind in listOf(Branding.Intro, Branding.Outro)) {
            press(kind)
            waitFor("added") { state.opening == null && draft.timeline.segments.size == 2 }
            assertTrue(draft.timeline.frameCount > frames)
            assertEquals(main, state.main)
            // It is said at once if the export then has to re-encode. The message would lie over the button.
            if (joins) assertNull(state.message) else waitFor("said") { state.message?.contains("re-encode") == true }
            model.dismissMessage()
            model.undo()
            screen.waitForIdle()
            assertEquals(frames, draft.timeline.frameCount)
        }

        press(Branding.Watermark)
        waitFor("watermarked") { draft.layers.isNotEmpty() }
        val layer = draft.layers.single().layers.single()
        val output = draft.canvas ?: draft.usualSize(state.main!!.source)
        val (width, height) = layer.content.sizeIn(output)
        val placing = layer.style.placing
        // Wholly inside, in the lower right, whatever the shape.
        val right = placing.x.at(0) + width * placing.scale.at(0) / 2
        val bottom = placing.y.at(0) + height * placing.scale.at(0) / 2
        assertTrue("$right $bottom", right in 0.9..1.0 && bottom in 0.9..1.0 && placing.x.at(0) > 0.5 && placing.y.at(0) > 0.5)
        picture("watermark-${video.substringBefore('.')}")
        model.undo()
        screen.waitForIdle()
        assertTrue(draft.layers.isEmpty())
    }

    /** One tap in the menu of "Add video". */
    private fun press(kind: Branding) {
        closePlayProblem()
        screen.waitForIdle()
        choose("Add video")
        choose("Add the ${kind.label.lowercase()}")
    }

    @Test
    fun onAWideVideo() = addEach("h264_bf.mp4", joins = true)

    @Test
    fun onAHighVideo() = addEach("rot90.mp4", joins = false)

    @Test
    fun removingAsksFirst() {
        open("h264_bf.mp4")
        model.setBrand(Branding.Intro, host.clip("h264_bf.mp4"))
        waitFor("kept") { model.brand.files.value.size == 1 }
        closePlayProblem()
        choose("Add video")
        choose("Intro, outro, watermark…")
        press("Remove Intro")
        screen.onNodeWithText("waiting exports", substring = true).assertExists()
        choose("Cancel")
        assertEquals(1, model.brand.files.value.size)
        press("Remove Intro")
        screen.onNode(hasText("Remove") and hasClickAction() and !hasContentDescription("Remove Intro")).performClick()
        waitFor("removed") { model.brand.files.value.isEmpty() }
    }

    @Test
    fun aBatchSaysThatTheWatermarkCannotBeCopied() {
        model.setBrand(Branding.Watermark, logo())
        waitFor("kept") { model.brand.files.value.size == 1 }
        val usual = EffectFile.folder
        // A file is where the folder should be.
        EffectFile.folder = File(screen.activity.cacheDir, "logo.png")
        try {
            model.batch.change { it.copy(videos = listOf(host.clip("h264_bf.mp4")), added = setOf(Branding.Watermark), reencodes = true) }
            waitFor("looked at") { model.batch.state.value.items?.size == 1 }
        } finally {
            EffectFile.folder = usual
        }
        val item = model.batch.state.value.items!!.single()
        assertNull(item.job)
        assertEquals("The watermark could not be copied. Is the storage full?", item.problem)
    }

    @Test
    fun aBatchAddsThemToo() {
        model.setBrand(Branding.Intro, host.clip("h264_bf.mp4"))
        model.setBrand(Branding.Watermark, logo())
        waitFor("kept") { model.brand.files.value.size == 2 }
        val videos = listOf(host.clip("h264_bf.mp4"))
        model.batch.change { it.copy(videos = videos, added = setOf(Branding.Intro, Branding.Watermark), reencodes = true) }
        waitFor("looked at") { model.batch.state.value.items?.size == 1 }
        val item = model.batch.state.value.items!!.single()
        assertNull(item.problem, item.problem)
        val project = item.job!!.parsed
        assertEquals(2, project.segments.size)
        assertEquals(1, project.layers.size)
        // Without re-encoding, a watermark cannot be there.
        model.batch.change { it.copy(reencodes = false) }
        waitFor("looked at again") { model.batch.state.value.items?.singleOrNull()?.job == null }
    }
}
