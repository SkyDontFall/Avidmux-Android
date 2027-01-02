// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import android.content.Context
import java.io.File

/** What the noise remover has learned: RNNoise's own model. FFmpeg reads it from a file, so it is copied out of the app once for each start. */
object NoiseModel {
    const val ASSET = "noise/rnnoise.rnnn"
    @Volatile private var file: (() -> File)? = null
    private var given = false

    /** Takes the model from the assets. The app does so when it starts; it is copied when noise is removed for the first time. */
    fun from(context: Context) {
        val app = context.applicationContext ?: context
        file = {
            File(app.noBackupFilesDir, "rnnoise.rnnn").also { to -> app.assets.open(ASSET).use { from -> to.outputStream().use(from::copyTo) } }
        }
    }

    /** Names the model to the engine once, if noise is taken out of this track. */
    @Synchronized internal fun giveFor(track: SoundTrack) {
        if (given || track.shape.noise == 0) return
        Native.useNoiseModel((file ?: return)().path)
        given = true
    }
}
