// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import app.avidmuxport.engine.Container
import app.avidmuxport.engine.Edit
import app.avidmuxport.engine.Encoding
import app.avidmuxport.engine.ExportMode
import app.avidmuxport.engine.Exporter
import app.avidmuxport.engine.SoundCodec
import app.avidmuxport.engine.SoundFrom
import app.avidmuxport.engine.SoundSource
import app.avidmuxport.engine.SoundTrack
import app.avidmuxport.engine.Timeline
import app.avidmuxport.engine.VideoSettings
import app.avidmuxport.engine.VideoSource
import app.avidmuxport.engine.whole
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.math.abs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exports through the service into the phone's shared storage. Deletes what it saves. */
class ExportTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
    private val exports = app.exports
    private val saved = mutableListOf<Uri>()

    private fun open(name: String): VideoSource {
        val file = File(app.getExternalFilesDir("clips"), name)
        assertTrue("$file is missing. Run testclips/make.py and testclips/push.sh", file.exists())
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { VideoSource.open(it) }
    }

    private fun run(work: ExportJob, meanwhile: suspend () -> Unit = {}): ExportState = runBlocking {
        withTimeout(60_000) {
            exports.start(work)
            meanwhile()
            exports.state.first { it !is ExportState.Running }.also { if (it is ExportState.Saved) saved += it.uri }
        }
    }

    @Suppress("DEPRECATION") // still reports the app's own services
    private fun inForeground() = app.getSystemService(ActivityManager::class.java)
        .getRunningServices(10).any { it.service.className == ExportService::class.java.name && it.foreground }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 5000
        while (!condition()) {
            assertTrue("Timed out: $what", System.currentTimeMillis() < end)
            Thread.sleep(20)
        }
    }

    private fun pendingFiles(): Int {
        val pending = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_ONLY) }
        return listOf(
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
        ).sumOf { files -> app.contentResolver.query(files, arrayOf(MediaStore.MediaColumns._ID), pending, null)!!.use { it.count } }
    }

    private fun finishedFiles(): Int = app.contentResolver.query(
        MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), arrayOf(MediaStore.MediaColumns._ID), null, null,
    )!!.use { it.count }

    @After
    fun cleanUp() {
        saved.forEach { app.contentResolver.delete(it, null, null) }
        exports.dismiss()
    }

    @Test
    fun exportRunsInTheForegroundServiceAndIsSaved() {
        open("size_3840x2160.mp4").use { source ->
            val work = ExportJob.Video(Edit.exactTrim(source, 0..source.index.lastFrame), Container.Mp4, "avidmux_test")
            val result = run(work) { waitFor("service in the foreground", ::inForeground) }
            assertTrue("$result", result is ExportState.Saved)
            app.contentResolver.openFileDescriptor((result as ExportState.Saved).uri, "r")!!.use { file ->
                VideoSource.open(file).use { assertEquals(source.index.count, it.index.count) }
            }
            waitFor("service stopped") { !inForeground() }
        }
    }

    /** With the phone's encoder. What the screen compares is the same frame of both, and nearly the same picture. */
    @Test
    fun aFileOfAChosenSizeCanBeComparedWithItsOriginal() {
        open("size_3840x2160.mp4").use { source ->
            val video = VideoSettings(fileSize = 3_000_000, side = 1080)
            val work = ExportJob.Video(Edit.exactTrim(source, 5..source.index.lastFrame).copy(video = video), Container.Mp4, "avidmux_test")
            val result = run(work) as ExportState.Saved
            assertEquals(work, result.encoded)
            app.contentResolver.openFileDescriptor(result.uri, "r")!!.use { file ->
                assertTrue("${file.statSize}", file.statSize in 1_500_000..3_000_000)
                val stills = Stills()
                VideoSource.open(file).use { new ->
                    val comparison = Comparison(Timeline.of(work.edit.segments), source, work.edit.look, new)
                    fun frame(n: Int) = runBlocking { comparison.frame(n, stills, false) { true } }
                    val all = listOf(0, new.index.lastFrame).map(::frame)
                    for (f in all) assertTrue("frame ${f.number}: ${apart(f.original, f.new)}", apart(f.original, f.new) < 6)
                    assertTrue("another frame looks different", apart(all[0].original, all[1].new) > 6)
                    runBlocking { suspendCoroutine { done -> stills.close { done.resume(Unit) } } }
                }
            }
        }
    }

    /** By how much the green of two pictures differs, 0 to 255 on average, wherever they have the same place in the picture. */
    private fun apart(a: Bitmap, b: Bitmap): Double {
        val places = (1..99).flatMap { y -> (1..99).map { x -> x to y } }
        return places.sumOf { (x, y) ->
            fun green(p: Bitmap) = Color.green(p.getPixel(p.width * x / 100, p.height * y / 100))
            abs(green(a) - green(b))
        } / places.size.toDouble()
    }

    @Test
    fun cancelLeavesNothingBehind() {
        open("size_3840x2160.mp4").use { source ->
            val work = ExportJob.Video(Edit.exactTrim(source, 0..source.index.lastFrame), Container.Mp4, "avidmux_test")
            val result = run(work) {
                exports.state.first { it is ExportState.Running && it.progress > 0.1f }
                exports.cancel()
            }
            assertEquals(ExportState.Idle, result)
            assertEquals(0, pendingFiles())
            waitFor("notification gone") {
                app.getSystemService(NotificationManager::class.java).activeNotifications.isEmpty()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun serviceRuns() = app.getSystemService(ActivityManager::class.java)
        .getRunningServices(10).any { it.service.className == ExportService::class.java.name }

    @Test
    fun cancelFromTheNotification() {
        // The user is asked for this on the screen, at the first export.
        if (Build.VERSION.SDK_INT >= 33) InstrumentationRegistry.getInstrumentation().uiAutomation
            .grantRuntimePermission(app.packageName, Manifest.permission.POST_NOTIFICATIONS)
        val notifications = app.getSystemService(NotificationManager::class.java)
        open("size_3840x2160.mp4").use { source ->
            val work = ExportJob.Video(Edit.exactTrim(source, 0..source.index.lastFrame), Container.Mp4, "avidmux_test")
            lateinit var cancel: PendingIntent
            val result = run(work) {
                waitFor("notification") { notifications.activeNotifications.any { !it.notification.actions.isNullOrEmpty() } }
                cancel = notifications.activeNotifications.first { !it.notification.actions.isNullOrEmpty() }.notification.actions.single().actionIntent
                cancel.send()
            }
            assertEquals(ExportState.Idle, result)
            assertEquals(0, pendingFiles())
            waitFor("service stopped") { !serviceRuns() }
            // A tap that comes too late must not leave the service running either.
            cancel.send()
            Thread.sleep(500)
            waitFor("service stopped again") { !serviceRuns() }
        }
    }

    /** The step that moves the MP4 index to the front comes last, when the file is almost complete. */
    @Test
    fun cancelWhileTheIndexMovesLeavesNothingBehind() {
        val before = finishedFiles()
        open("size_3840x2160.mp4").use { source ->
            // About 200 MB, as a phone moves a small file too fast to be cancelled.
            val edit = Edit(source, List(30) { source.whole() }, ExportMode.Copy)
            val result = run(ExportJob.Video(edit, Container.Mp4, "avidmux_test")) {
                exports.state.first { it !is ExportState.Running || it.progress > 0.6f }
                exports.cancel()
            }
            assertEquals(ExportState.Idle, result)
            assertEquals(0, pendingFiles())
            assertEquals(before, finishedFiles())
        }
    }

    private fun soundJob(source: VideoSource, times: Int, encoding: Encoding?): ExportJob.Audio {
        val edit = Edit(source, List(times) { source.whole() }, ExportMode.Copy, tracks = listOf(SoundTrack(SoundFrom.Videos(0), encoding = encoding)))
        return ExportJob.Audio(edit, 0, Exporter.planSoundFile(edit, 0).second, "avidmux_test")
    }

    /** Copied and converted, every kind of file is accepted by Android's list of music. */
    @Test
    fun onlyTheSoundIsSaved() {
        open("h264_bf.mp4").use { source ->
            for (codec in listOf(null) + SoundCodec.entries) {
                val result = run(soundJob(source, 1, codec?.let { Encoding(it) }))
                assertTrue("$codec: $result", result is ExportState.Saved && result.place.startsWith("Music/AvidmuxPort/"))
                app.contentResolver.openFileDescriptor((result as ExportState.Saved).uri, "r")!!.use { file ->
                    SoundSource.open(file).use { assertEquals("$codec", 6.0, it.durationUs / 1e6, 0.06) }
                }
            }
        }
    }

    @Test
    fun cancellingASoundLeavesNothingBehind() {
        open("h264_bf.mp4").use { source ->
            val result = run(soundJob(source, 300, Encoding(SoundCodec.Opus))) {
                exports.state.first { it !is ExportState.Running || it.progress > 0.1f }
                exports.cancel()
            }
            assertEquals(ExportState.Idle, result)
            assertEquals(0, pendingFiles())
        }
    }

    /** Android numbers files of the same name, but gives up after some. */
    @Test
    fun theSameVideoCanBeExportedManyTimes() {
        open("h264_bf.mp4").use { source ->
            repeat(40) { n ->
                val result = run(ExportJob.Video(Edit.losslessTrim(source, 0..10)!!, Container.Mp4, "avidmux_test"))
                assertTrue("export ${n + 1}: $result", result is ExportState.Saved)
            }
            assertEquals("every one is a file of its own", 40, saved.distinct().size)
        }
    }

    /** Says so before writing anything, for a copy and for re-encoding. */
    @Test
    fun aFullPhoneIsNoticedBeforehand() {
        val clip = File(app.getExternalFilesDir("clips"), "size_3840x2160.mp4")
        open("size_3840x2160.mp4").use { source ->
            val times = (app.getExternalFilesDir(null)!!.usableSpace / clip.length() * 11 / 10).toInt()
            for (mode in ExportMode.entries) {
                val result = run(ExportJob.Video(Edit(source, List(times) { source.whole() }, mode), Container.Mp4, "avidmux_test"))
                assertTrue("$mode: $result", result is ExportState.Failed && "There is not enough free space" in result.message)
                assertEquals(0, pendingFiles())
            }
        }
    }

    @Test
    fun veryShortExportsDoNotUpsetTheService() {
        open("h264_bf.mp4").use { source ->
            repeat(3) {
                val result = run(ExportJob.Video(Edit.losslessTrim(source, 0..10)!!, Container.Mp4, "avidmux_test"))
                assertTrue("$result", result is ExportState.Saved)
            }
            waitFor("service stopped") { !inForeground() }
        }
    }

    /** What a new start of the app does after Android killed it: removes leftovers, never finished files. */
    @Test
    fun startingAgainRemovesOnlyUnfinishedFiles() {
        open("h264_bf.mp4").use { source ->
            run(ExportJob.Video(Edit.losslessTrim(source, 0..10)!!, Container.Mp4, "avidmux_test"))
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "avidmux_leftover.mp4")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            app.contentResolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, "avidmux_leftover.mp3")
            app.contentResolver.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            assertEquals(2, pendingFiles())
            ExportManager(app, app.log)
            waitFor("leftover removed") { pendingFiles() == 0 }
            app.contentResolver.openFileDescriptor(saved.single(), "r")!!.close()
        }
    }
}
