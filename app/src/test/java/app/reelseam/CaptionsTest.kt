// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.content.Intent
import androidx.compose.ui.test.assertIsSelected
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
import androidx.test.espresso.Espresso
import app.reelseam.addon.AddOn
import app.reelseam.addon.AddOnException
import app.reelseam.addon.AddOnJob
import app.reelseam.engine.ShownCaption
import app.reelseam.engine.SubtitlesFrom
import app.reelseam.engine.captionsIn
import app.reelseam.engine.draws
import app.reelseam.engine.shown
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Captions from an add-on, on the screen: made, read, corrected, drawn, saved, and everything that can go wrong. */
@Config(shadows = [HostParcelFileDescriptor::class, HostPackageManager::class])
class CaptionsTest : ScreenTest() {
    private fun openSubtitles() {
        press("More")
        tap("Subtitles…")
    }

    private fun tap(text: String) {
        // The texts of a track are looked for in the background, and cannot be tapped while they are old.
        val nodes = screen.onAllNodes(hasText(text) and isEnabled())
        waitFor(text) { nodes.fetchSemanticsNodes().isNotEmpty() }
        val node = nodes.onFirst()
        // Dialogs do not scroll.
        runCatching { node.performScrollTo() }
        node.performClick()
        screen.waitForIdle()
    }

    private fun shows(text: String) = screen.onAllNodesWithText(text, substring = true).onFirst().assertExists()

    @Volatile private var asked = JSONObject()

    /** Hears one word in each half second of the sound: w0, w1 and so on. */
    private fun hears(request: JSONObject, input: InputStream, output: OutputStream, job: AddOnJob): JSONObject {
        asked = request
        val samples = request.getInt(AddOn.SAMPLES)
        assertEquals("all of the sound came", 2 * samples, input.readBytes().size)
        for (i in 0..<samples / 8000) {
            val words = JSONArray().put(JSONArray(listOf(i * 500 + 100, i * 500 + 300, " w$i.")))
            output.write(JSONObject().put("words", words).toString().plus("\n").toByteArray())
        }
        job.progress(1f)
        return JSONObject().put(AddOn.LANGUAGE, "de")
    }

    private val track get() = draft.subtitleTracks.last()
    private val texts: List<ShownCaption> get() = draft.timeline.shown(track.from as SubtitlesFrom.Added)!!
    private fun said() = texts.map { it.caption.text.replace('\n', ' ') }

    private fun make() {
        openSubtitles()
        tap("Make captions")
        waitFor("captions") { model.exportState.value !is ExportState.Running && (state.done != null || state.message != null || model.exportState.value != ExportState.Idle) }
    }

    private fun failure(): String {
        make()
        assertNull("nothing is changed", draft.subtitles)
        return (model.exportState.value as ExportState.Failed).text.also { shows(it); model.dismissExport(); screen.waitForIdle() }
    }

    @Test
    fun captionsAreMadeAndCorrected() {
        HostAddOn.install(does = ::hears)
        open("h264_bf.mp4", "insert.mp4")
        openSubtitles()
        shows("It makes mistakes, so read the result.")
        picture("captions_make")
        Espresso.pressBack()
        make()
        assertEquals("The captions are ready. Look for wrong words: “More”, “Subtitles…”.", state.done)
        assertFalse("nobody has said which language", asked.has(AddOn.LANGUAGE))
        assertEquals("deu", track.language)
        val all = said().joinToString(" ").split(" ")
        assertEquals("both videos", 2, (track.from as SubtitlesFrom.Added).files.size)
        assertEquals("every word once and in order", all.indices.map { "w$it." }, all)

        openSubtitles()
        tap("Texts…")
        picture("captions_texts")
        val first = texts[0]
        tap(first.caption.text)
        picture("captions_change")
        screen.onNode(hasSetTextAction() and hasText(first.caption.text)).performTextReplacement("Better")
        tap("Save")
        waitFor("changed") { texts[0].caption.text == "Better" }
        assertEquals("the times stay", first.fromUs to first.toUs, texts[0].fromUs to texts[0].toUs)

        tap("Better")
        screen.onNode(hasSetTextAction() and hasText(formatTime(first.fromUs))).performTextReplacement("0:00.2")
        tap("Save")
        waitFor("moved") { abs(texts[0].fromUs - 200_000) < 2000 }

        val count = texts.size
        tap("Better")
        // The track behind the dialog has such a button too.
        screen.onAllNodesWithText("Remove").onLast().performClick()
        waitFor("removed") { texts.size == count - 1 }
        model.undo()
        assertEquals("Better", texts[0].caption.text)
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun itFitsInLandscape() {
        HostAddOn.install(does = ::hears)
        open("h264_bf.mp4")
        make()
        // It lies over the buttons for a while.
        tap("OK")
        openSubtitles()
        picture("captions_land")
        tap("Texts…")
        picture("captions_texts_land")
        tap(texts[0].caption.text)
        keyboard(200)
        picture("captions_change_land")
        screen.onNodeWithText("Save").assertExists()
    }

    @Test
    fun captionsAreDrawnAndSaved() {
        HostAddOn.install(does = ::hears)
        open("h264_bf.mp4")
        make()
        openSubtitles()
        val from = track.from as SubtitlesFrom.Added
        assertTrue("on at first", track.isDefault)
        tap("Draw into the picture")
        waitFor("drawn") { draft.timeline.draws(from) }
        assertFalse("players would show the texts twice", track.isDefault)
        screen.onNodeWithText("Draw into the picture").performScrollTo().assertIsSelected()
        fun drawn() = draft.timeline.segments[0].effects.subtitles!!.file!!.file.readText()
        assertTrue(drawn(), "w0." in drawn())
        model.changeCaptions(0) { _, all -> all.run { copy(files = files.mapValues { (_, f) -> f.copy(text = f.text.replace("w0.", "Better")) }) } }
        waitFor("changed in the picture too") { "Better" in drawn() }

        val whole = File(host.documents, "all.srt").also { it.createNewFile() }
        model.saveCaptions(0, host.document("all.srt"))
        waitFor("saved") { state.done == "Saved as all.srt." }
        assertEquals(texts.map { it.caption.text }, captionsIn(whole.readText())!!.map { it.text })

        // Only the marked part, whose start is the start of the file.
        model.dismissMessage()
        mark(draft.timeline.frameAt(1_000_000)..draft.timeline.lastFrame)
        model.saveCaptions(0, host.document("all.srt"))
        waitFor("saved again") { state.done == "Saved as all.srt." }
        assertTrue(whole.readText(), captionsIn(whole.readText())!![0].fromMs < 500)

        tap("Draw into the picture")
        waitFor("not drawn") { draft.timeline.segments[0].effects.subtitles == null }
    }

    @Test
    fun withoutTheAddOnTheAppSaysWhatIsMissing() {
        open("h264_bf.mp4")
        openSubtitles()
        shows("the free add-on “ReelSeam Captions”")
        picture("captions_none")
        tap("Open the download page")
        assertEquals(Intent.ACTION_VIEW, shadowOf(screen.activity).nextStartedActivity.action)
        Espresso.pressBack()

        HostAddOn.install(oldest = AddOn.PROTOCOL + 1, newest = AddOn.PROTOCOL + 1)
        openSubtitles()
        shows("needs a newer ReelSeam")
        assertEquals(0, screen.onAllNodesWithText("Make captions").fetchSemanticsNodes().size)
    }

    @Test
    fun problemsLeaveTheEditAsItWas() {
        open("h264_bf.mp4")
        HostAddOn.install { _, input, _, _ ->
            input.read()
            HostAddOn.dies()
            JSONObject()
        }
        assertTrue("stopped in the middle" in failure())
        HostAddOn.install { _, input, output, _ -> input.readBytes(); output.write("rubbish\n".toByteArray()); JSONObject() }
        assertTrue("does not understand" in failure())
        HostAddOn.install { _, _, _, _ -> throw AddOnException(AddOn.Problem.Memory, "There is not enough free memory.") }
        assertEquals("There is not enough free memory.", failure())
        HostAddOn.install { _, input, _, _ -> input.readBytes(); JSONObject() }
        make()
        assertEquals("The add-on heard nobody speak in this track.", state.message)
        assertNull(draft.subtitles)
        // It works after all of that.
        model.dismissMessage()
        HostAddOn.install(does = ::hears)
        make()
        assertTrue(texts.isNotEmpty())
    }

    @Test
    fun itCanBeCancelled() {
        val begun = CountDownLatch(1)
        val ended = CountDownLatch(1)
        HostAddOn.install { _, _, _, job ->
            begun.countDown()
            while (!job.isCancelled) Thread.sleep(5)
            ended.countDown()
            JSONObject()
        }
        open("h264_bf.mp4")
        openSubtitles()
        tap("Make captions")
        waitFor("begun") { begun.count == 0L }
        shows("Making captions, 0%")
        picture("captions_running")
        tap("Cancel")
        waitFor("ended") { ended.count == 0L && model.exportState.value == ExportState.Idle }
        assertNull(draft.subtitles)
        assertNull(state.message)
    }
}
