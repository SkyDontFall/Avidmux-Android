// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.addon

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.util.Log
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import org.json.JSONException
import org.json.JSONObject

/** The job that an add-on works on. */
interface AddOnJob {
    /** If true, stop soon; it does not matter how. */
    val isCancelled: Boolean
    /** Calls this once when the job is cancelled, on another thread, or at once if it is already. */
    fun onCancel(action: () -> Unit)
    /** [done] is 0..1. */
    fun progress(done: Float)
}

/** The service of an add-on. It works for one caller at a time and only on what it is given; the rest of the protocol is done here. */
abstract class AddOnService : Service() {
    /**
     * Does one job on a thread of its own and returns the result. Throws [AddOnException] with a text for the user. The streams are
     * closed by the caller, also when the job is cancelled, which ends a call that waits for them.
     */
    protected abstract fun run(request: JSONObject, input: InputStream, output: OutputStream, job: AddOnJob): JSONObject

    private inner class Running(val listener: IAddOnListener, val input: InputStream, val output: OutputStream) : AddOnJob, IBinder.DeathRecipient {
        @Volatile override var isCancelled = false
            private set
        private var told = 0f
        private var atCancel: () -> Unit = {}

        override fun onCancel(action: () -> Unit) {
            val now = synchronized(this) {
                atCancel = action
                isCancelled
            }
            if (now) action()
        }

        override fun progress(done: Float) {
            // Not more often than anyone can see.
            if (done < told + 0.002f || isCancelled) return
            told = done
            tell { listener.progress(done.coerceIn(0f, 1f)) }
        }

        fun cancel() {
            val action = synchronized(this) {
                if (isCancelled) return
                isCancelled = true
                atCancel
            }
            action()
            close()
        }

        fun close() {
            runCatching { input.close() }
            runCatching { output.close() }
        }

        override fun binderDied() = cancel()

        fun work(request: String) {
            val end: () -> Unit = try {
                val json = JSONObject(request)
                if (json.getInt(AddOn.VERSION) !in AddOn.OLDEST_PROTOCOL..AddOn.PROTOCOL)
                    throw AddOnException(AddOn.Problem.Protocol, "This add-on and ReelSeam do not fit together. Update both.")
                val result = run(json, input, output, this).toString()
                // Whoever reads the output sees its end before the job is over.
                output.close()
                val success = { listener.finished(result) }
                success
            } catch (e: AddOnException) {
                failure(e.problem, e.message!!, e)
            } catch (e: JSONException) {
                failure(AddOn.Problem.Request, "The add-on did not understand ReelSeam.", e)
            } catch (e: OutOfMemoryError) {
                failure(AddOn.Problem.Memory, "There is not enough free memory. Close other apps and try again.", e)
            } catch (e: Exception) {
                failure(AddOn.Problem.Failed, "The add-on had a problem: ${e.message ?: e.javaClass.simpleName}", e)
            }
            close()
            runCatching { listener.asBinder().unlinkToDeath(this, 0) }
            // Before the caller hears of the end, as it can start the next job at once.
            running.compareAndSet(this, null)
            if (!isCancelled) tell(end)
        }

        private fun failure(problem: AddOn.Problem, message: String, why: Throwable): () -> Unit {
            if (!isCancelled) Log.w(TAG, "A job failed: $problem", why)
            return { listener.failed(problem.code, message) }
        }
    }

    private val running = AtomicReference<Running?>()

    private val binder = object : IAddOn.Stub() {
        override fun start(request: String?, input: ParcelFileDescriptor?, output: ParcelFileDescriptor?, listener: IAddOnListener?) {
            if (request == null || input == null || output == null || listener == null) return
            val job = Running(listener, ParcelFileDescriptor.AutoCloseInputStream(input), ParcelFileDescriptor.AutoCloseOutputStream(output))
            val refusal = when {
                !isTrusted() -> AddOn.Problem.Denied to "This add-on works only with a ReelSeam from the same maker."
                !running.compareAndSet(null, job) -> AddOn.Problem.Busy to "The add-on still works on something else."
                else -> null
            }
            if (refusal != null) {
                job.close()
                return tell { listener.failed(refusal.first.code, refusal.second) }
            }
            try {
                listener.asBinder().linkToDeath(job, 0)
            } catch (_: RemoteException) {
                job.cancel()
            }
            thread(name = "add-on job") { job.work(request) }
        }

        override fun cancel(listener: IAddOnListener?) {
            if (isTrusted()) running.get()?.takeIf { it.listener.asBinder() == listener?.asBinder() }?.cancel()
        }
    }

    /** Android has already asked for the permission. This holds even if another app has declared it. */
    private fun isTrusted() = AddOn.sameKey(this, Binder.getCallingUid())

    override fun onBind(intent: Intent?): IBinder = binder

    /** Nobody waits for the result any more. */
    override fun onUnbind(intent: Intent?): Boolean {
        running.get()?.cancel()
        return false
    }

    override fun onDestroy() {
        running.get()?.cancel()
        super.onDestroy()
    }

    private fun tell(what: () -> Unit) {
        try {
            what()
        } catch (_: RemoteException) {
            // The caller is gone, and the job ends for that reason.
        }
    }

    private companion object {
        const val TAG = "AddOnService"
    }
}
