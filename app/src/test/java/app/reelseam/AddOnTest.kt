// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.os.Looper
import app.reelseam.addon.AddOn
import app.reelseam.addon.AddOnException
import app.reelseam.addon.AddOnJob
import app.reelseam.engine.EngineException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBinder

/** The protocol between the app and its add-ons, with the real code of both sides. Whatever an add-on does, the app gets an answer. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [HostParcelFileDescriptor::class, HostPackageManager::class])
class AddOnTest {
    @get:Rule val host = HostEngine()
    private val app get() = RuntimeEnvironment.getApplication()

    @Before
    fun connectsAtOnce() = shadowOf(app).setBindServiceCallsOnServiceConnectedDirectly(true)

    private fun found() = findAddOn(app, AddOn.CAPTIONS)
    private val data = ByteArray(1_000_000) { (it * 7).toByte() }

    /** Sends [data] and returns the result and what came back. */
    private suspend fun send(write: (OutputStream) -> Unit = { it.write(data) }, progress: (Float) -> Unit = {}, patience: Patience = Patience()): Pair<JSONObject, ByteArray> {
        var back = ByteArray(0)
        val result = runAddOn(app, found() as FoundAddOn.Ready, JSONObject().put("word", "hello"), write, { back = it.readBytes() }, progress, patience)
        return result to back
    }

    private fun problem(write: (OutputStream) -> Unit = { it.write(data) }, patience: Patience = Patience()): AddOnException = runBlocking(Dispatchers.Default) {
        withTimeout(20_000) {
            try {
                fail("it gave ${send(write, patience = patience).first}")
                throw AssertionError()
            } catch (e: AddOnException) {
                e
            }
        }.also { assertEquals("the add-on is let go", 0, shadowOf(app).boundServiceConnections.size) }
    }

    private fun echo(request: JSONObject, input: InputStream, output: OutputStream, job: AddOnJob): JSONObject {
        job.progress(0.25f)
        input.copyTo(output)
        job.progress(1f)
        return JSONObject().put("word", request.getString("word")).put("protocol", request.getInt(AddOn.VERSION))
    }

    @Test
    fun aJobIsDone() {
        assertEquals(FoundAddOn.None, found())
        HostAddOn.install(does = ::echo)
        assertEquals(listOf("de", "en", "ja"), (found() as FoundAddOn.Ready).languages)
        val steps = mutableListOf<Float>()
        // Twice, as the first must leave nothing behind.
        repeat(2) {
            val (result, back) = runBlocking(Dispatchers.Default) { withTimeout(20_000) { send(progress = { steps += it }) } }
            assertEquals("hello", result.getString("word"))
            assertEquals(AddOn.PROTOCOL, result.getInt("protocol"))
            assertArrayEquals("much more than fits into the pipe", data, back)
        }
        assertEquals(listOf(0.25f, 1f, 0.25f, 1f), steps)
    }

    @Test
    fun onlyAnAddOnThatFitsIsUsed() {
        fun why() = (found() as FoundAddOn.Unusable).why
        HostAddOn.install(uid = HostAddOn.STRANGER)
        assertTrue(why(), "not made for this copy" in why())
        HostAddOn.install(permission = "some.other.PERMISSION")
        assertTrue(why(), "not made for this copy" in why())
        HostAddOn.install(oldest = AddOn.PROTOCOL + 1, newest = AddOn.PROTOCOL + 3)
        assertTrue(why(), "Update ReelSeam" in why())
        HostAddOn.install(oldest = 0, newest = AddOn.OLDEST_PROTOCOL - 1)
        assertTrue(why(), "Update the add-on" in why())
        HostAddOn.install(newest = AddOn.PROTOCOL + 3)
        assertEquals("the newest that both know", AddOn.PROTOCOL, (found() as FoundAddOn.Ready).protocol)
    }

    @Test
    fun aVersionThatTheAddOnDoesNotKnowIsRefused() {
        HostAddOn.install(does = ::echo)
        val wrong = (found() as FoundAddOn.Ready).copy(protocol = AddOn.PROTOCOL + 1)
        val e = runBlocking(Dispatchers.Default) {
            runCatching { withTimeout(20_000) { runAddOn(app, wrong, JSONObject(), { it.write(data) }, { it.readBytes() }, {}) } }.exceptionOrNull() as AddOnException
        }
        assertEquals(AddOn.Problem.Protocol, e.problem)
    }

    @Test
    fun strangersAreRefused() {
        HostAddOn.install(does = ::echo)
        ShadowBinder.setCallingUid(HostAddOn.STRANGER)
        try {
            assertEquals(AddOn.Problem.Denied, problem().problem)
        } finally {
            ShadowBinder.reset()
        }
    }

    @Test
    fun theAddOnSaysWhatWentWrong() {
        HostAddOn.install { _, _, _, _ -> throw AddOnException(AddOn.Problem.Request, "The sound ended too early.") }
        problem().run {
            assertEquals(AddOn.Problem.Request, problem)
            assertEquals("The sound ended too early.", message)
        }
        HostAddOn.install { _, _, _, _ -> throw OutOfMemoryError() }
        assertEquals(AddOn.Problem.Memory, problem().problem)
        HostAddOn.install { _, _, _, _ -> error("a bug") }
        assertTrue("a bug" in problem().message!!)
    }

    @Test
    fun theAddOnDiesInTheMiddle() {
        HostAddOn.install { _, input, _, _ ->
            input.read()
            HostAddOn.dies()
            Thread.sleep(300)
            JSONObject()
        }
        assertTrue("stopped in the middle" in problem().message!!)
        // Then it can be used again.
        HostAddOn.install(does = ::echo)
        assertEquals("hello", runBlocking(Dispatchers.Default) { send().first.getString("word") })
    }

    @Test
    fun theAddOnHangs() {
        val end = CountDownLatch(1)
        HostAddOn.install { _, _, _, _ -> end.await(); JSONObject() }
        try {
            assertTrue("does not answer" in problem(patience = Patience(workMs = 300)).message!!)
        } finally {
            end.countDown()
        }
    }

    @Test
    fun theAddOnDoesNotStart() {
        HostAddOn.install(answers = false)
        assertTrue("start the add-on" in problem().message!!)
    }

    @Test
    fun itWorksForOneAtATime() {
        val end = CountDownLatch(1)
        val begun = CountDownLatch(1)
        HostAddOn.install { _, _, _, _ -> begun.countDown(); end.await(); JSONObject() }
        runBlocking(Dispatchers.Default) {
            val first = async { send({}) }
            assertTrue(begun.await(10, TimeUnit.SECONDS))
            val second = runCatching { withTimeout(20_000) { send({}) } }.exceptionOrNull()
            assertEquals(AddOn.Problem.Busy, (second as AddOnException).problem)
            end.countDown()
            withTimeout(20_000) { first.await() }
        }
    }

    @Test
    fun cancellingEndsBothSides() {
        val begun = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val ended = CountDownLatch(1)
        HostAddOn.install { _, input, _, job ->
            job.onCancel { cancelled.countDown() }
            begun.countDown()
            try {
                // Waits for sound that does not come.
                while (input.read() >= 0) Unit
                throw IOException("ended")
            } finally {
                ended.countDown()
            }
        }
        runBlocking(Dispatchers.Default) {
            val release = CountDownLatch(1)
            val job = async { send({ it.write(1); release.await(5, TimeUnit.SECONDS) }) }
            assertTrue(begun.await(10, TimeUnit.SECONDS))
            launchRelease(release)
            withTimeout(10_000) { job.cancelAndJoin() }
            assertTrue(cancelled.await(5, TimeUnit.SECONDS) && ended.await(5, TimeUnit.SECONDS))
        }
        assertEquals(0, shadowOf(app).boundServiceConnections.size)
    }

    private fun kotlinx.coroutines.CoroutineScope.launchRelease(latch: CountDownLatch) = async { Thread.sleep(200); latch.countDown() }

    @Test
    fun theVideoCannotBeRead() {
        HostAddOn.install(does = ::echo)
        val e = runBlocking(Dispatchers.Default) {
            runCatching { withTimeout(20_000) { send({ throw EngineException("The file is gone.") }) } }.exceptionOrNull()
        }
        assertEquals("The file is gone.", e?.message)
        shadowOf(Looper.getMainLooper()).idle()
    }
}
