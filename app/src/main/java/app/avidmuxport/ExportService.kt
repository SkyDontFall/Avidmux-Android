// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Keeps the app and the processor running while [ExportManager] works, and shows its progress. */
class ExportService : Service() {
    private val scope = MainScope()
    private val exports by lazy { (application as App).exports }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private var wakeLock: PowerManager.WakeLock? = null
    private var watching: Job? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            exports.cancel()
            // Tapped too late, when there is nothing left to cancel.
            if (watching == null) stopSelf(startId) else watch(startId)
            return START_NOT_STICKY
        }
        // Android requires this call after every start, even if the export is already over.
        // ServiceCompat cannot be used: core 1.20.0 drops the mediaProcessing type, and Android then refuses.
        startForeground(PROGRESS_ID, progress(exports.state.value), TYPE)
        if (wakeLock == null) {
            notifications.cancel(RESULT_ID)
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:export").apply { acquire(MAX_RUN_MS) }
        }
        watch(startId)
        return START_NOT_STICKY
    }

    /**
     * Shows progress, and stops the service at the end unless another export has asked for it after [startId].
     * Android stops the app if the service ends before answering every start.
     */
    private fun watch(startId: Int) {
        watching?.cancel()
        watching = scope.launch {
            exports.state
                .map { if (it is ExportState.Running) it.copy(progress = (it.progress * 100).toInt() / 100f) else it }
                .distinctUntilChanged()
                .collect {
                    if (it is ExportState.Running) notifications.notify(PROGRESS_ID, progress(it)) else finish(it, startId)
                }
        }
    }

    /** Android limits how long this kind of service may run, usually to 6 hours a day. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        exports.fail("Android stopped the export because it ran for too long in the background. Keep the app open.")
    }

    private fun finish(state: ExportState, startId: Int) {
        if (!exports.appVisible) {
            val text = when (state) {
                is ExportState.Saved -> "Saved to ${state.place}"
                is ExportState.Failed -> "Export failed. ${state.message}"
                else -> null
            }
            if (text != null) notifications.notify(
                RESULT_ID,
                base().setContentTitle(text).setStyle(NotificationCompat.BigTextStyle().bigText(text)).setAutoCancel(true).build(),
            )
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
    }

    private fun progress(state: ExportState): Notification {
        val running = state as? ExportState.Running
        val percent = ((running?.progress ?: 0f) * 100).toInt()
        val cancel = PendingIntent.getService(
            this, 1, Intent(this, ExportService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE,
        )
        return base()
            .setContentTitle("Exporting ${running?.title.orEmpty()}")
            .setContentText("${running?.tryText.orEmpty()}$percent%")
            .setProgress(100, percent, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Cancel", cancel)
            .build()
    }

    private fun base(): NotificationCompat.Builder {
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "Exports", NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_export).setContentIntent(open)
    }

    companion object {
        private const val CHANNEL = "exports"
        private const val PROGRESS_ID = 1
        private const val RESULT_ID = 2
        private const val ACTION_CANCEL = "app.avidmuxport.CANCEL_EXPORT"
        private const val MAX_RUN_MS = 6 * 60 * 60 * 1000L

        @SuppressLint("InlinedApi")
        private val TYPE =
            if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC

        fun start(context: Context) {
            context.startForegroundService(Intent(context, ExportService::class.java))
        }
    }
}
