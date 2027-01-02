// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.app.Application
import app.reelseam.engine.Preset
import app.reelseam.engine.Template
import app.reelseam.engine.EffectFile
import app.reelseam.engine.NoiseModel
import app.reelseam.engine.TextFont
import java.io.File

class App : Application() {
    val log by lazy { DiagnosticLog(this) }
    /** The only one, as its lock and what it holds are its own. */
    val grants by lazy { Grants(this) }
    val exports by lazy { ExportManager(this, log) }
    val settings by lazy { SettingsStore(this) }
    val presets by lazy { NamedStore(this, "presets", Preset::name, Preset::toJson, Preset::fromJson) }
    val templates by lazy { NamedStore(this, "templates", Template::name, Template::toJson, Template::fromJson) }
    val brand by lazy { BrandStore(java.io.File(filesDir, "brand")) }
    val artCache by lazy { ArtCache(File(cacheDir, "timeline")) }

    override fun onCreate() {
        super.onCreate()
        log.watchForCrashes()
        EffectFile.folder = File(filesDir, "effects")
        TextFont.from(this)
        NoiseModel.from(this)
    }
}
