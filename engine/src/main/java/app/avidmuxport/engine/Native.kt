// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

/** Raw JNI entry points. App code uses the typed wrappers in this package instead. */
internal object Native {
    init {
        System.loadLibrary("avidmux_engine")
    }

    external fun version(): String
}

object Engine {
    /** FFmpeg version, license and the encoders this build relies on. */
    fun version(): String = Native.version()
}
