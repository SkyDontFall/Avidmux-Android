// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.ContentValues
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import app.avidmuxport.engine.Container
import app.avidmuxport.engine.Edit
import app.avidmuxport.engine.VideoSource
import java.io.File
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
        val videos = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        return app.contentResolver.query(videos, arrayOf(MediaStore.MediaColumns._ID), pending, null)!!.use { it.count }
    }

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
            assertEquals(1, pendingFiles())
            ExportManager(app, app.log)
            waitFor("leftover removed") { pendingFiles() == 0 }
            app.contentResolver.openFileDescriptor(saved.single(), "r")!!.close()
        }
    }
}
