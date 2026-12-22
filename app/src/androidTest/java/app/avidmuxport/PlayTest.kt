// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Plays edits with the phone's own decoders. */
@OptIn(UnstableApi::class)
class PlayTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
    private val shared = mutableListOf<Uri>()
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun start() {
        File(app.filesDir, "session.json").delete()
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun cleanUp() {
        scenario.close()
        File(app.filesDir, "session.json").delete()
        for (uri in shared) app.contentResolver.delete(uri, null, null)
    }

    private fun share(clip: String): Uri {
        val file = File(app.getExternalFilesDir("clips"), clip)
        assertTrue("$file is missing. Run testclips/make.py and testclips/push.sh", file.exists())
        val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, "avidmux_$clip") }
        val uri = app.contentResolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)!!
        shared += uri
        app.contentResolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
        return uri
    }

    private fun <T> model(action: EditorViewModel.() -> T): T {
        var result: Result<T>? = null
        scenario.onActivity { result = runCatching { ViewModelProvider(it)[EditorViewModel::class.java].action() } }
        return result!!.getOrThrow()
    }

    private fun waitFor(what: String, condition: EditorState.() -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!model { state.value.condition() }) {
            assertTrue("Timed out: $what, ${model { state.value.run { "$message at ${draft?.frame}" } }}", System.currentTimeMillis() < end)
            Thread.sleep(20)
        }
    }

    private fun open(vararg clips: String) {
        val uris = clips.map(::share)
        model { open(uris) }
        waitFor("opened") { opening == null && draft != null }
    }

    @Test
    fun anEditPlaysWithSoundAcrossCutsAndFiles() {
        open("h264_bf.mp4", "insert.mp4")
        model { goTo(20); setStart(); goTo(109); setEnd(); deleteMarked(); goTo(0) }
        assertEquals(listOf(20, 60), model { state.value.draft!!.timeline.cuts })
        val seen = mutableSetOf<Int>()
        val started = System.currentTimeMillis()
        model { togglePlay() }
        waitFor("end") { seen += draft!!.frame; !playing }
        val seconds = (System.currentTimeMillis() - started) / 1000.0
        assertEquals("unplayable videos", emptySet<Any>(), model { state.value.unplayable })
        assertFalse("silent", model { state.value.silentPlayback })
        val timeline = model { state.value.draft!!.timeline }
        assertEquals(timeline.lastFrame, model { state.value.draft!!.frame })
        for (i in 0..2) assertTrue("nothing seen of part $i: $seen", seen.count { it in timeline.framesOf(i) } > 5)
        assertTrue("took $seconds s for ${timeline.durationUs / 1e6} s", seconds in timeline.durationUs / 1e6 - 0.3..timeline.durationUs / 1e6 + 3)
        // Counted by the last decoder, for the last part: pictures that reached the screen, and sound.
        val (pictures, sounds) = model { (player as ExoPlayer).run { videoDecoderCounters?.renderedOutputBufferCount to audioDecoderCounters?.renderedOutputBufferCount } }
        println("Played ${seen.size} positions in $seconds s, counters $pictures pictures, $sounds sounds")
        assertTrue("$pictures pictures", (pictures ?: 0) > 30)
        assertTrue("$sounds sounds", (sounds ?: 0) > 30)
    }

    /** Whether or not this phone can play these, they can be edited and exported. */
    @Test
    fun unusualVideosCanBeEditedEvenIfTheyDoNotPlay() {
        for (clip in listOf("mpeg2_closed.mkv", "xvid.avi", "hdr10.mkv")) {
            open(clip)
            model { togglePlay() }
            Thread.sleep(1500)
            println("$clip: plays ${model { state.value.playbackProblem == null }}, at ${model { state.value.draft!!.frame }}")
            model { pause(); goTo(10); setStart(); goTo(19); setEnd(); deleteMarked(); goTo(30) }
            waitFor("still") { pictureFrame?.frame == 40 }
            assertEquals(listOf(0..9, 20..149), model { state.value.draft!!.timeline.segments.map { it.frames } })
            model { saveCurrentFrame(PictureFormat.Png) }
            val end = System.currentTimeMillis() + 10_000
            while (model { exportState.value } !is ExportState.Saved) {
                assertTrue("$clip: ${model { exportState.value }}", System.currentTimeMillis() < end)
                Thread.sleep(20)
            }
            shared += (model { exportState.value } as ExportState.Saved).uri
            model { discardForTest() }
        }
    }

    /** So that opening the next video does not ask. */
    private fun EditorViewModel.discardForTest() {
        reset()
        markAll()
    }
}
