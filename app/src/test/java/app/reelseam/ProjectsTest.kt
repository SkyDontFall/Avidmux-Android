// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.reelseam.engine.Project
import app.reelseam.engine.EngineException
import app.reelseam.engine.Container
import app.reelseam.engine.ExportChoices
import app.reelseam.engine.Sound
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectsTest : ScreenTest() {
    private val app get() = screen.activity.application as App
    private val starts = mutableListOf<ViewModelStore>()

    /** What a new start of the app finds. */
    private fun startAgain(): EditorViewModel {
        val factory = viewModelFactory { initializer { EditorViewModel(app) } }
        return ViewModelProvider(ViewModelStore().also { starts += it }, factory)[EditorViewModel::class.java]
    }

    @After
    fun stop() = starts.forEach { it.clear() }

    /** An edit of two files with a cut, markers and a position. */
    private fun makeEdit() {
        model.open(listOf(host.document("a.mp4", "h264_bf.mp4"), host.document("b.mp4", "insert.mp4")))
        waitFor("opened") { state.opening == null && state.draft != null }
        mark(20..39)
        press("Delete marked part")
        mark(100..140)
        model.goTo(120)
        model.choose(ExportChoices(Container.Mkv, Sound.Converted))
    }

    private val edited = listOf("a 0..19", "a 40..149", "b 0..59")

    private fun checkEdit() {
        assertEquals(edited, parts())
        assertEquals(100..140, draft.markers.frames)
        assertEquals(120, draft.frame)
        assertEquals(ExportChoices(Container.Mkv, Sound.Converted), state.export)
        assertEquals("a.mp4", state.main!!.name)
    }

    private fun save(name: String) {
        model.saveProject(host.document(name))
        waitFor("saved") { state.projectFile != null }
    }

    private fun sessionKept() {
        val file = app.getFileStreamPath("session.json")
        waitFor("session kept") { file.exists() && file.readText().contains("\\\"position\\\": 120") }
    }

    /** Android stops the app in the background, which leaves only the files it wrote, and the user comes back. */
    private fun stopAndReturn() {
        sessionKept()
        screen.activityRule.scenario.onActivity { it.viewModelStore.clear() }
        screen.activityRule.scenario.recreate()
    }

    @Test
    fun aSavedProjectOpensToTheSameEdit() {
        makeEdit()
        assertTrue(state.hasUnsavedEdits)
        save("cut.reelseam")
        assertFalse(state.hasUnsavedEdits)
        assertTrue(File(host.documents, "cut.reelseam").readText().contains("\"version\": 3"))
        model.open(listOf(host.clip("noaudio.mp4")))
        waitFor("other video") { state.main?.name == "noaudio.mp4" }
        assertNull(state.projectFile)
        model.open(listOf(host.document("cut.reelseam")))
        waitFor("project") { state.projectFile != null && state.opening == null }
        checkEdit()
        assertFalse(state.hasUnsavedEdits)
        picture("project")
        // Changes go to the same file without asking where.
        model.keepMarked()
        assertTrue(state.hasUnsavedEdits)
        model.saveProject()
        waitFor("saved again") { !state.hasUnsavedEdits }
        model.reset()
        assertEquals(listOf("a 0..149", "b 0..59"), parts())
    }

    @Test
    fun aSlowSaveDoesNotGiveItsFileToTheNextEdit() {
        makeEdit()
        host.whileReading {
            model.saveProject(host.document("slow.reelseam"))
            model.open(listOf(host.clip("noaudio.mp4")))
            // The edit is not saved yet, so opening asks first.
            model.answerReceived(EditorViewModel.Received.Replace)
            waitFor("other video") { state.main?.name == "noaudio.mp4" && state.opening == null }
        }
        waitFor("saved") { state.done == "Saved as slow.reelseam." }
        assertNull(state.projectFile)
        val file = File(host.documents, "slow.reelseam")
        val written = file.readText()
        assertTrue("the edit from before is saved", "a.mp4" in written)
        model.saveProject()
        repeat(20) { screen.waitForIdle(); Thread.sleep(10) }
        assertEquals(written, file.readText())
    }

    @Test
    fun aSubtitleFileThatIsReadSlowlyDoesNotGetIntoTheNextEdit() {
        makeEdit()
        File(host.documents, "late.srt").writeText("1\n00:00:01,000 --> 00:00:02,000\nLate\n")
        host.whileReading {
            model.addSubtitles(host.document("late.srt"))
            model.open(listOf(host.clip("noaudio.mp4")))
            model.answerReceived(EditorViewModel.Received.Replace)
            waitFor("other video") { state.main?.name == "noaudio.mp4" && state.opening == null }
        }
        repeat(30) { screen.waitForIdle(); Thread.sleep(10) }
        assertEquals(0, draft.subtitleTracks.size)
        assertNull(state.message)
    }

    /** Once what was in the file can be put back, and once it cannot. */
    @Test
    fun aFullStorageKeepsTheOldProjectOrSaysThatItIsDamaged() {
        makeEdit()
        save("cut.reelseam")
        val file = File(host.documents, "cut.reelseam")
        val before = file.readText()
        model.keepMarked()
        for (times in 1..2) {
            host.slow.full = times
            model.saveProject()
            waitFor("refused") { state.message != null }
            assertEquals("${state.message}", times == 2, "the file now is damaged" in state.message!!)
            assertEquals(if (times == 1) before else "", file.readText())
            assertTrue(state.hasUnsavedEdits)
            model.dismissMessage()
        }
    }

    /** Some storages give a few bytes at first. */
    @Test
    fun aProjectIsKnownByMoreThanItsFirstByte() {
        val text = "\uFEFF\n {\"format\":\"reelseam-project\"}"
        val slow = object : java.io.InputStream() {
            val bytes = text.byteInputStream()
            override fun read() = bytes.read()
            override fun read(to: ByteArray, from: Int, length: Int) = bytes.read(to, from, 1)
        }
        val starts = mutableListOf<String>()
        assertEquals(text, slow.readProject { starts += it }.decodeToString())
        assertEquals(listOf(true), starts.map { Project.startsLikeOne(it) })
        "{}".byteInputStream().readProject { starts += it }
        assertEquals("{}", starts[1])
    }

    /** Two saves of the same edit, of which the second one has more. */
    @Test
    fun savesFollowEachOther() {
        makeEdit()
        host.whileReading {
            model.saveProject(host.document("cut.reelseam"))
            model.keepMarked()
            model.saveProject(host.document("cut.reelseam"))
        }
        waitFor("saved") { !state.hasUnsavedEdits }
        val wanted = parts()
        model.open(listOf(host.clip("noaudio.mp4")))
        waitFor("other video") { state.main?.name == "noaudio.mp4" }
        model.open(listOf(host.document("cut.reelseam")))
        waitFor("project") { state.projectFile != null && state.opening == null }
        assertEquals(wanted, parts())
    }

    /** Until there are screens for them, transitions and layers only come from a project. */
    @Test
    fun aProjectWithATransitionAndALayerOpens() {
        makeEdit()
        save("plain.reelseam")
        val plain = org.json.JSONObject(File(host.documents, "plain.reelseam").readText())
        val layerVideo = org.json.JSONObject().put("uri", host.document("c.mp4", "noaudio.mp4").toString()).put("name", "c.mp4").put("size", File(host.documents, "c.mp4").length()).put("frames", 150)
        plain.put("version", 5).getJSONArray("sources").put(layerVideo)
        plain.getJSONArray("segments").getJSONObject(2).put("transition", org.json.JSONObject().put("kind", "crossfade").put("lengthUs", 500_000))
        plain.put("layers", org.json.JSONArray().put(org.json.JSONObject().put("muted", false).put("hidden", false).put("locked", false).put("items", org.json.JSONArray().put(
            org.json.JSONObject().put("startUs", 0).put("style", org.json.JSONObject()).put("video", org.json.JSONObject().put("source", 2).put("first", 0).put("last", 9)),
        ))))
        host.document("mixed.reelseam")
        File(host.documents, "mixed.reelseam").writeText(plain.toString())
        model.open(listOf(host.document("mixed.reelseam")))
        waitFor("project") { state.projectFile?.name == "mixed.reelseam" && state.opening == null }
        assertEquals(edited, parts())
        assertEquals(1, draft.timeline.transitionCount)
        assertEquals(3, state.videos.size)
        assertEquals("a.mp4", state.main!!.name)
        // Without the end of a, there is nothing left that the transition could show.
        mark(100..129)
        press("Delete marked part")
        assertEquals(0, draft.timeline.transitionCount)
        assertEquals("A transition was removed, as its two parts have changed.", state.message)
        model.undo()
        assertEquals(1, draft.timeline.transitionCount)
        model.reset()
        assertEquals("the video of the layer is not in it", listOf("a 0..149", "b 0..59"), parts())
        assertEquals(emptyList<Any>(), draft.layers)
    }

    /** The text of added subtitle files is in the project, and their number has no limit. */
    @Test
    fun aProjectThatWouldBeTooLargeToOpenIsNotSaved() {
        open("h264_bf.mp4")
        save("cut.reelseam")
        val file = File(host.documents, "cut.reelseam")
        val before = file.readText()
        val text = (1..55_000).joinToString("\n") { "$it\n00:00:01,000 --> 00:00:02,000\nLine number $it of a long file\n" }
        for (n in 1..3) {
            File(host.documents, "$n.srt").writeText(text)
            model.addSubtitles(host.document("$n.srt"))
            waitFor("added") { draft.subtitleTracks.size == n }
        }
        model.saveProject()
        waitFor("answer") { state.message != null || !state.hasUnsavedEdits }
        assertTrue("${state.message}", state.message.orEmpty().startsWith("The project was not saved, as it would be too large"))
        assertTrue(state.hasUnsavedEdits)
        assertEquals("what was saved before", before, file.readText())

        model.dismissMessage()
        model.undo()
        model.saveProject()
        waitFor("saved") { !state.hasUnsavedEdits }
        model.open(listOf(host.document("cut.reelseam")))
        waitFor("opened again") { state.opening == null && state.draft?.subtitles?.size == 2 && !state.history!!.canUndo }

        File(host.documents, "large.reelseam").writeText("{" + " ".repeat(10_000_000))
        model.open(listOf(host.document("large.reelseam")))
        waitFor("answer") { state.message != null }
        assertEquals("This file is too large to be opened as a project.", state.message)
    }

    @Test
    fun aMissingVideoHasToBeLocated() {
        makeEdit()
        save("cut.reelseam")
        model.open(listOf(host.clip("noaudio.mp4")))
        waitFor("other video") { state.main?.name == "noaudio.mp4" }
        // Windows does not allow it before the app has closed the file.
        waitFor("closed") { File(host.documents, "b.mp4").renameTo(File(host.documents, "moved.mp4")) }
        model.open(listOf(host.document("cut.reelseam")))
        waitFor("question") { state.missing != null }
        assertTrue(state.missing!!.problem, state.missing!!.problem.startsWith("b.mp4 could not be opened."))
        picture("locate")
        screen.onNodeWithText("Locate b.mp4").assertIsDisplayed()

        val first = state.missing
        model.locate(host.clip("h264_bf.mp4"))
        waitFor("wrong file refused") { state.missing != null && state.missing != first }
        assertEquals("h264_bf.mp4 is not the same video: it has 150 frames instead of 60.", state.missing!!.problem)

        model.locate(host.document("moved.mp4"))
        waitFor("project") { state.projectFile != null && state.opening == null }
        assertEquals(edited.dropLast(1) + "moved 0..59", parts())
        assertEquals("the wrong file was closed again", 2, state.videos.size)
    }

    @Test
    fun aChangedVideoIsNotUsed() {
        makeEdit()
        save("cut.reelseam")
        model.open(listOf(host.clip("noaudio.mp4")))
        waitFor("other video") { state.main?.name == "noaudio.mp4" }
        waitFor("closed") { File(host.documents, "a.mp4").delete() }
        host.document("a.mp4", "h264_nobf.mp4") // as many frames, but another file
        model.open(listOf(host.document("cut.reelseam")))
        waitFor("question") { state.missing != null }
        assertEquals("a.mp4 has changed since the project was saved.", state.missing!!.problem)
        screen.onNodeWithText("Do not open").performClick()
        waitFor("given up") { state.opening == null }
        assertEquals("what was open stays", "noaudio.mp4", state.main!!.name)
    }

    @Test
    fun damagedProjectsAreReported() {
        File(host.documents, "bad.reelseam").writeText("{\"format\":\"reelseam-project\",\"version\":1}")
        model.open(listOf(host.document("bad.reelseam")))
        waitFor("message") { state.message == "This project file is damaged." }
        File(host.documents, "new.reelseam").writeText("{\"format\":\"reelseam-project\",\"version\":8}")
        model.open(listOf(host.document("new.reelseam")))
        waitFor("message") { state.message?.contains("newer version") == true }
        assertNull(state.draft)
    }

    @Test
    fun theEditIsBackWhenTheUserReturns() {
        makeEdit()
        stopAndReturn()
        waitFor("restored") { state.draft != null && state.opening == null }
        checkEdit()
        assertTrue("still not saved", state.hasUnsavedEdits)
        assertNull(state.lastSession)
    }

    @Test
    fun theUserDecidesAboutTheLastSession() {
        makeEdit()
        sessionKept()

        // A fresh start in the same process, without a screen.
        val next = startAgain()
        next.begin(returning = false)
        assertEquals(edited.size, next.state.value.lastSession!!.project.segments.size)
        assertNull("nothing happens without asking", next.state.value.draft)
        next.open(listOf(host.clip("noaudio.mp4")))
        assertEquals("opening something else asks first", 1, next.state.value.received.size)
        next.answerReceived(EditorViewModel.Received.Ignore)
        assertTrue(next.state.value.lastSession != null)
        next.continueSession()
        waitFor("continued") { next.state.value.run { draft != null && opening == null } }
        assertEquals(draft.timeline.frameCount, next.state.value.draft!!.timeline.frameCount)
        assertEquals(100..140, next.state.value.draft!!.markers.frames)

        val another = startAgain()
        another.discardSession()
        assertFalse(app.getFileStreamPath("session.json").exists())
    }

    @Test
    fun aLastEditThatCannotBeReadIsKeptAsideAndTheUserIsTold() {
        val file = app.getFileStreamPath("session.json")
        val aside = File(file.path + ".damaged")
        assertNull("nothing to say without one", startAgain().state.value.message)
        assertFalse(aside.exists())
        for ((text, why) in listOf(
            "{\"project\": " to "Its file is damaged.",
            "{\"project\": \"{}\", \"unsaved\": true}" to "This is not a ReelSeam project.",
        )) {
            file.writeText(text)
            val next = startAgain().state.value
            assertNull(next.lastSession)
            assertEquals("The last edit could not be opened. $why", next.message)
            assertEquals(text, aside.readText())
        }
        assertTrue(File(app.filesDir, "events.txt").readText().contains("Reading the last edit: JSONException"))
    }

    @Test
    fun theLastSessionStaysIfTheNewFileDoesNotOpen() {
        makeEdit()
        sessionKept()
        val next = startAgain()
        next.begin(returning = false)
        File(host.documents, "bad.mp4").writeText("not a video")
        next.open(listOf(host.document("bad.mp4")))
        next.answerReceived(EditorViewModel.Received.Replace)
        waitFor("failed") { next.state.value.run { message != null && opening == null } }
        assertTrue(next.state.value.lastSession != null)
        assertTrue(app.getFileStreamPath("session.json").exists())
    }

    @Test
    fun turningThePhoneDoesNotAnswerForTheUser() {
        makeEdit()
        sessionKept()
        // Started again from the launcher, the app asks about the last edit.
        screen.activityRule.scenario.onActivity {
            it.viewModelStore.clear()
            ViewModelProvider(it)[EditorViewModel::class.java].begin(returning = false)
        }
        assertTrue(state.lastSession != null)
        screen.activityRule.scenario.recreate()
        repeat(20) { screen.waitForIdle(); Thread.sleep(10) }
        assertTrue("still asking", state.lastSession != null && state.opening == null)
        assertNull("nothing opened without an answer", state.draft)
        choose("Continue")
        waitFor("continued") { state.draft != null && state.opening == null }
        checkEdit()
    }

    @Test
    fun recentFilesCanBeOpenedAndCleared() {
        makeEdit()
        save("cut.reelseam")
        assertEquals(listOf("cut.reelseam", "b.mp4", "a.mp4"), state.recents.map { it.name })
        assertEquals(state.recents, startAgain().state.value.recents)
        model.clearRecents()
        assertEquals(emptyList<Recent>(), startAgain().state.value.recents)
    }

    /** It can hold names of pictures. */
    @Test
    fun theLogOfOlderVersionsIsDeleted() {
        val old = File(app.filesDir, "log.txt").apply { writeText("The picture “secret.jpg” is damaged\n") }
        assertFalse("secret" in DiagnosticLog(app).text())
        assertFalse(old.exists())
    }

    @Test
    fun theLogTellsWhatHappenedButNoNames() {
        makeEdit()
        save("cut.reelseam")
        model.append(listOf(host.document("gone.mp4")))
        waitFor("reported") { state.message?.contains("could not be read") == true }
        app.log.error("Test", java.io.IOException("/storage/emulated/0/secret.mp4: open failed"))
        val text = app.log.text()
        assertTrue(text, text.contains("mov, h264 640×360, 8-bit ${state.main!!.source.info.transfer}, rotation 0, sound aac 48000 Hz 2 ch, 150 frames"))
        assertTrue(text, text.contains("Opening a video: FileNotFoundException"))
        assertTrue(text, text.contains("Test: IOException"))
        assertTrue(text, text.contains("Android 16"))
        for (secret in listOf("a.mp4", "b.mp4", "gone", "cut", "content:", "documents", "storage", "secret", "reelseam\""))
            assertFalse("$secret in\n$text", secret in text)
        // The engine names pictures of a series in its messages. A name can hold anything.
        app.log.error("Test", EngineException("Move “secret ”\nsecret“.jpg” or “secret.png” away."))
        app.log.error("Test", EngineException("Only “secret"))
        val named = app.log.text()
        assertTrue(named, "Test: Move “…” away.\n" in named && "Test: Only “…”\n" in named && "secret" !in named)
        app.log.clear()
        assertTrue(app.log.text().endsWith("Events:\nnone\n"))
    }
}
