// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Videos that other apps hand over with "Open with" and Share. */
class ReceiveTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as App
    private lateinit var video: Uri
    private lateinit var activity: MainActivity

    @Before
    fun shareAClip() {
        val clip = File(app.getExternalFilesDir("clips"), "h264_bf.mp4")
        assertTrue("$clip is missing. Run testclips/make.py and testclips/push.sh", clip.exists())
        File(app.filesDir, "session.json").delete() // else the app asks about it first
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "avidmux_shared.mp4")
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
        }
        video = app.contentResolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)!!
        app.contentResolver.openOutputStream(video)!!.use { out -> clip.inputStream().use { it.copyTo(out) } }
    }

    @After
    fun cleanUp() {
        app.contentResolver.delete(video, null, null)
        if (::activity.isInitialized) instrumentation.runOnMainSync { activity.finishAndRemoveTask() }
    }

    private fun send(intent: Intent): EditorViewModel {
        intent.setClass(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (::activity.isInitialized) {
            app.startActivity(intent)
            instrumentation.waitForIdleSync()
        } else {
            activity = instrumentation.startActivitySync(intent) as MainActivity
        }
        return ViewModelProvider(activity)[EditorViewModel::class.java]
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!condition()) {
            assertTrue("Timed out: $what", System.currentTimeMillis() < end)
            Thread.sleep(20)
        }
    }

    @Test
    fun openWith() {
        val model = send(Intent(Intent.ACTION_VIEW).setDataAndType(video, "video/mp4"))
        waitFor("video opened") { model.state.value.main?.uri == video }
        assertEquals(150, model.state.value.draft!!.timeline.frameCount)
    }

    @Test
    fun aNewVideoDoesNotReplaceAnEditWithoutAsking() {
        val model = send(Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, video))
        waitFor("video opened") { model.state.value.draft != null }
        val opened = model.state.value.main
        instrumentation.runOnMainSync { model.goTo(20); model.setStart() }
        send(Intent(Intent.ACTION_VIEW).setDataAndType(video, "video/mp4"))
        waitFor("question shown") { model.state.value.received == listOf(video) }
        instrumentation.runOnMainSync { model.answerReceived(EditorViewModel.Received.Ignore) }
        assertEquals(20..149, model.state.value.draft!!.markers.frames)
        assertTrue(opened === model.state.value.main)
    }

    @Test
    fun severalVideosAreJoined() {
        val both = arrayListOf(video, video)
        val model = send(Intent(Intent.ACTION_SEND_MULTIPLE).setType("video/*").putParcelableArrayListExtra(Intent.EXTRA_STREAM, both))
        waitFor("videos opened") { model.state.value.draft != null }
        assertEquals(listOf(150), model.state.value.draft!!.timeline.cuts)
        assertEquals("the same file is opened once", 1, model.state.value.videos.size)
    }
}
