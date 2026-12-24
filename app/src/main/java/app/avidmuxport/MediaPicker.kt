// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.Manifest.permission.READ_EXTERNAL_STORAGE
import android.Manifest.permission.READ_MEDIA_VIDEO
import android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.GET_PERMISSIONS
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.provider.MediaStore
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.util.LruCache
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

// The app's own list of the videos on the phone. A version without it only has to leave out the permissions in the
// manifest: then the button to open it is gone too.

/** A video in Android's media library. */
data class LibraryVideo(val uri: Uri, val name: String, val durationMs: Long)

/** Which videos of other apps Android lets this app read. Some means those that the user has chosen. */
enum class VideoAccess { None, Some, All }

/** Android's media library, as far as this app may see it. Nothing about the access is stored: Android knows it best. */
class MediaLibrary(private val context: Context) {
    /** What to ask for. From Android 14 on, the second one lets the user choose some videos. */
    val permissions: Array<String> = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(READ_MEDIA_VIDEO, READ_MEDIA_VISUAL_USER_SELECTED)
        Build.VERSION.SDK_INT >= 33 -> arrayOf(READ_MEDIA_VIDEO)
        else -> arrayOf(READ_EXTERNAL_STORAGE)
    }

    /** Whether this version of the app has the picker. Its manifest names the permission on every version of Android. */
    @get:SuppressLint("InlinedApi")
    val isOffered: Boolean
        get() = context.packageManager.getPackageInfo(context.packageName, GET_PERMISSIONS).requestedPermissions.orEmpty().contains(READ_MEDIA_VIDEO)

    fun access(): VideoAccess = when {
        isGranted(permissions[0]) -> VideoAccess.All
        permissions.size > 1 && isGranted(permissions[1]) -> VideoAccess.Some
        else -> VideoAccess.None
    }

    private fun isGranted(permission: String) = context.checkSelfPermission(permission) == PERMISSION_GRANTED

    /** Every video that Android shows to this app, the newest first. This includes its own exports. */
    fun videos(): List<LibraryVideo> {
        val columns = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.DURATION)
        return context.contentResolver.query(ALL, columns, null, null, "${MediaStore.Video.Media.DATE_ADDED} DESC, ${MediaStore.Video.Media._ID} DESC")?.use { rows ->
            buildList { while (rows.moveToNext()) add(LibraryVideo(ContentUris.withAppendedId(ALL, rows.getLong(0)), rows.getString(1).orEmpty(), rows.getLong(2))) }
        }.orEmpty()
    }

    /** Whether the app can still read this video later, without having been given just this one address. */
    fun shows(uri: Uri): Boolean {
        if (uri.authority != MediaStore.AUTHORITY || uri.pathSegments.size != 4 || uri.pathSegments[1] != "video") return false
        val id = uri.lastPathSegment?.toLongOrNull() ?: return false
        // Asked of the whole list. Android shows a single address to every app that was given it for now.
        return context.contentResolver.query(ALL, arrayOf(MediaStore.Video.Media._ID), "${MediaStore.Video.Media._ID} = ?", arrayOf("$id"), null)
            ?.use { it.moveToFirst() } == true
    }

    private companion object {
        val ALL: Uri = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    }
}

/** What happens to the videos that the user picks. */
enum class Picking(val action: String) { Open("Open"), AddAtEnd("Add at the end"), AddBefore("Add before this frame") }

/** Opens the picker, or is null in a version without it. */
val LocalMediaPicker = staticCompositionLocalOf<((Picking) -> Unit)?> { null }

/** Shows [content], and the picker over it when something in there asks [LocalMediaPicker] for it. A new [edit] closes it. */
@Composable
fun WithMediaPicker(edit: Any?, onShow: () -> Unit, onPicked: (Picking, List<Uri>) -> Unit, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val offered = remember { MediaLibrary(context).isOffered }
    var picking by rememberSaveable(edit) { mutableStateOf<Picking?>(null) }
    val asked = rememberSaveable { mutableStateOf(false) }
    val show = { what: Picking -> onShow(); picking = what }
    CompositionLocalProvider(LocalMediaPicker provides show.takeIf { offered }) {
        // It stays where it is, so that nothing of it is lost, but is not read out.
        Box(if (picking != null) Modifier.clearAndSetSemantics {} else Modifier) { content() }
    }
    picking?.let { what -> MediaPicker(what.action, asked, { picking = null; onPicked(what, it) }) { picking = null } }
}

private class Found(val access: VideoAccess, val videos: List<LibraryVideo>)

/**
 * All videos that the app may see, with the button [action] for the chosen ones. Android asks for access when the user opens this
 * for the first time ([asked]), and later only when they press a button.
 */
@Composable
private fun MediaPicker(action: String, asked: MutableState<Boolean>, onPicked: (List<Uri>) -> Unit, onClose: () -> Unit) {
    BackHandler { onClose() }
    val context = LocalContext.current
    val library = remember { MediaLibrary(context.applicationContext) }
    // The user may have changed the access while the app was not on screen.
    var looked by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        looked++
        onPauseOrDispose {}
    }
    val found by produceState<Found?>(null, looked) {
        if (looked > 0) value = withContext(Dispatchers.IO) { Found(library.access(), library.videos()) }
    }
    val ask = rememberLauncherForActivityResult(RequestMultiplePermissions()) { looked++ }
    val access = found?.access
    LaunchedEffect(access) {
        if (access != VideoAccess.None || asked.value) return@LaunchedEffect
        asked.value = true
        ask.launch(library.permissions)
    }
    // In the order in which the user chose them.
    var chosen by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val videos = found?.videos.orEmpty()
    val picked = chosen.filter { uri -> videos.any { "${it.uri}" == uri } }
    val pictures = remember { LruCache<Uri, ImageBitmap>(80) }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Videos on this phone", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                IconAction(R.drawable.ic_close, "Close") { onClose() }
            }
            if (access == VideoAccess.Some) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("This app sees only the videos that you chose for it.", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton({ ask.launch(library.permissions) }) { Text("Allow more videos") }
            }
            if (found != null && videos.isEmpty() && access != VideoAccess.None)
                Text("There are no videos.", Modifier.fillMaxWidth().padding(32.dp), textAlign = TextAlign.Center)
            LazyVerticalGrid(
                GridCells.Adaptive(112.dp), Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Part of the list, as with large text it would leave no room for the videos.
                if (access == VideoAccess.None) item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.padding(horizontal = 4.dp), Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Android does not let this app see your videos. If \"Allow access\" shows no question, allow it in Android's settings. " +
                                "\"From gallery\" and \"From files\" work without it.",
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({ ask.launch(library.permissions) }) { Text("Allow access") }
                            // Android does not ask anymore once the user has refused twice.
                            OutlinedButton({
                                val settings = Intent(ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri())
                                try { context.startActivity(settings) } catch (_: ActivityNotFoundException) {}
                            }) { Text("Android's settings") }
                        }
                        if (videos.isNotEmpty()) Text("Videos that this app saved:", style = MaterialTheme.typography.titleSmall)
                    }
                }
                items(videos, key = { "${it.uri}" }) { video ->
                    val uri = "${video.uri}"
                    val number = picked.indexOf(uri) + 1
                    LibraryCell(video, number, pictures) { chosen = if (number == 0) picked + uri else picked - uri }
                }
            }
            if (videos.isNotEmpty()) Button(
                { onPicked(picked.map(Uri::parse)) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), picked.isNotEmpty(),
            ) {
                Text(if (picked.size < 2) action else "$action: ${picked.size} videos")
            }
        }
    }
}

/** [number] is the place among the chosen ones, or 0. */
@Composable
private fun LibraryCell(video: LibraryVideo, number: Int, pictures: LruCache<Uri, ImageBitmap>, onToggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(8.dp)
    Column(Modifier.toggleable(number > 0, role = Role.Checkbox) { onToggle() }) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(shape).background(colors.surfaceVariant)
                .then(if (number > 0) Modifier.border(3.dp, colors.primary, shape) else Modifier),
        ) {
            val picture = libraryPicture(video.uri, pictures)
            if (picture != null) Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            if (video.durationMs > 0) Text(
                shortTime(video.durationMs),
                Modifier.align(Alignment.BottomEnd).padding(6.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
                Color.White, style = MaterialTheme.typography.labelMedium,
            )
            if (number > 0) Text(
                "$number", Modifier.align(Alignment.TopEnd).padding(6.dp).background(colors.primary, CircleShape).padding(horizontal = 8.dp, vertical = 2.dp),
                colors.onPrimary, style = MaterialTheme.typography.labelLarge,
            )
        }
        Text(video.name, Modifier.padding(top = 2.dp), maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.bodySmall)
    }
}

/** Such as 0:07 or 1:02:03. */
fun shortTime(ms: Long): String {
    val s = (ms + 500) / 1000
    return if (s < 3600) String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
    else String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
}

private val libraryPictures = Dispatchers.IO.limitedParallelism(3).asExecutor()

/** The small picture that Android has of a video, or null while there is none. Not made anymore once it is scrolled away. */
@Composable
private fun libraryPicture(uri: Uri, known: LruCache<Uri, ImageBitmap>): ImageBitmap? {
    val resolver = LocalContext.current.contentResolver
    val picture by produceState(known[uri], uri) {
        if (value == null) value = suspendCancellableCoroutine { waiting ->
            val signal = CancellationSignal()
            waiting.invokeOnCancellation { signal.cancel() }
            libraryPictures.execute {
                waiting.resume(
                    try {
                        if (waiting.isActive) resolver.loadThumbnail(uri, Size(320, 320), signal).asImageBitmap() else null
                    } catch (_: IOException) {
                        null
                    } catch (_: OperationCanceledException) {
                        null
                    } catch (_: SecurityException) {
                        // The user has taken the access away meanwhile.
                        null
                    },
                )
            }
        }?.also { known.put(uri, it) }
    }
    return picture
}
