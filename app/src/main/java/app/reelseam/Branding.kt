// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.reelseam.engine.Draft
import app.reelseam.engine.EffectFile
import app.reelseam.engine.Footage
import app.reelseam.engine.Layer
import app.reelseam.engine.LayerContent
import app.reelseam.engine.LayerStyle
import app.reelseam.engine.LayerTrack
import app.reelseam.engine.Moving
import app.reelseam.engine.Placing
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the user adds to many videos. */
enum class Branding(val label: String, val types: String) {
    Intro("Intro", "video/*"), Outro("Outro", "video/*"), Watermark("Watermark", "image/*")
}

/** The one intro, outro and watermark, copied into the app's own storage, so that they are there when they are needed. */
class BrandStore(private val folder: File) {
    private val _files = MutableStateFlow(read())
    val files: StateFlow<Map<Branding, File>> = _files.asStateFlow()

    // Each has a folder of its own below, so that it keeps the name that the user knows.
    private fun read(): Map<Branding, File> = Branding.entries.mapNotNull { kind ->
        val newest = of(kind).listFiles().orEmpty().filter { it.name.toLongOrNull() != null }.maxByOrNull { it.name.toLong() }
        newest?.listFiles()?.firstOrNull()?.let { kind to it }
    }.toMap()

    private fun of(kind: Branding) = File(folder, kind.name.lowercase())

    /**
     * Keeps what [input] holds, called [name]. One that was there before stays, as projects may show it.
     * shortcut: those are only removed with [remove]. When the storage they take matters.
     */
    fun set(kind: Branding, name: String, input: InputStream) {
        val place = File(of(kind), System.currentTimeMillis().toString())
        try {
            if (!place.mkdirs() && !place.isDirectory) throw IOException("no folder")
            File(place, fileName(name)).outputStream().use(input::copyTo)
        } catch (e: IOException) {
            place.deleteRecursively()
            throw e
        }
        _files.value = read()
    }

    fun remove(kind: Branding) {
        of(kind).deleteRecursively()
        _files.value = read()
    }
}

/** How much of what fits into the picture the watermark takes, and how far from the corner it is, as a share of the picture. */
private const val WATERMARK_SCALE = 0.2
private const val WATERMARK_MARGIN = 0.03

/**
 * With [file] in the lower right corner over everything, as long as the edit is now. It is placed by shares of the result,
 * so it fits any size and shape. Null if there is no room for another layer.
 */
fun Draft.watermarked(file: EffectFile, main: Footage): Draft? {
    if (layers.size >= LayerTrack.MOST) return null
    val content = LayerContent.Image(file, timeline.durationUs)
    val (width, height) = content.sizeIn(canvas ?: usualSize(main))
    val placing = Placing(
        x = Moving(1 - WATERMARK_MARGIN - width * WATERMARK_SCALE / 2), y = Moving(1 - WATERMARK_MARGIN - height * WATERMARK_SCALE / 2),
        scale = Moving(WATERMARK_SCALE),
    )
    return copy(layers = layers + LayerTrack(listOf(Layer(content, style = LayerStyle(placing)))))
}

/** Choosing the three. */
@Composable
fun BrandingSheet(model: EditorViewModel, onDismiss: () -> Unit) {
    val files by model.brand.files.collectAsStateWithLifecycle()
    var choosing by rememberSaveable { mutableStateOf(Branding.Intro) }
    var removing by rememberSaveable { mutableStateOf<Branding?>(null) }
    val picker = rememberLauncherForActivityResult(OpenDocument()) { uri: Uri? -> if (uri != null) model.setBrand(choosing, uri) }
    Sheet("Intro, outro and watermark", onDismiss) {
        Text("The app keeps its own copy of each. Add them from “Add video”, or in a batch.", style = MaterialTheme.typography.bodySmall)
        for (kind in Branding.entries) {
            Text(kind.label, style = MaterialTheme.typography.titleSmall)
            Text(files[kind]?.name ?: "None yet", style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton({ choosing = kind; picker.launch(arrayOf(kind.types)) }, Modifier.semantics { contentDescription = "Choose ${kind.label}" }) {
                    Text("Choose")
                }
                if (kind in files) TextButton({ removing = kind }, Modifier.semantics { contentDescription = "Remove ${kind.label}" }) {
                    Text("Remove")
                }
            }
        }
    }
    removing?.let { kind ->
        Question(
            "Remove ${kind.label}?",
            // Edits keep a watermark in a file of their own.
            if (kind == Branding.Watermark) "The app deletes its copy. Projects and exports that have it already keep it."
            else "The app deletes its copy, and every older one. Saved projects and waiting exports that use one can then no longer open it.",
            "Remove", { removing = null; model.brand.remove(kind) }, { removing = null },
        )
    }
}
