// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import app.reelseam.addon.AddOn
import app.reelseam.addon.AddOnException
import app.reelseam.addon.IAddOn
import app.reelseam.addon.IAddOnListener
import app.reelseam.engine.Edit
import app.reelseam.engine.Progress
import app.reelseam.engine.SoundTrack
import app.reelseam.engine.SpokenWord
import app.reelseam.engine.readSound
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONException
import org.json.JSONObject

/** What the phone has of the add-ons for one purpose. The protocol is described in docs/add-ons.md. */
sealed interface FoundAddOn {
    data object None : FoundAddOn
    /** [why] is for the user. */
    data class Unusable(val why: String) : FoundAddOn
    data class Ready(val service: ComponentName, val protocol: Int, val languages: List<String>) : FoundAddOn
}

/** Looks for an add-on that can do this, without starting it. */
fun findAddOn(context: Context, capability: String): FoundAddOn {
    val found = context.packageManager.queryIntentServices(Intent(AddOn.ACTION), PackageManager.GET_META_DATA).mapNotNull { it.serviceInfo }
        .filter { it.metaData?.getString(AddOn.META_CAPABILITY) == capability }
        .map { service ->
            val oldest = service.metaData.getInt(AddOn.META_OLDEST)
            val newest = service.metaData.getInt(AddOn.META_NEWEST)
            when {
                // Another app could have made up a permission that lets everybody in.
                !AddOn.sameKey(context, service.applicationInfo.uid) || service.permission != AddOn.permission(context.packageName) ->
                    FoundAddOn.Unusable("The installed add-on was not made for this copy of ReelSeam. Install the one from the same place as this app.")
                newest < AddOn.OLDEST_PROTOCOL -> FoundAddOn.Unusable("The installed add-on is too old for this ReelSeam. Update the add-on.")
                oldest > AddOn.PROTOCOL -> FoundAddOn.Unusable("The installed add-on needs a newer ReelSeam. Update ReelSeam.")
                else -> FoundAddOn.Ready(
                    ComponentName(service.packageName, service.name), minOf(newest, AddOn.PROTOCOL),
                    service.metaData.getString(AddOn.META_LANGUAGES).orEmpty().split(',').filter { it.isNotBlank() },
                )
            }
        }
    return found.firstOrNull { it is FoundAddOn.Ready } ?: found.firstOrNull() ?: FoundAddOn.None
}

/** How long to wait for an add-on that gives no sign of life. Tests make them short. */
class Patience(val startMs: Long = 20_000, val workMs: Long = 180_000)

private const val STOPPED = "The add-on stopped in the middle of its work. There may be too little free memory: close other apps and try again."

/**
 * Lets an add-on do one job and returns its result. [write] gives it its data and [read] takes what comes back, both on threads of their
 * own. Nothing that the add-on does or fails to do harms this app: the worst is an [AddOnException] with a text for the user.
 */
suspend fun runAddOn(
    context: Context, addOn: FoundAddOn.Ready, request: JSONObject, write: (OutputStream) -> Unit, read: (InputStream) -> Unit, progress: (Float) -> Unit,
    patience: Patience = Patience(),
): JSONObject = coroutineScope {
    val connected = CompletableDeferred<IBinder>()
    val result = CompletableDeferred<JSONObject>()
    var sign = System.nanoTime()
    fun fail(message: String) {
        val e = AddOnException(AddOn.Problem.Failed, message)
        connected.completeExceptionally(e)
        result.completeExceptionally(e)
    }
    val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) { connected.complete(binder) }
        override fun onServiceDisconnected(name: ComponentName) = fail(STOPPED)
        override fun onBindingDied(name: ComponentName) = fail(STOPPED)
        override fun onNullBinding(name: ComponentName) = fail("The add-on could not be started.")
    }
    val listener = object : IAddOnListener.Stub() {
        override fun progress(done: Float) {
            sign = System.nanoTime()
            if (!result.isCompleted) progress(done.takeIf { it in 0f..1f } ?: return)
        }

        override fun finished(text: String?) {
            try {
                result.complete(JSONObject(text.orEmpty()))
            } catch (_: JSONException) {
                fail(RUBBISH)
            }
        }

        override fun failed(code: Int, message: String?) {
            result.completeExceptionally(AddOnException(AddOn.Problem.of(code), message.orEmpty().ifBlank { "The add-on had a problem." }.take(500)))
        }
    }
    var service: IAddOn? = null
    var done = false
    val ends = mutableListOf<AutoCloseable>()
    try {
        val bound = try {
            context.bindService(Intent(AddOn.ACTION).setComponent(addOn.service), connection, Context.BIND_AUTO_CREATE)
        } catch (_: SecurityException) {
            false
        }
        if (!bound) fail("Android did not let ReelSeam start the add-on.")
        val binder = withTimeoutOrNull(patience.startMs) { connected.await() } ?: throw AddOnException(AddOn.Problem.Failed, "The add-on did not start.")
        val (theirInput, ourOutput) = ParcelFileDescriptor.createPipe().also { ends += it }
        val (ourInput, theirOutput) = ParcelFileDescriptor.createPipe().also { ends += it }
        val output = ParcelFileDescriptor.AutoCloseOutputStream(ourOutput).also { ends.add(0, it) }
        val input = ParcelFileDescriptor.AutoCloseInputStream(ourInput).also { ends.add(0, it) }
        service = IAddOn.Stub.asInterface(binder)
        sign = System.nanoTime()
        try {
            service.start(request.put(AddOn.VERSION, addOn.protocol).toString(), theirInput, theirOutput, listener)
        } catch (_: RemoteException) {
            throw AddOnException(AddOn.Problem.Failed, STOPPED)
        }
        // While we hold them too, neither side would see the other one end.
        theirInput.close()
        theirOutput.close()
        launch(Dispatchers.IO) {
            try {
                output.use(write)
            } catch (_: IOException) {
                // It takes no more. Its answer says why.
            }
        }
        val reading = async(Dispatchers.IO) {
            try {
                input.use(read)
            } catch (e: IOException) {
                if (!result.isCompleted) fail(STOPPED)
            } catch (e: JSONException) {
                throw AddOnException(AddOn.Problem.Failed, RUBBISH, e)
            }
        }
        val watching = launch {
            while (isActive) {
                delay(patience.workMs / 10)
                if ((System.nanoTime() - sign) / 1_000_000 > patience.workMs) throw AddOnException(AddOn.Problem.Failed, "The add-on does not answer any more.")
            }
        }
        result.await().also {
            reading.await()
            watching.cancel()
            done = true
        }
    } finally {
        // Ends both threads, and a job that is still going on.
        if (!done) try {
            service?.cancel(listener)
        } catch (_: RemoteException) {
            // It is gone already.
        }
        for (end in ends) try {
            end.close()
        } catch (_: IOException) {
            // It was closed before.
        }
        context.unbindService(connection)
    }
}

private const val RUBBISH = "The add-on gave an answer that ReelSeam does not understand. Update both apps."

/** What is said in one [track] of this edit, and in which language, or null if nobody speaks. Without [language], the add-on finds it out. */
suspend fun Edit.words(context: Context, addOn: FoundAddOn.Ready, track: SoundTrack, language: String?, progress: Progress, patience: Patience = Patience()): Pair<String?, List<SpokenWord>> {
    val samples = durationUs * AddOn.CAPTIONS_RATE / 1_000_000
    val request = JSONObject().put(AddOn.SAMPLES, samples)
    if (language != null) request.put(AddOn.LANGUAGE, language)
    val words = mutableListOf<SpokenWord>()
    val result = runAddOn(context, addOn, request, { out ->
        val bytes = ByteBuffer.allocate(20 * AddOn.CAPTIONS_RATE).order(ByteOrder.LITTLE_ENDIAN)
        readSound(track, AddOn.CAPTIONS_RATE, samples) { block, count ->
            bytes.asShortBuffer().put(block, 0, count)
            out.write(bytes.array(), 0, 2 * count)
        }
    }, { input ->
        input.bufferedReader().forEachLine { line ->
            val said = JSONObject(line).getJSONArray("words")
            for (i in 0..<said.length()) said.getJSONArray(i).run {
                words += SpokenWord(startUs + getLong(0).coerceAtLeast(0) * 1000, startUs + getLong(1).coerceAtLeast(0) * 1000, getString(2))
            }
        }
    }, { progress.onProgress(it.toDouble()) }, patience)
    return result.optString(AddOn.LANGUAGE).ifEmpty { null } to words
}
