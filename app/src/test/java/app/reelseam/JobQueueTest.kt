// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.app.ApplicationExitInfo
import app.reelseam.engine.ExportMode
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Shared storage that only knows which files are hidden and which are seen. */
class FakeOutputs : Outputs {
    val files = mutableMapOf<String, Outputs.State>()
    var publications = 0

    override fun state(uri: String) = files[uri] ?: Outputs.State.Missing
    override fun publish(uri: String, name: String): String {
        check(files[uri] == Outputs.State.Pending)
        files[uri] = Outputs.State.Visible
        publications++
        return name
    }

    override fun delete(uri: String) {
        files.remove(uri)
    }
}

@RunWith(RobolectricTestRunner::class)
class JobQueueTest {
    @get:Rule val folder = TemporaryFolder()
    private val file by lazy { File(folder.root, "queue.json") }
    private val outputs = FakeOutputs()

    private fun queue() = JobQueue(file)
    private fun job(title: String = "a.mp4") = QueuedJob(title, "{}", ExportMode.Copy)

    /** A queue whose first job had reached [state] when the process ended. */
    private fun died(state: JobState, strikes: Int = 0): Long {
        val queue = queue()
        val id = queue.add(job()).id
        if (state != JobState.Waiting) queue.change(id) { it.copy(state = state, strikes = strikes, output = "out", folder = "Movies", run = Run(1, 1, 1, 1)) }
        outputs.files["out"] = if (state == JobState.Running || state == JobState.Complete) Outputs.State.Pending else Outputs.State.Visible
        return id
    }

    /** As the app does at its next start. */
    private fun recovered(strikes: Boolean = true) = queue().also { it.recover(outputs) { strikes } }

    @Test
    fun jobsAndTheirNumbersSurviveTheProcess() {
        val first = queue().run {
            add(job("a.mp4"))
            add(job("b.mp4").copy(mode = null, track = 1, sound = app.reelseam.engine.SoundContainer.M4a, phoneDecoder = true, note = "n", needsForeground = true))
        }
        assertEquals(listOf("a.mp4", "b.mp4"), queue().jobs.value.map { it.title })
        assertEquals(first, queue()[first.id])
        assertTrue(queue().add(job()).id > first.id)
    }

    @Test
    fun severalJobsAreAddedTogetherOrNotAtAll() {
        val queue = queue()
        val blocked = File(file.path + ".new").apply { mkdir() }
        assertThrows(IOException::class.java) { queue.add(listOf(job("a.mp4"), job("b.mp4"))) }
        assertTrue(queue.jobs.value.isEmpty())
        blocked.delete()
        val ids = queue.add(listOf(job("a.mp4"), job("b.mp4"))).map { it.id }
        assertEquals(2, ids.toSet().size)
        assertEquals(listOf("a.mp4", "b.mp4"), queue().jobs.value.map { it.title })
    }

    @Test
    fun aNumberIsNotGivenTwice() {
        val id = queue().add(job()).id
        queue().change(id) { null }
        assertTrue(queue().add(job()).id > id)
    }

    @Test
    fun anUnfinishedFileIsRemovedAndTheJobRunsAgain() {
        val id = died(JobState.Running)
        val job = recovered()[id]!!
        assertEquals(JobState.Waiting, job.state)
        assertEquals(1, job.strikes)
        assertNull(job.output)
        assertTrue(outputs.files.isEmpty())
    }

    @Test
    fun anEndThatIsNotTheAppsFaultIsNoStrike() {
        val id = died(JobState.Running, strikes = 1)
        val job = recovered(strikes = false)[id]!!
        assertEquals(JobState.Waiting, job.state)
        assertEquals(1, job.strikes)
    }

    @Test
    fun twoStrikesFailTheJobUntilItIsTriedAgain() {
        val id = died(JobState.Running, strikes = 1)
        val queue = recovered()
        assertEquals(JobState.Failed, queue[id]!!.state)
        assertNull(queue.next(true))
        queue.tryAgain(id)
        assertEquals(JobState.Waiting, queue[id]!!.state)
        assertEquals(0, queue[id]!!.strikes)
    }

    @Test
    fun aCompleteFileIsPublishedOnce() {
        val id = died(JobState.Complete)
        assertEquals(JobState.Done, recovered()[id]!!.state)
        assertEquals("a.mp4", queue()[id]!!.saved)
        assertEquals(Outputs.State.Visible, outputs.files["out"])
        recovered()
        assertEquals(1, outputs.publications)
    }

    /** The process ended after the file became visible and before that was written down. */
    @Test
    fun aVisibleFileIsNotPublishedAgain() {
        val id = died(JobState.Complete)
        outputs.files["out"] = Outputs.State.Visible
        assertEquals(JobState.Done, recovered()[id]!!.state)
        assertEquals(0, outputs.publications)
    }

    @Test
    fun aCompleteFileThatIsGoneIsSaidAndCanBeMadeAgain() {
        val id = died(JobState.Complete)
        outputs.files.clear()
        val queue = recovered()
        assertEquals(JobState.ResultMissing, queue[id]!!.state)
        assertTrue(queue[id]!!.state.canTryAgain)
    }

    /** The user may have deleted it since. */
    @Test
    fun aPublishedJobIsDoneWhetherItsFileIsThereOrNot() {
        val id = died(JobState.Published)
        outputs.files.clear()
        assertEquals(JobState.Done, recovered()[id]!!.state)
    }

    /** A death at each of the four steps ends with exactly one visible file, or with the job waiting to make it. */
    @Test
    fun eachStepTellsTheNextOne() {
        val queue = queue()
        val id = queue.add(job()).id
        queue.change(id) { it.copy(state = JobState.Complete, output = "out", folder = "Movies") }
        outputs.files["out"] = Outputs.State.Pending
        val steps = mutableListOf<JobState>()
        queue.finish(id, outputs) { steps += queue()[id]!!.state }
        assertEquals(listOf(JobState.Published, JobState.Done), steps)
    }

    @Test
    fun aFileThatAStoppedJobLeftIsRemoved() {
        val queue = queue()
        val id = queue.add(job()).id
        queue.change(id) { it.copy(output = "out") }
        outputs.files["out"] = Outputs.State.Pending
        recovered()
        assertTrue(outputs.files.isEmpty())
        assertEquals(JobState.Waiting, queue()[id]!!.state)
    }

    @Test
    fun jobsThatWaitDoNotHoldUpTheOthers() {
        val queue = queue()
        val first = queue.add(job())
        val second = queue.add(job())
        val third = queue.add(job())
        queue.change(first.id) { it.copy(state = JobState.NeedsFile) }
        queue.change(second.id) { it.copy(needsForeground = true) }
        assertEquals(third.id, queue.next(seen = false)!!.id)
        assertEquals(second.id, queue.next(seen = true)!!.id)
    }

    @Test
    fun onlySoManyFinishedJobsAreKept() {
        val queue = queue()
        repeat(30) { queue.change(queue.add(job()).id) { it.copy(state = JobState.Done) } }
        queue.add(job())
        assertEquals(21, queue.jobs.value.size)
    }

    @Test
    fun aDamagedFileIsKeptAside() {
        file.writeText("{\"version\":1")
        assertTrue(queue().jobs.value.isEmpty())
        assertTrue(File(file.path + ".damaged").exists())
    }

    @Test
    fun strikesDependOnHowTheProcessEnded() {
        val then = Run(1, boot = 4, updated = 100, startedAt = 0)
        val same = then.copy(pid = 2, startedAt = 5)
        val rebooted = same.copy(boot = 5)
        val updated = same.copy(updated = 200)
        for (exit in listOf(ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_LOW_MEMORY)) {
            assertTrue(isStrike(then, same, exit))
            assertTrue("a crash before a restart still counts", isStrike(then, rebooted, exit))
        }
        for (exit in listOf(ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED, 16)) {
            assertTrue(!isStrike(then, same, exit))
        }
        // Without a clear reason, as on Android 10.
        for (exit in listOf(null, ApplicationExitInfo.REASON_SIGNALED, ApplicationExitInfo.REASON_UNKNOWN, ApplicationExitInfo.REASON_OTHER)) {
            assertTrue(isStrike(then, same, exit))
            assertTrue(!isStrike(then, rebooted, exit))
            assertTrue(!isStrike(then, updated, exit))
        }
    }

    /** The budget of decision 81: what a start has to do for the queue before anything else can happen with it. */
    @Test
    fun recoveryOfAFullQueueIsQuick() {
        val project = "x".repeat(4_000)
        val full = queue()
        repeat(100) { full.add(QueuedJob("$it.mp4", project, ExportMode.Copy)) }
        val start = System.nanoTime()
        queue().recover(FakeOutputs()) { true }
        val ms = (System.nanoTime() - start) / 1_000_000
        println("Recovery of 100 jobs: $ms ms")
        assertTrue("$ms ms", ms < 1_000)
        assertEquals(100, queue().jobs.value.size)
    }
}
