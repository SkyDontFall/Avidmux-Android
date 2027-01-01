// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.app.Notification
import android.app.NotificationManager
import android.net.Uri
import android.os.Looper
import app.reelseam.engine.Container
import app.reelseam.engine.Draft
import app.reelseam.engine.ExportChoices
import app.reelseam.engine.ExportMode
import app.reelseam.engine.Project
import app.reelseam.engine.ProjectSource
import app.reelseam.engine.Timeline
import app.reelseam.engine.VideoSource
import app.reelseam.engine.whole
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The queue with real exports of the desktop engine into a made-up shared storage. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [HostParcelFileDescriptor::class])
class QueueTest {
    @get:Rule val host = HostEngine()

    private val app get() = RuntimeEnvironment.getApplication() as App

    /** A job that copies the whole clip behind [address], which [file] holds now. */
    private fun job(name: String, address: Uri = host.clip("h264_bf.mp4"), file: File = File(clips, "h264_bf.mp4")): QueuedJob {
        val source = app.contentResolver.openFileDescriptor(address, "r")!!.use { VideoSource.open(it) }
        return source.use {
            val draft = Draft(Timeline.of(listOf(source.whole())))
            val project = Project.of(draft, source, ExportChoices(container = Container.Mp4, name = name)) {
                ProjectSource(address.toString(), file.name, file.length(), source.index.count)
            }
            QueuedJob("$name.mp4", project.toJson(), ExportMode.Copy)
        }
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 60_000
        while (!condition()) {
            assertTrue("Timed out: $what", System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    /** As [waitFor], for what the main thread does meanwhile. */
    private fun waitForMain(what: String, condition: () -> Boolean) = waitFor(what) {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }

    private fun ExportManager.settle() = waitFor("the queue is done: ${queue.jobs.value.map { it.state to it.note }}") {
        !isRunning && queue.jobs.value.none { it.state == JobState.Waiting || it.state == JobState.Running }
    }

    private fun files(pending: Int) = host.media.entries.values.filter { it.values.getAsInteger("is_pending") == pending }.mapNotNull { it.values.getAsString("_display_name") }.sorted()

    @Test
    fun jobsRunOneAfterTheOtherAndAMissingFileDoesNotHoldThemUp() {
        val gone = host.document("gone.mp4", "h264_bf.mp4")
        val missing = job("c", gone, File(host.documents, "gone.mp4"))
        File(host.documents, "gone.mp4").delete()
        val exports = app.exports
        for (job in listOf(job("a"), job("b"), missing, job("d"), job("e"))) exports.enqueue(job)
        exports.settle()
        assertEquals(listOf("a.mp4", "b.mp4", "d.mp4", "e.mp4"), files(pending = 0))
        assertTrue(files(pending = 1).isEmpty())
        val waiting = exports.queue.jobs.value.single { it.state != JobState.Done }
        assertEquals(JobState.NeedsFile, waiting.state)
        assertEquals(gone.toString(), waiting.missing)
        assertEquals(0, waiting.strikes)
    }

    @Test
    fun anotherFileIsRefusedAndTheRightOneRunsTheJob() {
        val gone = host.document("gone.mp4", "h264_bf.mp4")
        val missing = job("a", gone, File(host.documents, "gone.mp4"))
        File(host.documents, "gone.mp4").delete()
        val exports = app.exports
        val id = exports.enqueue(missing).id
        exports.settle()
        fun relink(uri: Uri) = kotlinx.coroutines.runBlocking { exports.relink(id, uri) }
        assertNotNull(relink(host.document("other.mp4", "h264.mpg")))
        assertEquals(JobState.NeedsFile, exports.queue[id]!!.state)
        relink(host.document("moved.mp4", "h264_bf.mp4"))
        exports.settle()
        assertEquals(JobState.Done, exports.queue[id]!!.state)
        assertEquals(listOf("a.mp4"), files(pending = 0))
    }

    /** The process ends at [step] of the first job; the next one finds what that left. */
    private fun dieAt(step: JobState) {
        val reached = CountDownLatch(1)
        val first = app.exports
        first.onStep = {
            if (it == step) {
                reached.countDown()
                CountDownLatch(1).await() // never goes on
            }
        }
        first.enqueue(job("a"))
        first.enqueue(job("b"))
        assertTrue(reached.await(60, TimeUnit.SECONDS))
        val second = ExportManager(app, app.log)
        second.resume()
        second.settle()
        assertEquals("$step", listOf("a.mp4", "b.mp4"), files(pending = 0))
        assertEquals("$step", emptyList<String>(), files(pending = 1))
        assertEquals(listOf(JobState.Done, JobState.Done), second.queue.jobs.value.map { it.state })
        assertEquals(if (step == JobState.Running) 1 else 0, second.queue.jobs.value.first().strikes)
    }

    @Test
    fun aDeathWhileWritingLeavesOneFile() = dieAt(JobState.Running)

    @Test
    fun aDeathWithACompleteFileLeavesOneFile() = dieAt(JobState.Complete)

    @Test
    fun aDeathAfterPublishingLeavesOneFile() = dieAt(JobState.Published)

    @Test
    fun aDeathAfterAFinishedJobLeavesOneFile() = dieAt(JobState.Done)

    @Test
    fun aJobWaitsForRoomAndRunsWhenThereIsSome() {
        val told = File(app.filesDir, "free_bytes").apply { writeText("1000") }
        val exports = app.exports
        val id = exports.enqueue(job("a")).id
        exports.settle()
        assertEquals(JobState.NeedsSpace, exports.queue[id]!!.state)
        assertTrue(host.media.entries.isEmpty())
        told.delete()
        exports.tryAgain(id)
        exports.settle()
        assertEquals(JobState.Done, exports.queue[id]!!.state)
    }

    /** Else it would begin from zero at each start of the app. */
    @Test
    fun aJobThatFillsTheStorageRunsAgainOnlyWhenAsked() {
        val told = File(app.filesDir, "free_bytes")
        val exports = app.exports
        var begun = 0
        exports.onStep = {
            if (it == JobState.Running && begun++ == 0) {
                told.writeText("0")
                throw IOException("No space left on device")
            }
        }
        val id = exports.enqueue(job("a")).id
        exports.settle()
        assertEquals(JobState.Failed, exports.queue[id]!!.state)
        assertTrue(exports.queue[id]!!.note!!, "Make room" in exports.queue[id]!!.note!!)
        assertTrue(host.media.entries.isEmpty())
        told.delete()
        exports.resume()
        // Once this one is done, the other would have run too.
        exports.enqueue(job("b"))
        exports.settle()
        assertEquals(JobState.Failed, exports.queue[id]!!.state)
        assertEquals(2, begun)
        exports.tryAgain(id)
        exports.settle()
        assertEquals(JobState.Done, exports.queue[id]!!.state)
    }

    /** Runs [block] while the queue cannot be written. Fails if anything ended the app meanwhile. */
    private fun whileNothingCanBeWritten(block: () -> Unit) {
        val free = File(app.filesDir, "free_bytes").apply { writeText("0") }
        // In the way of the file that is written first.
        val blocked = File(app.filesDir, "queue.json.new").apply { mkdir() }
        val before = Thread.getDefaultUncaughtExceptionHandler()
        var crash: Throwable? = null
        Thread.setDefaultUncaughtExceptionHandler { _, e -> crash = e }
        try {
            block()
            // What was started may still be about to fail.
            Thread.sleep(300)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
            blocked.delete()
            free.delete()
        }
        crash?.let { throw AssertionError("The app would have ended", it) }
    }

    private val ExportManager.saysNotWritten get() = (state.value as? ExportState.Failed)?.message?.endsWith("Is the storage full?") == true

    @Test
    fun aQueueThatCannotBeWrittenDoesNotEndTheApp() {
        val told = File(app.filesDir, "free_bytes").apply { writeText("0") }
        val exports = app.exports
        val id = exports.enqueue(job("a")).id
        exports.settle()
        told.delete()
        whileNothingCanBeWritten {
            exports.dismiss()
            exports.resume()
            waitFor("said at the start") { exports.saysNotWritten }
            exports.dismiss()
            exports.tryAgain(id)
            assertTrue("said on trying again", exports.saysNotWritten)
            exports.dismiss()
            exports.remove(id)
            assertTrue("said on removing", exports.saysNotWritten)
        }
        assertEquals(JobState.NeedsSpace, exports.queue[id]!!.state)
        exports.resume()
        waitFor("done") { exports.queue[id]!!.state == JobState.Done }
    }

    /** Neither a job that is about to run nor one that is writing its file can put down how it went. */
    private fun fullDuringAJob(from: (ExportManager) -> Unit) {
        val exports = app.exports
        var hot = true
        exports.guard.condition = { "the phone is hot".takeIf { hot } }
        val ids = listOf("a", "b").map { exports.enqueue(job(it)).id }
        waitFor("paused") { exports.busy.value?.paused != null }
        whileNothingCanBeWritten {
            hot = false
            from(exports)
            waitFor("both wait for room: ${exports.queue.jobs.value.map { it.state }}") { ids.all { exports.queue[it]!!.state == JobState.NeedsSpace } }
        }
        assertTrue(files(pending = 0).isEmpty())
        exports.resume()
        waitFor("done") { ids.all { exports.queue[it]!!.state == JobState.Done } }
        assertEquals(listOf("a.mp4", "b.mp4"), files(pending = 0))
    }

    @Test
    fun jobsThatCannotBeWrittenDownWaitForRoom() = fullDuringAJob { it.guard.recheck() }

    @Test
    fun anUnfinishedJobIsRecoveredAlthoughTheQueueCannotBeWritten() {
        val reached = CountDownLatch(1)
        val first = app.exports
        first.onStep = {
            reached.countDown()
            CountDownLatch(1).await() // never goes on
        }
        first.enqueue(job("a"))
        assertTrue(reached.await(60, TimeUnit.SECONDS))
        lateinit var second: ExportManager
        whileNothingCanBeWritten {
            second = ExportManager(app, app.log)
            second.resume()
            waitFor("recovered") { second.queue.jobs.value.single().state == JobState.NeedsSpace }
        }
        second.resume()
        waitFor("done") { !second.isRunning && second.queue.jobs.value.single().state == JobState.Done }
        assertEquals(listOf("a.mp4"), files(pending = 0))
    }

    /** Holds up whoever wants to write a file, and counts them as [waiting]. */
    private fun gate(waiting: AtomicInteger): CountDownLatch = object : CountDownLatch(1) {
        override fun await() {
            waiting.incrementAndGet()
            super.await()
        }
    }.also { host.media.gate = it }

    /** One export of the queue and one apart from it run at once. The app shows the second one, the notification the first. */
    private fun cancelOneOfTwo(shown: (ExportManager) -> ExportState?, left: String) {
        val exports = app.exports
        val waiting = AtomicInteger()
        val gate = gate(waiting)
        exports.enqueue(job("queued"))
        waitFor("the queue runs") { waiting.get() == 1 }
        val sheet = app.contentResolver.openFileDescriptor(host.clip("h264_bf.mp4"), "r")!!.use { VideoSource.open(it) }
        sheet.use { source ->
            val timeline = Timeline.of(listOf(source.whole()))
            exports.start(ExportJob.Pictures(List(2) { timeline.sourceFrame(it) }, 0, "quick"))
            waitFor("both run") { waiting.get() == 2 }
            exports.cancel(shown(exports))
            gate.countDown()
            waitFor("over") { !exports.isRunning }
        }
        assertEquals(listOf(left), files(pending = 0).map { it.substringBefore('_').substringBefore('.') }.distinct())
        assertTrue(files(pending = 1).isEmpty())
    }

    @Test
    fun cancelInTheNotificationStopsTheExportOfTheQueue() = cancelOneOfTwo({ it.busy.value }, left = "quick")

    @Test
    fun cancelInTheAppStopsTheExportThatItShows() = cancelOneOfTwo({ it.state.value }, left = "queued")

    @Test
    fun aRemovedJobLeavesNothing() {
        val exports = app.exports
        exports.onStep = { if (it == JobState.Running) exports.remove(exports.queue.jobs.value.first { job -> job.state == JobState.Running }.id) }
        exports.enqueue(job("a"))
        exports.settle()
        assertTrue(exports.queue.jobs.value.isEmpty())
        assertTrue(host.media.entries.isEmpty())
    }

    @Test
    fun aTimeLimitPutsTheJobBackWithoutAStrike() {
        val exports = app.exports
        var stopped = 0
        exports.onStep = { if (it == JobState.Running && stopped++ < 2) exports.timeLimit() }
        val id = exports.enqueue(job("a")).id
        repeat(2) {
            waitFor("stopped") { !exports.isRunning && exports.queue[id]!!.state == JobState.Waiting && stopped > it }
            // As when the user opens the app.
            exports.appVisible = true
            exports.resume()
        }
        exports.settle()
        assertEquals(JobState.Done, exports.queue[id]!!.state)
        assertEquals(0, exports.queue[id]!!.strikes)
        assertEquals(listOf("a.mp4"), files(pending = 0))
    }

    @Test
    fun aJobThatUsedAWholeTimeLimitAloneNeedsTheAppOpen() {
        val exports = app.exports
        var stopped = false
        exports.onStep = {
            if (it == JobState.Running && !stopped) {
                stopped = true
                exports.timeLimit()
            }
        }
        val id = exports.enqueue(job("a")).id
        waitFor("stopped") { !exports.isRunning && exports.queue[id]!!.state == JobState.Waiting }
        assertTrue(exports.queue[id]!!.needsForeground)
        assertEquals(null, exports.queue.next(seen = false))
        // Another one does not wait for it.
        val other = exports.enqueue(job("b")).id
        waitFor("the other") { exports.queue[other]!!.state == JobState.Done }
        assertEquals(JobState.Waiting, exports.queue[id]!!.state)
        exports.appVisible = true
        exports.resume()
        exports.settle()
        assertEquals(JobState.Done, exports.queue[id]!!.state)
    }

    @Test
    fun aTimeLimitSaysWhyWorkApartFromTheQueueEnded() {
        val exports = app.exports
        val told = shadowOf(app.getSystemService(NotificationManager::class.java))
        fun ended(by: String, why: String) {
            waitFor("over") { !exports.isRunning }
            assertEquals(by, why, (exports.state.value as? ExportState.Failed)?.text.orEmpty())
            assertEquals(by, why, told.allNotifications.singleOrNull()?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty())
            exports.dismiss()
            app.getSystemService(NotificationManager::class.java).cancelAll()
        }
        val over = "Android ended the time for work in the background. Open ReelSeam and"
        app.contentResolver.openFileDescriptor(host.clip("h264_bf.mp4"), "r")!!.use { VideoSource.open(it) }.use { source ->
            val timeline = Timeline.of(listOf(source.whole()))
            for ((by, stop) in listOf("the user" to { exports.cancel(exports.state.value) }, "Android" to exports::timeLimit)) {
                val isUser = by == "the user"
                val waiting = AtomicInteger()
                val gate = gate(waiting)
                exports.start(ExportJob.Pictures(List(2) { timeline.sourceFrame(it) }, 0, "quick"))
                waitFor("it writes") { waiting.get() == 1 }
                stop()
                gate.countDown()
                ended(by, if (isUser) "" else "Export failed. $over export again.")
                assertTrue(host.media.entries.isEmpty())

                val result = runBlocking {
                    exports.alongside<Unit>("Making", "captions") { progress ->
                        while (progress.onProgress(0.5)) stop()
                        throw CancellationException()
                    }
                }
                assertNull(result)
                ended(by, if (isUser) "" else "Making captions was stopped. $over start it again.")
            }
        }
    }

    @Test
    fun theQueueWaitsWhileThePhoneIsHot() {
        val exports = app.exports
        var wrong: String? = "the phone is hot"
        exports.guard.condition = { wrong }
        val id = exports.enqueue(job("a")).id
        waitFor("paused") { exports.busy.value?.paused == "the phone is hot" }
        assertEquals(JobState.Waiting, exports.queue[id]!!.state)
        assertTrue(host.media.entries.isEmpty())
        wrong = null
        exports.guard.recheck()
        exports.settle()
        assertEquals(JobState.Done, exports.queue[id]!!.state)
    }

    @Test
    fun heatHoldsBackOnlyTheNextJobAndTheUserMayGoOn() {
        val exports = app.exports
        var wrong: String? = null
        exports.guard.condition = { wrong }
        exports.onStep = { if (it == JobState.Running) wrong = "the battery is low" }
        val running = exports.enqueue(job("a")).id
        val next = exports.enqueue(job("b")).id
        waitFor("paused") { exports.busy.value?.paused != null }
        // It would begin again from zero, and a long one never end.
        assertEquals(JobState.Done, exports.queue[running]!!.state)
        assertEquals(JobState.Waiting, exports.queue[next]!!.state)
        assertEquals(listOf("a.mp4"), files(pending = 0))
        exports.guard.overrule()
        exports.settle()
        assertEquals(JobState.Done, exports.queue[next]!!.state)
        assertEquals(listOf("a.mp4", "b.mp4"), files(pending = 0))
    }

    /** A batch has looked at a video and waits for the user, while another job may end. */
    private fun aBatchKeepsItsVideo(anotherJobEnds: Boolean) {
        val exports = app.exports
        // The clean-up at the start gives permissions back, too, so it has to be over.
        exports.enqueue(job("first"))
        exports.settle()
        val video = host.document("batch.mp4", "h264_bf.mp4")
        fun held() = app.contentResolver.persistedUriPermissions.any { it.uri == video && it.isReadPermission }
        val batch = Batch(app)
        batch.change { it.copy(videos = listOf(video)) }
        waitForMain("looked at") { batch.state.value.items?.singleOrNull()?.job != null }
        assertTrue(held())
        if (anotherJobEnds) {
            exports.enqueue(job("other"))
            exports.settle()
        }
        exports.guard.condition = { "the phone is hot" }
        batch.add()
        waitForMain("paused") { exports.busy.value?.paused != null }
        // What the batch had open is closed, and what no job needs is given back.
        repeat(20) { waitForMain("closed") { true }; Thread.sleep(10) }
        assertEquals(JobState.Waiting, exports.queue.jobs.value.last().state)
        assertTrue("the waiting job can read its video after a restart", held())
        exports.remove(exports.queue.jobs.value.last().id)
        assertFalse("given back once no job needs it", held())
        // Else it would go on waiting during the next test.
        exports.guard.recheck()
        waitFor("over") { !exports.isRunning }
    }

    @Test
    fun aBatchKeepsItsVideoWhileAnotherJobEnds() = aBatchKeepsItsVideo(anotherJobEnds = true)

    @Test
    fun aBatchKeepsItsVideo() = aBatchKeepsItsVideo(anotherJobEnds = false)

    @Test
    fun onlyPermissionsThatTheQueueTookAreGivenBack() {
        val grants = app.grants
        fun held() = app.contentResolver.persistedUriPermissions.mapNotNull { it.uri.lastPathSegment }.sorted()
        val editors = host.clip("h264_bf.mp4")
        VideoLoader(app).keepPermission(editors)
        val queued = host.clip("h264_10.mp4")
        val both = host.clip("h264.mpg")
        listOf(editors, queued, both).forEach { assertTrue(grants.take(it)) }
        VideoLoader(app).keepPermission(both)
        grants.release { setOf(queued) }
        assertEquals(3, held().size)
        grants.release { emptySet() }
        assertEquals(listOf("h264.mpg", "h264_bf.mp4"), held())
        assertNull(app.contentResolver.persistedUriPermissions.find { it.uri == queued })
    }
}
