// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.content.Context
import java.io.File

/**
 * The font that all text in the picture is drawn with: Noto Sans, under the SIL Open Font License. It is in the engine's assets, so
 * that the phone and the desktop tests use the same file, and text looks the same on both.
 */
object TextFont {
    const val ASSET = "fonts/NotoSans-Regular.ttf"
    @Volatile private var bytes: (() -> ByteArray)? = null
    @Volatile private var given = false

    /** Takes the font from the assets. The app does so when it starts; it is read when text is drawn for the first time. */
    fun from(context: Context) {
        val app = context.applicationContext ?: context
        bytes = { app.assets.open(ASSET).use { it.readBytes() } }
    }

    /** Takes the font from this file, for tests on the desktop. */
    fun from(file: File) {
        bytes = { file.readBytes() }
    }

    /** Gives the font to the engine once, if these effects draw text. Without it, the engine says that the font is missing. */
    internal fun giveFor(effects: Effects) {
        if (given || (effects.titles.isEmpty() && effects.subtitles == null)) return
        synchronized(this) {
            if (!given) {
                Native.useFont((bytes ?: return)())
                given = true
            }
        }
    }
}

/** What the tests on the desktop and on the phone draw, to see that text looks the same on both: frame 40 of this clip. */
val TEXT_LOOK = Effects(
    titles = listOf(
        Title("Reelseam: Ag 0123 ÄÉß", 0.5, 0.45, 5, 140, Fade.WHITE, TitleEdge.Outline),
        Title("Bottom left, in a box", 0.05, 0.92, 1, 60, 0xFDD835, TitleEdge.Box),
    ),
)
const val TEXT_LOOK_CLIP = "h264_bf.mp4"
const val TEXT_LOOK_FRAME = 40
