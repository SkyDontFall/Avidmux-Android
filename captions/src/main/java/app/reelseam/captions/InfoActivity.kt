// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.captions

import android.app.Activity
import android.os.Bundle
import android.util.TypedValue
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Says what this app is for, as it does nothing by itself, and shows the licenses. */
class InfoActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val space = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 24f, resources.displayMetrics).toInt()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(space, space, space, space)
        }
        fun text(value: String, sp: Float = 16f) = TextView(this).apply {
            text = value
            textSize = sp
            setTextIsSelectable(true)
            setPadding(0, 0, 0, space / 2)
        }
        column.addView(text(getString(R.string.app_name), 24f).apply { isAccessibilityHeading = true })
        column.addView(text(ABOUT.trimIndent().replace("\n", " ").replace("  ", "\n\n")))
        for (name in assets.list("licenses").orEmpty()) column.addView(Button(this).apply {
            text = "Read ${name.removeSuffix(".txt").replace('-', ' ')}"
            setOnClickListener { button ->
                // In its place, so that nothing has to be closed again.
                val at = column.indexOfChild(button)
                column.removeView(button)
                column.addView(text(assets.open("licenses/$name").bufferedReader().use { it.readText() }, 12f), at)
            }
        })
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            addView(column)
        })
    }

    private companion object {
        const val ABOUT = """
            This add-on lets ReelSeam write down what is said in a video. It has no functions of its own: open ReelSeam, then
            "More", "Subtitles…", "Make captions…".
            
            Everything happens on this phone. This app has no network access, gets only sound, and keeps nothing.
            
            Free software under the GNU General Public License, version 3 or later, without any warranty. The source is at
            https://github.com/SkyDontFall/ReelSeam
            
            Inside: whisper.cpp 1.9.6 by the ggml authors, the model Whisper base by OpenAI, and the model Silero VAD 6.2 by the
            Silero Team. All three are under the MIT license.
        """
    }
}
