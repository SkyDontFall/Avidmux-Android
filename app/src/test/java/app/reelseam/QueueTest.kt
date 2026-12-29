// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.net.Uri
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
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
    fun heatStopsARunningJobWithoutAStrikeAndTheUserMayGoOn() {
        val exports = app.exports
        var wrong: String? = null
        exports.guard.condition = { wrong }
        exports.onStep = { if (it == JobState.Running) wrong = "the battery is low" }
        val id = exports.enqueue(job("a")).id
        waitFor("paused") { exports.busy.value?.paused != null }
        assertEquals(JobState.Waiting, exports.queue[id]!!.state)
        assertEquals(0, exports.queue[id]!!.strikes)
        assertTrue(host.media.entries.isEmpty())
        exports.guard.overrule()
        exports.settle()
        assertEquals(JobState.Done, exports.queue[id]!!.state)
        assertEquals(listOf("a.mp4"), files(pending = 0))
    }

    @Test
    fun onlyPermissionsThatTheQueueTookAreGivenBack() {
        val grants = Grants(app)
        fun held() = app.contentResolver.persistedUriPermissions.mapNotNull { it.uri.lastPathSegment }.sorted()
        val editors = host.clip("h264_bf.mp4")
        VideoLoader(app).keepPermission(editors)
        val queued = host.clip("h264_10.mp4")
        val both = host.clip("h264.mpg")
        listOf(editors, queued, both).forEach { assertTrue(grants.take(it)) }
        VideoLoader(app).keepPermission(both)
        grants.release(setOf(queued))
        assertEquals(3, held().size)
        grants.release(emptySet())
        assertEquals(listOf("h264.mpg", "h264_bf.mp4"), held())
        assertNull(app.contentResolver.persistedUriPermissions.find { it.uri == queued })
    }
}
