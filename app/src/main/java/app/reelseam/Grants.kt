// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.edit

/**
 * The lasting permissions to read files that were taken only for the queue. Android gives an app only so many, so these
 * are given back once no job needs them. A permission that anything else took or relies on is never given back.
 */
class Grants(private val context: Context) {
    private val kept = context.getSharedPreferences("grants", Context.MODE_PRIVATE)
    /** What is looked at before any job has it, once for each [hold]. Only in memory, as that ends with the process. */
    private val held = mutableListOf<String>()
    private var taken: Set<String>
        get() = kept.getStringSet(TAKEN, emptySet()).orEmpty()
        set(value) = kept.edit { putStringSet(TAKEN, value) }

    /** For the queue. False if Android will forget the permission. */
    @Synchronized
    fun take(uri: Uri): Boolean {
        if (context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }) return true
        return try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            taken = taken + uri.toString()
            true
        } catch (_: SecurityException) {
            false
        }
    }

    /** As [take], and no [release] gives it back until [letGo]. */
    @Synchronized
    fun hold(uri: Uri): Boolean {
        held += uri.toString()
        return take(uri)
    }

    @Synchronized
    fun letGo(uri: Uri) {
        held -= uri.toString()
    }

    /** The edit, a project or the recent files rely on [uri] now. */
    @Synchronized
    fun claim(uri: Uri) {
        if (uri.toString() in taken) taken = taken - uri.toString()
    }

    /** Gives back what is not [needed] by a job, which is only asked once nothing else can change here. */
    @Synchronized
    fun release(needed: () -> Set<Uri>) {
        val wanted = needed().map { it.toString() }.toSet() + held
        val unused = taken - wanted
        if (unused.isEmpty()) return
        for (uri in unused) try {
            context.contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Android has taken it back itself.
        }
        taken = taken - unused
    }

    private companion object {
        const val TAKEN = "taken"
    }
}

/** The file or folder of which [address], as a project holds it, needs the permission. */
fun permissionOf(address: String): Uri = Uri.parse(address).let { Photo.of(it)?.uri ?: ImageSeries.of(it)?.folder ?: it }
