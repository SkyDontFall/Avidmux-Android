// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.app.Application

class App : Application() {
    val log by lazy { DiagnosticLog(this) }
    val exports by lazy { ExportManager(this, log) }
    val settings by lazy { SettingsStore(this) }

    override fun onCreate() {
        super.onCreate()
        log.watchForCrashes()
    }
}
