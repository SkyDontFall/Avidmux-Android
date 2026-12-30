// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import app.reelseam.engine.EngineException
import app.reelseam.engine.FrameRate
import app.reelseam.engine.ImageFiles

/**
 * Numbered pictures in a folder that are used as a video. [before] and [after] are what their names have around the number.
 * Its address goes wherever that of a video goes, such as into projects. Only this app can read it.
 */
data class ImageSeries(val folder: Uri, val before: String, val after: String, val rate: FrameRate) {
    val uri: Uri get() = folder.buildUpon().encodedFragment(listOf(KIND, "$rate", before, after).joinToString("&") { Uri.encode(it) }).build()

    /** What to call it without looking into the folder. */
    val pattern: String get() = "$before…$after"

    companion object {
        private const val KIND = "images"

        /** Null for the address of anything else. */
        fun of(uri: Uri): ImageSeries? {
            val parts = uri.encodedFragment?.split('&')?.map { Uri.decode(it) } ?: return null
            if (parts.size != 4 || parts[0] != KIND || !DocumentsContract.isTreeUri(uri)) return null
            return ImageSeries(uri.buildUpon().encodedFragment(null).build(), parts[2], parts[3], FrameRate.read(parts[1]) ?: return null)
        }
    }
}

/** A numbered picture. [size] is null if the folder does not say it. */
class NumberedImage(val name: String, val number: Long, val id: String, val size: Long?)

/** What [ImageSeries.before] and [ImageSeries.after] have in common, in the order of the numbers. */
class FoundSeries(val before: String, val after: String, val images: List<NumberedImage>) {
    /** Such as shot_0001-0150.png. */
    val name: String = images.first().name.let { first ->
        val last = images.last().name
        if (images.size == 1) first else first.dropLast(after.length) + "-" + last.substring(before.length)
    }

    /** The numbers between the first and the last one that no picture has. */
    val missing: List<LongRange> = images.zipWithNext { a, b -> a.number + 1..<b.number }.filter { !it.isEmpty() }

    /** Such as "4 numbers are missing: 5, 8–10", or null. */
    val missingText: String?
        get() {
            if (missing.isEmpty()) return null
            val count = missing.sumOf { it.last - it.first + 1 }
            val shown = missing.take(MAX_SHOWN).joinToString { if (it.first == it.last) "${it.first}" else "${it.first}–${it.last}" }
            return (if (count == 1L) "1 number is missing: " else "$count numbers are missing: ") + shown + if (missing.size > MAX_SHOWN) " …" else ""
        }

    companion object {
        private const val MAX_SHOWN = 5

        /** The last number in a name counts, with up to 18 digits so that it fits. Hidden files are no pictures. */
        private val NAME = Regex("""(|[^.].*?)([0-9]{1,18})([^0-9]*\.(?:png|jpe?g|webp|bmp|tiff?))""", RegexOption.IGNORE_CASE)

        /** Sorts the pictures among these files into series, the longest first. A single picture is none. */
        fun among(files: List<Triple<String, String, Long?>>): List<FoundSeries> = files
            .mapNotNull { (name, id, size) -> NAME.matchEntire(name)?.groupValues?.let { (it[1] to it[3]) to NumberedImage(name, it[2].toLong(), id, size) } }
            .groupBy({ it.first }, { it.second })
            .map { (around, images) -> FoundSeries(around.first, around.second, images.sortedWith(compareBy({ it.number }, { it.name }))) }
            .filter { it.images.size > 1 }
            .sortedWith(compareBy({ -it.images.size }, { it.name }))
    }
}

/** Reads the folders that the user has given to the app. */
class ImageFolders(private val context: Context) {
    fun seriesIn(folder: Uri): List<FoundSeries> = FoundSeries.among(filesIn(folder))

    /** Name, ID and size of each file. */
    private fun filesIn(folder: Uri): List<Triple<String, String, Long?>> {
        // A folder in a chosen one has a document of its own in its address.
        val id = if (folder.pathSegments.size > 2) DocumentsContract.getDocumentId(folder) else DocumentsContract.getTreeDocumentId(folder)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, id)
        val columns = arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_DOCUMENT_ID, Document.COLUMN_SIZE)
        return try {
            context.contentResolver.query(children, columns, null, null, null)?.use { rows ->
                buildList { while (rows.moveToNext()) add(Triple(rows.getString(0).orEmpty(), rows.getString(1), if (rows.isNull(2)) null else rows.getLong(2))) }
            }
        } catch (_: IllegalArgumentException) {
            null  // what Android says if the folder is gone
        } ?: throw EngineException("The folder could not be read. It may be gone.")
    }

    /** The pictures of a series, with the name to show for them. They are looked for again each time. */
    fun open(series: ImageSeries): Pair<String, ImageFiles> {
        val found = seriesIn(series.folder).find { it.before == series.before && it.after == series.after }
            ?: throw EngineException("There are no pictures with such names in the folder.")
        val uris = found.images.map { DocumentsContract.buildDocumentUriUsingTree(series.folder, it.id) }
        val resolver = context.contentResolver
        val sizes = found.images.mapIndexed { i, image -> image.size ?: resolver.openFileDescriptor(uris[i], "r")?.use { it.statSize } ?: 0 }
        return found.name to ImageFiles(found.images.map { it.name }, sizes, series.rate) { i -> resolver.openFileDescriptor(uris[i], "r") }
    }
}
