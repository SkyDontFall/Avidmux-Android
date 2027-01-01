// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import app.reelseam.engine.EffectFile
import app.reelseam.engine.LayerContent
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectTest : ScreenTest() {
    private fun exported(): Long {
        model.export(app.reelseam.engine.Edit(state.main!!.source, draft.exportSegments, app.reelseam.engine.ExportMode.Reencode, tracks = draft.sound,
            output = draft.output(state.main!!.source), layers = draft.exportLayers), app.reelseam.engine.Container.Mp4)
        waitFor("exported") { model.exportState.value.let { it !is ExportState.Running && it != ExportState.Idle } }
        val result = model.exportState.value
        assertTrue("$result", result is ExportState.Saved)
        model.dismissExport()
        return screen.activity.contentResolver.openFileDescriptor((result as ExportState.Saved).uri, "r")!!.use { it.statSize }
    }

    @Test
    fun aCollectedProjectOpensWithoutTheOldFilesAndExportsTheSame() {
        val videos = listOf(host.document("first.mp4", "h264_bf.mp4"), host.document("second.mp4", "h264_bf.mp4"))
        val sound = host.document("claps.wav", "golden/claps_early.wav")
        open(*videos.toTypedArray())
        model.addSounds(listOf(sound))
        waitFor("sound added") { state.opening == null && state.sounds.size == 1 }
        val logo = File(screen.activity.cacheDir, "logo.png")
        logo.outputStream().use { out ->
            Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        model.addImageLayer(Uri.fromFile(logo))
        waitFor("picture added") { draft.layers.isNotEmpty() }
        val before = draft
        val tracks = state.soundTracks.size
        val size = exported()

        val folder = File(host.documents, "collected").apply { mkdirs() }
        model.collect(host.folders.tree("collected"))
        waitFor("collected") { state.done != null || state.message != null }
        assertEquals(null, state.message)
        assertEquals("first.reelseam first.mp4 second.mp4 claps.wav".split(' ').size + 1, folder.list()!!.size)

        // As after the app's data is cleared, with the originals gone too.
        listOf("first.mp4", "second.mp4", "claps.wav").forEach { File(host.documents, it).delete() }
        val picture = (before.layers[0].layers[0].content as LayerContent.Image).file
        assertTrue(picture.file.delete())
        host.folders.broken = picture.name
        model.open(listOf(host.folders.tree("collected")))
        if (state.received.isNotEmpty()) model.answerReceived(EditorViewModel.Received.Replace)
        waitFor("refused") { state.opening == null && state.message != null }
        assertEquals("nothing half-finished stays", emptyList<String>(), EffectFile.folder.list()!!.filter { it.startsWith(picture.name) })
        model.dismissMessage()
        host.folders.broken = null
        model.open(listOf(host.folders.tree("collected")))
        if (state.received.isNotEmpty()) model.answerReceived(EditorViewModel.Received.Replace)
        waitFor("opened") { state.opening == null && state.projectFile != null }

        assertEquals(null, state.missing)
        assertEquals(before.timeline.segments.map { it.frames }, draft.timeline.segments.map { it.frames })
        assertEquals(tracks, state.soundTracks.size)
        assertEquals(before.layers, draft.layers)
        assertTrue(picture.file.exists())
        assertTrue("files are not only for now", (state.videos.values + state.sounds.values).filter { it.uri.authority == "folders" }.none { it.temporary })
        assertEquals(size, exported())
    }

    @Test
    fun aFolderHoldsOneCollection() {
        open("h264_bf.mp4")
        val folder = File(host.documents, "twice").apply { mkdirs() }
        // As a collection leaves it that was ended in the middle.
        val old = File(folder, "Old.reelseam").apply { writeText("") }
        model.collect(host.folders.tree("twice"))
        waitFor("refused") { state.opening == null && state.message != null }
        assertTrue(state.message!!, "Old.reelseam" in state.message!! && "delete that file" in state.message!!)
        assertEquals(listOf("Old.reelseam"), folder.list()!!.toList())
        assertTrue("Old.reelseam" !in (screen.activity.application as App).log.text())

        model.dismissMessage()
        old.delete()
        model.collect(host.folders.tree("twice"))
        waitFor("collected") { state.done != null || state.message != null }
        assertEquals(null, state.message)
    }

    @Test
    fun aFolderWithSeveralProjectsSaysSo() {
        val folder = File(host.documents, "several").apply { mkdirs() }
        for (name in listOf("Trip.reelseam", "Trip (1).reelseam")) File(folder, name).writeText("{}")
        model.open(listOf(host.folders.tree("several")))
        waitFor("refused") { state.opening == null && state.message != null }
        assertTrue(state.message!!, "2 projects" in state.message!! && "“Trip (1).reelseam”, “Trip.reelseam”" in state.message!!)
        assertTrue("Trip" !in (screen.activity.application as App).log.text())
        assertEquals(null, state.draft)
    }

    @Test
    fun withoutRoomNothingIsLeftBehind() {
        open("h264_bf.mp4")
        File(screen.activity.filesDir, "free_bytes").writeText("1000")
        val folder = File(host.documents, "full").apply { mkdirs() }
        model.collect(host.folders.tree("full"))
        waitFor("refused") { state.message != null }
        assertTrue(state.message!!, "not enough room" in state.message!!)
        assertEquals(0, folder.list()!!.size)
    }
}
