// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

/** With less than this and no charger, the queue waits, in percent. */
private const val LOW_BATTERY = 15
private const val LOOK_AGAIN_MS = 30_000L

/**
 * Whether the next job of the queue should wait, because the phone is hot or its battery low. [isOn] is the user's choice; [condition]
 * says what is wrong with the phone, and can be replaced for tests.
 */
class Guard(private val context: Context, private val isOn: () -> Boolean) {
    private val changes = Channel<Unit>(Channel.CONFLATED)
    var condition: () -> String? = ::ofPhone
    /** The user wants to go on all the same, until what was wrong is over. */
    @Volatile private var overruled = false

    /** Why to wait now, or null. */
    fun reason(): String? {
        val reason = condition()
        if (reason == null) overruled = false
        return reason.takeIf { isOn() && !overruled }
    }

    fun overrule() {
        overruled = true
        recheck()
    }

    fun recheck() {
        changes.trySend(Unit)
    }

    /** Returns once nothing speaks against going on, or [give] up says so. [waits] is told why each time it looks. */
    suspend fun untilSafe(giveUp: () -> Boolean, waits: (String) -> Unit) {
        if (reason() == null) return
        val power = context.getSystemService(PowerManager::class.java)
        val heat = PowerManager.OnThermalStatusChangedListener { recheck() }
        val battery = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = recheck()
        }
        // Some phones refuse this, and then only the battery's reports and the time limit wake it.
        val listens = try {
            power.addThermalStatusListener(context.mainExecutor, heat)
            true
        } catch (_: RuntimeException) {
            false
        }
        context.registerReceiver(battery, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        try {
            while (!giveUp()) {
                waits(reason() ?: return)
                // The listeners wake the phone; the time limit is in case one of them does not.
                withTimeoutOrNull(LOOK_AGAIN_MS) { changes.receive() }
            }
        } finally {
            context.unregisterReceiver(battery)
            if (listens) power.removeThermalStatusListener(heat)
        }
    }

    private fun ofPhone(): String? {
        if (context.getSystemService(PowerManager::class.java).currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) return "the phone is hot"
        // Sticky, so this only reads the last one.
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 0)
        if (level < 0 || scale <= 0 || battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) return null
        return "the battery is low".takeIf { level * 100 / scale <= LOW_BATTERY }
    }
}
