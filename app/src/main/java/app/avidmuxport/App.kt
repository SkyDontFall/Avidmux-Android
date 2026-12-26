// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.app.Application
import app.avidmuxport.engine.EffectFile
import app.avidmuxport.engine.TextFont
import java.io.File

class App : Application() {
    val log by lazy { DiagnosticLog(this) }
    val exports by lazy { ExportManager(this, log) }
    val settings by lazy { SettingsStore(this) }
    val artCache by lazy { ArtCache(File(cacheDir, "timeline")) }

    override fun onCreate() {
        super.onCreate()
        log.watchForCrashes()
        EffectFile.folder = File(filesDir, "effects")
        TextFont.from(this)
    }
}
