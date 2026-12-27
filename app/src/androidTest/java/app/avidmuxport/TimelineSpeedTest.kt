// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.content.ContentValues
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.OptIn
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Opening, stepping and playing while the small pictures and the waveform are made, against the same without them. The
 * argument "clip" names another file in the folder of the clips, such as a long one.
 */
@OptIn(UnstableApi::class)
class TimelineSpeedTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
    private val clip = InstrumentationRegistry.getArguments().getString("clip") ?: "size_3840x2160.mp4"
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var uri: Uri
    private lateinit var before: Settings

    @Before
    fun start() {
        before = app.settings.settings.value
        File(app.filesDir, "session.json").delete()
        val file = File(app.getExternalFilesDir("clips"), clip)
        assertTrue("$file is missing. Run testclips/make.py and testclips/push.sh", file.exists())
        val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, "avidmux_$clip") }
        uri = app.contentResolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)!!
        app.contentResolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun cleanUp() {
        scenario.close()
        File(app.filesDir, "session.json").delete()
        app.contentResolver.delete(uri, null, null)
        app.settings.change { before }
    }

    private fun <T> model(action: EditorViewModel.() -> T): T {
        var result: Result<T>? = null
        scenario.onActivity { result = runCatching { ViewModelProvider(it)[EditorViewModel::class.java].action() } }
        return result!!.getOrThrow()
    }

    /** How long it takes until this is so, in milliseconds. */
    private fun time(what: String, condition: EditorViewModel.() -> Boolean): Long {
        val start = SystemClock.elapsedRealtime()
        while (!model(condition)) {
            assertTrue("Timed out: $what", SystemClock.elapsedRealtime() < start + 30_000)
            Thread.sleep(2)
        }
        return SystemClock.elapsedRealtime() - start
    }

    private class Times(val open: Long, val step: Double, val jump: Double, val dropped: Double, val played: Double, val made: Int)

    private fun List<Long>.middle() = sorted().let { (it[it.lastIndex / 2] + it[it.size / 2]) / 2.0 }

    private fun measure(art: Boolean): Times {
        // A new start, as much is kept in memory.
        scenario.close()
        File(app.filesDir, "session.json").delete()
        File(app.cacheDir, "timeline").listFiles().orEmpty().forEach { it.delete() }
        app.settings.change { it.copy(smallPictures = art, waveform = art) }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        model { open(listOf(uri)) }
        val open = time("opened") { state.value.run { opening == null && picture != null && draft?.frame == 0 } }
        fun show(frame: Int): Long {
            model { goTo(frame) }
            return time("frame $frame") { state.value.pictureFrame?.frame == frame }
        }
        val last = model { state.value.draft!!.timeline.lastFrame }
        val steps = (1..minOf(50, last)).map(::show)
        val jumps = (1..12).map { show(it * 7919 % last) }
        model { goTo(0); togglePlay() }
        Thread.sleep(3_000)
        val counts = model { (player as ExoPlayer).videoDecoderCounters!!.run { renderedOutputBufferCount to droppedBufferCount } }
        val at = model { state.value.draft!!.run { timeline.startUs(frame) } } / 1e6
        model { pause() }
        time("still") { state.value.pictureFrame?.frame == state.value.draft?.frame }
        val made = File(app.cacheDir, "timeline").listFiles().orEmpty().size
        return Times(open, steps.middle(), jumps.middle(), 100.0 * counts.second / (counts.first + counts.second).coerceAtLeast(1), at, made)
    }

    @Test
    fun nothingGetsSlower() {
        measure(false)
        val runs = listOf(false, true, false, true).map { it to measure(it) }
        for ((art, t) in runs) Log.i("TimelineSpeed", "art $art: open ${t.open} ms, step ${t.step} ms, jump ${t.jump} ms, dropped ${"%.1f".format(t.dropped)} %, at ${t.played} s after 3 s, ${t.made} files")
        val (with, without) = runs.partition { it.first }.let { (a, b) -> a.map { it.second } to b.map { it.second } }
        assertTrue("nothing was made", with.all { it.made > 0 } && without.all { it.made == 0 })
        for ((what, value) in listOf<Pair<String, (Times) -> Double>>("open" to { it.open.toDouble() }, "step" to { it.step }, "jump" to { it.jump })) {
            val (a, b) = with.minOf(value) to without.minOf(value)
            assertTrue("$what takes $a ms with and $b ms without", a <= b * 1.25 + 10)
        }
        assertTrue("dropped pictures", with.minOf { it.dropped } <= without.minOf { it.dropped } + 2)
    }
}
