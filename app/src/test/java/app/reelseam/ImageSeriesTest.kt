// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.app.Activity
import android.content.Intent
import android.content.Intent.ACTION_OPEN_DOCUMENT_TREE
import android.net.Uri
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import app.reelseam.engine.FrameRate
import app.reelseam.engine.StillDecoder
import app.reelseam.engine.VideoSource
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Folders with numbered pictures. */
@Config(shadows = [HostParcelFileDescriptor::class, HostSurfaceTexture::class])
class ImageSeriesTest : ScreenTest() {
    /** Puts pictures of the clips into a folder. [name] makes the new name from the number, or null to leave one out. */
    private fun fill(folder: String, clip: String = "png", name: (Int) -> String?) {
        val files = File(clips, "images/$clip").listFiles()!!.sortedBy { it.name }
        for ((i, file) in files.withIndex()) name(i)?.let { file.copyTo(File(host.documents, "$folder/$it")) }
    }

    private fun exists(text: String) = screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    /** Presses this, which lets Android ask for a folder, and answers with [folder]. */
    private fun chooseFolder(button: String, folder: String?) {
        choose(button)
        val asked = shadowOf(screen.activity).nextStartedActivityForResult
        assertEquals(ACTION_OPEN_DOCUMENT_TREE, asked.intent.action)
        val answer = folder?.let { Intent().setData(host.folders.tree(it)) }
        screen.runOnUiThread { shadowOf(screen.activity).receiveResult(asked.intent, if (answer == null) Activity.RESULT_CANCELED else Activity.RESULT_OK, answer) }
        screen.waitForIdle()
    }

    private fun shownNumber(): Int {
        waitFor("picture") { state.pictureFrame == draft.timeline.sourceFrame(draft.frame) }
        return numberIn(state.picture!!)
    }

    @Test
    fun aFolderBecomesAVideo() {
        // As a program without leading zeros writes them: 10 comes after 9. Two are missing, and other things lie around.
        fill("shots") { if (it == 4 || it == 20) null else "shot $it.PNG" }
        fill("shots", "jpeg") { if (it < 3) "Cover_%05d.jpg".format(it) else null }
        File(host.documents, "shots/notes 1.txt").writeText("no picture")
        choose("Open video or project")
        chooseFolder("Image sequence from a folder…", "shots")
        waitFor("list") { exists("shot 0-29.PNG") }
        assertTrue(exists("28 pictures"))
        assertTrue(exists("2 numbers are missing: 4, 20"))
        assertTrue(exists("Cover_00000-00002.jpg"))
        assertTrue(exists("Length: 00:01.120"))
        picture("images_choice")
        val rate = screen.onNode(hasSetTextAction())
        rate.performTextReplacement("abc")
        screen.onNodeWithText("Open").assertIsNotEnabled()
        rate.performTextReplacement("29.97")
        assertTrue(exists("Length: 00:00.934"))
        screen.onNodeWithText("Open").performScrollTo().assertIsEnabled().performClick()
        waitFor("opened") { state.opening == null && state.draft != null }

        assertEquals("shot 0-29.PNG", state.main!!.name)
        assertEquals(28, draft.timeline.frameCount)
        assertEquals("png", state.main!!.source.info.codec)
        assertNull("photos are played by drawing them", state.playbackProblem)
        picture("images_open")
        for ((frame, number) in listOf(0 to 0, 3 to 3, 4 to 5, 9 to 10, 27 to 29)) {
            model.goTo(frame)
            assertEquals("frame $frame", number, shownNumber())
        }
        assertEquals("30 pictures take exactly 1.001 s", 1_001_000L * 27 / 30, draft.timeline.startUs(27))
        assertEquals(listOf("shot 0-29.PNG"), state.recents.map { it.name })
        assertNull(state.message)
    }

    @Test
    fun theExportHoldsEveryPicture() {
        fill("a") { "%03d.png".format(it) }
        open("h264_bf.mp4")
        mark(20..149)
        press("Delete marked part")
        choose("Add video")
        chooseFolder("At the end, image sequence…", "a")
        waitFor("list") { exists("000-029.png") }
        screen.onNodeWithText("Add at the end").performScrollTo().performClick()
        waitFor("added") { state.opening == null && draft.timeline.frameCount == 50 }
        choose("Add video")
        chooseFolder("Before this frame, image sequence…", null)
        assertFalse("nothing was chosen", exists("Pictures per second"))
        assertEquals(50, draft.timeline.frameCount)

        choose("Export…")
        waitForSheet { exists("000-029.png: An image sequence has to be encoded to become a video.") }
        picture("images_export")
        screen.onNodeWithText("Move 1 cut and export").performScrollTo().assertIsNotEnabled()
        waitFor("ready") { runCatching { screen.onNodeWithText("Re-encode and export").assertIsEnabled() }.isSuccess }
        screen.onNodeWithText("Re-encode and export").performScrollTo().performClick()
        waitFor("exported") { model.exportState.value.let { it !is ExportState.Running && it != ExportState.Idle } }
        val result = model.exportState.value
        assertTrue("$result", result is ExportState.Saved)
        screen.activity.contentResolver.openFileDescriptor((result as ExportState.Saved).uri, "r")!!.use { VideoSource.open(it) }.use { video ->
            assertEquals(50, video.index.count)
            StillDecoder(video).use { d -> assertEquals((0..19) + (0..29), (0..49).map { numberIn(d.render(it)) }) }
        }
    }

    @Test
    fun aProjectFindsItsPicturesAgain() {
        fill("a") { "x%02d.png".format(it) }
        host.folders.hidesSizes = true
        val series = ImageSeries(host.folders.tree("a"), "x", ".png", FrameRate(12, 1))
        model.open(listOf(series.uri))
        waitFor("opened") { state.opening == null && state.draft != null }
        mark(10..19)
        press("Delete marked part")
        model.saveProject(host.document("cut.reelseam"))
        waitFor("saved") { state.projectFile != null }

        fun other() {
            open("noaudio.mp4")
            waitFor("other video") { state.main?.name == "noaudio.mp4" }
        }
        other()
        model.open(listOf(host.document("cut.reelseam")))
        waitFor("project") { state.projectFile != null && state.opening == null }
        assertEquals(listOf("x00-29 0..9", "x00-29 20..29"), parts())
        assertEquals("the same rate", 12, (1_000_000 / draft.timeline.startUs(1)).toInt())

        // The folder has moved, and in the old place are other pictures.
        other()
        waitFor("closed") { File(host.documents, "a").renameTo(File(host.documents, "b")) }
        model.open(listOf(host.document("cut.reelseam")))
        waitFor("question") { state.missing != null }
        assertEquals("x00-29.png could not be opened. The folder could not be read. It may be gone.", state.missing!!.problem)
        picture("images_locate")
        fill("c") { if (it < 29) "x%02d.png".format(it) else null }
        val first = state.missing
        chooseFolder("Choose folder", "c")
        waitFor("refused") { state.missing != null && state.missing != first }
        assertEquals("x00-28.png is not the same video: it has 29 frames instead of 30.", state.missing!!.problem)
        chooseFolder("Choose folder", "b")
        waitFor("project") { state.projectFile != null && state.opening == null }
        assertEquals(20, draft.timeline.frameCount)
        model.goTo(10)
        assertEquals(20, shownNumber())
    }

    @Test
    fun aMissingPictureIsNamedAndTheOthersStay() {
        fill("a", "jpeg") { "Anna %d.jpg".format(it) }
        model.open(listOf(ImageSeries(host.folders.tree("a"), "Anna ", ".jpg", FrameRate(25, 1)).uri))
        waitFor("opened") { state.opening == null && state.draft != null }
        shownNumber()
        assertTrue(File(host.documents, "a/Anna 7.jpg").delete())
        model.goTo(7)
        waitFor("problem") { state.pictureProblem != null }
        assertTrue(state.pictureProblem, "Anna 7.jpg" in state.pictureProblem!!)
        val log = (screen.activity.application as App).log.text()
        assertTrue(log, "The picture “…” is damaged" in log && "Anna" !in log)
        model.goTo(8)
        assertEquals(8, shownNumber())
        assertNull(state.pictureProblem)
    }

    @Test
    fun aFolderWithoutASeries() {
        fill("a") { if (it == 0) "holiday1.png" else null }
        choose("Open video or project")
        chooseFolder("Image sequence from a folder…", "a")
        waitFor("answer") { exists("There are no numbered PNG, JPEG, WebP, BMP or TIFF pictures directly in this folder.") }
        assertFalse(exists("Pictures per second"))
    }

    @Test
    fun namesAndNumbers() {
        fun found(vararg names: String) = FoundSeries.among(names.map { Triple(it, "id $it", 1L) }).map { s -> s.name + s.images.joinToString(prefix = ": ") { "${it.number}" } }
        assertEquals(listOf("a9-11.png: 9, 10, 11"), found("a10.png", "a9.png", "a11.png"))
        // The last number counts, the kinds are apart, and the longest series comes first.
        assertEquals(
            listOf("v2 take 1_0001-0003 left.tif: 1, 2, 3", "1-2.jpg: 1, 2", "1-2.png: 1, 2"),
            found("1.png", "1.jpg", "2.png", "v2 take 1_0002 left.tif", "2.jpg", "v2 take 1_0001 left.tif", "v2 take 1_0003 left.tif"),
        )
        assertEquals("hidden, single, other or without a number", emptyList<String>(), found("._a1.png", "._a2.png", ".1.png", ".2.png", "b1.png", "c1.gif", "c2.gif", "d.png", "e1", "e2"))
        assertEquals(listOf("12345678901234567890-345678901234567891.webp: 345678901234567890, 345678901234567891"), found("12345678901234567891.webp", "12345678901234567890.webp"))

        fun missing(vararg numbers: Int) = FoundSeries.among(numbers.map { Triple("$it.bmp", "$it", 1L) }).single().missingText
        assertNull(missing(5, 6, 7))
        assertEquals("1 number is missing: 6", missing(5, 7))
        assertEquals("4 numbers are missing: 6, 8–10", missing(5, 7, 11))
        assertEquals("6 numbers are missing: 1, 3, 5, 7, 9 …", missing(0, 2, 4, 6, 8, 10, 12))
    }

    @Test
    fun addresses() {
        val series = ImageSeries(host.folders.tree("primary:Pictures/a&b #1"), "50% & more/#", " é.JPG", FrameRate(30000, 1001))
        assertEquals(series, ImageSeries.of(Uri.parse("${series.uri}")))
        assertEquals("the folder is left as it was", "${series.folder}", "${ImageSeries.of(series.uri)!!.folder}")
        for (other in listOf("content://documents/a.mp4", "${series.folder}", "content://documents/a.mp4#images&25%2F1&a&.png", "${series.folder}#images&25&a&.png", "${series.folder}#x"))
            assertNull(other, ImageSeries.of(Uri.parse(other)))
    }
}
