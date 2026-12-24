// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.espresso.Espresso
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** GIF, animated WebP and contact sheets. animation_test in the engine looks at every frame of the first two. */
class MoreExportsTest : ScreenTest() {
    private fun openExport() {
        choose("Export…")
        waitFor("sheet") { screen.onAllNodesWithText("Lossless").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun click(text: String) {
        screen.onAllNodesWithText(text).onLast().performScrollTo().performClick()
        screen.waitForIdle()
    }

    private fun shows(text: String) = screen.onAllNodesWithText(text, substring = true).onFirst().performScrollTo()

    /** The bytes of the saved file. */
    private fun save(button: String): ByteArray {
        screen.onNodeWithText(button).performScrollTo().assertIsEnabled().performClick()
        waitFor("saved") { model.exportState.value.let { it !is ExportState.Running && it != ExportState.Idle } }
        val result = model.exportState.value
        assertTrue("$result", result is ExportState.Saved)
        saved = result as ExportState.Saved
        return screen.activity.contentResolver.openInputStream(saved.uri)!!.use { it.readBytes() }.also { model.dismissExport() }
    }

    /** The app waits a moment before it looks at the frames, by a clock that stands still in tests. */
    private fun waitForSize() {
        shows("Finding out the size…")
        screen.mainClock.advanceTimeBy(400)
        waitFor("size") { screen.onAllNodesWithText("About ", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    private lateinit var saved: ExportState.Saved
    private fun size(bytes: ByteArray) = BitmapFactory.Options().run {
        inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, this)
        outWidth to outHeight
    }

    @Test
    fun aGifOfTheMarkedPart() {
        open("h264_bf.mp4")
        mark(10..39)
        openExport()
        screen.onAllNodesWithText("Set up").onFirst().performScrollTo().performClick()
        waitForSize()
        shows(" for 00:01.200")
        shows("GIF has only 256 colors.")
        click("480×270")
        click("320×180")
        waitForSize()
        shows("Save as GIF")
        picture("gif")
        val gif = save("Save as GIF")
        assertEquals("Pictures/AvidmuxPort/h264_bf.gif", saved.place)
        assertEquals("GIF89a", String(gif, 0, 6))
        assertEquals(320 to 180, size(gif))
        // 12 frames a second, but no frame is there twice.
        assertEquals(15, String(gif, Charsets.ISO_8859_1).split("\u0021\u00f9\u0004").size - 1)
    }

    @Test
    fun anAnimatedWebP() {
        open("rot90.mp4", "h264_bf.mp4", "h264_bf.mp4")
        openExport()
        screen.onAllNodesWithText("Set up").onFirst().performScrollTo().performClick()
        click("WebP")
        shows("Up to 10 seconds are usual.")
        click("Good")
        click("Small file")
        click("Forever")
        click("3 times")
        picture("webp")
        Espresso.pressBack()
        mark(0..9)
        openExport()
        screen.onAllNodesWithText("Set up").onFirst().performScrollTo().performClick()
        click("WebP")
        screen.onNodeWithText("Up to 10 seconds are usual.", substring = true).assertDoesNotExist()
        val webp = save("Save as WebP")
        assertEquals("RIFF", String(webp, 0, 4))
        assertEquals("WEBPVP8X", String(webp, 8, 8))
        assertEquals("upright", 270 to 480, size(webp))
    }

    @Test
    fun hdrGetsNormalColors() {
        open("hdr10.mkv")
        openExport()
        screen.onAllNodesWithText("Set up").onFirst().performScrollTo().performClick()
        shows("This is an HDR video, and GIF cannot hold that.")
        click("WebP")
        shows("This is an HDR video, and WebP cannot hold that.")
    }

    @Test
    fun aContactSheetHasExactFramesAndTheirTimes() {
        open("h264_bf.mp4")
        openExport()
        click("Set up")
        shows("16 frames, 1920×")
        picture("contact_sheet_settings")
        click("PNG")
        val png = save("Save contact sheet")
        assertEquals("Pictures/AvidmuxPort/h264_bf_sheet.png", saved.place)
        val picture = BitmapFactory.decodeByteArray(png, 0, png.size)
        System.getenv("SCREENSHOTS")?.let { File(it, "contact_sheet.png").writeBytes(png) }
        val sheet = ContactSheet()
        val frames = sheet.frames(draft.timeline, draft.timeline.all)
        // The middles of 16 parts of 6 seconds.
        assertEquals(List(16) { ((it + 0.5) * 150 / 16).toInt() }, frames)
        val layout = sheet.Layout(16.0 / 9, 16)
        assertEquals(layout.width to layout.height, picture.width to picture.height)
        for ((i, frame) in frames.withIndex())
            assertEquals("cell $i", frame, numberIn(Bitmap.createBitmap(picture, layout.left(i), layout.top(i), layout.cellWidth, layout.cellHeight)))
        // White letters below each frame.
        for (i in frames.indices) assertTrue("time $i", (0..<layout.cellWidth).any { x ->
            (0..<layout.strip).any { y -> picture.getPixel(layout.left(i) + x, layout.top(i) + layout.cellHeight + y) and 0xFF > 200 }
        })
    }

    @Test
    fun framesOfAContactSheet() {
        open("h264_bf.mp4", "size_1080x1920.mp4")
        val timeline = draft.timeline
        assertEquals("fewer frames than places", (5..9).toList(), ContactSheet(4, 4).frames(timeline, 5..9))
        val across = ContactSheet(2, 1, 640, times = false)
        assertEquals(listOf(148, 151), across.frames(timeline, 147..152).let { listOf(it.first(), it.last()) })
        val sheet = across.draw(timeline, 147..152, 16.0 / 9, { true })
        val layout = across.Layout(16.0 / 9, 2)
        assertEquals("only one row", 640 to layout.top(0) * 2 + layout.cellHeight, sheet.width to sheet.height)
        val y = layout.top(1) + layout.cellHeight / 2
        assertEquals("black beside an upright frame", 0xFF000000.toInt(), sheet.getPixel(layout.left(1) + 3, y))
        assertTrue("not too large", ContactSheet(1, 20, 3840).Layout(9.0 / 16, 20).run { width.toDouble() * height < 41_000_000 && width < 1500 })
    }
}
