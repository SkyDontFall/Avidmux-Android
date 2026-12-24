// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.content.ContentValues
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.avidmuxport.engine.Channels
import app.avidmuxport.engine.Level
import app.avidmuxport.engine.changed
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    private fun shareSound(clip: String): Uri {
        val file = File(app.getExternalFilesDir("clips"), clip)
        assertTrue("$file is missing. Run testclips/make.py and testclips/push.sh", file.exists())
        val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, "avidmux_$clip") }
        val uri = app.contentResolver.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)!!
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
        model { goTo(20); setStart(); goTo(110); setEnd(); deleteMarked(); goTo(0) }
        assertEquals(listOf(20, 60), model { state.value.draft!!.timeline.cuts })
        val seen = mutableSetOf<Int>()
        val started = System.currentTimeMillis()
        model { togglePlay() }
        waitFor("end") { seen += draft!!.frame; !playing }
        val seconds = (System.currentTimeMillis() - started) / 1000.0
        assertEquals("unplayable videos", emptySet<Any>(), model { state.value.unplayable })
        assertNull("silent", model { state.value.soundProblem })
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

    /** Plays to the end and checks that sound came out and that playing took as long as the edit. */
    private fun playAll(what: String) {
        model { goTo(0) }
        val started = System.currentTimeMillis()
        model { togglePlay() }
        waitFor("$what: end") { !playing }
        val seconds = (System.currentTimeMillis() - started) / 1000.0
        val length = model { state.value.draft!!.timeline.durationUs } / 1e6
        assertNull(what, model { state.value.soundProblem })
        assertEquals(what, emptySet<Any>(), model { state.value.unplayable })
        val sounds = model { (player as ExoPlayer).audioDecoderCounters?.run { ensureUpdated(); renderedOutputBufferCount } } ?: 0
        println("$what: took $seconds s for $length s, $sounds sounds")
        assertTrue("$what: $sounds sounds", sounds > 10)
        assertTrue("$what: took $seconds s for $length s", seconds in length - 0.3..length + 3)
    }

    /** The engine decodes the sound, so it plays even if the phone has no decoder for it. AC3 often has none. */
    @Test
    fun everyKindOfSoundPlays() {
        open("surround.mkv")
        playAll("AC3 5.1")
        model { changeSound { it.changed(0) { t -> t.copy(channels = Channels.Mix(2)) } } }
        playAll("AC3 as stereo")
    }

    @Test
    fun changedAndAddedSoundPlays() {
        open("h264_bf.mp4")
        model { goTo(20); setStart(); goTo(110); setEnd(); deleteMarked() }
        model { changeSound { it.changed(0) { t -> t.copy(shiftMs = 400, level = Level.Gain(-12.0), rate = 44100) } } }
        playAll("shifted and quieter")
        val file = shareSound("beep.mp3")
        model { addSounds(listOf(file)) }
        waitFor("added") { opening == null && soundTracks.size == 2 }
        model { hear(1) }
        playAll("added file")
    }

    /** All of such a short sound fits into the player's buffer before it starts. Android itself tells whether its sound output ran. */
    @Test
    fun veryShortSoundStartsEveryTime() {
        open("h264_bf.mp4")
        val audio = app.getSystemService(AudioManager::class.java)
        val heard = AtomicBoolean()
        val listener = object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) {
                if (configs.isNotEmpty()) heard.set(true)
            }
        }
        audio.registerAudioPlaybackCallback(listener, Handler(Looper.getMainLooper()))
        try {
            fun silent(what: String, from: Int): String? {
                val times = (1..20).filter {
                    model { goTo(from) }
                    waitFor("$what: quiet") { audio.activePlaybackConfigurations.isEmpty() }
                    heard.set(false)
                    model { togglePlay() }
                    waitFor("$what: end") { !playing }
                    Thread.sleep(300)
                    !heard.get()
                }
                println("$what: no sound at ${times.size} of 20 plays: $times")
                return if (times.isEmpty()) null else "$what: ${times.size} of 20"
            }
            val nearTheEnd = silent("the last 4 frames of 150", 146)
            model { goTo(25); setStart(); goTo(29); setEnd(); keepMarked() }
            assertEquals(4, model { state.value.draft!!.timeline.frameCount })
            assertEquals("no sound", emptyList<String>(), listOfNotNull(nearTheEnd, silent("4 frames", 0)))
        } finally {
            audio.unregisterAudioPlaybackCallback(listener)
        }
    }

    /** Whether or not this phone can play these, they can be edited and exported. */
    @Test
    fun unusualVideosCanBeEditedEvenIfTheyDoNotPlay() {
        for (clip in listOf("mpeg2_closed.mkv", "xvid.avi", "hdr10.mkv")) {
            open(clip)
            model { togglePlay() }
            Thread.sleep(1500)
            println("$clip: plays ${model { state.value.playbackProblem == null }}, at ${model { state.value.draft!!.frame }}")
            model { pause(); goTo(10); setStart(); goTo(20); setEnd(); deleteMarked(); goTo(30) }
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
