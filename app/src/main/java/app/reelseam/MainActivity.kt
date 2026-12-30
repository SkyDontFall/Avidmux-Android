// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.IntentCompat

class MainActivity : ComponentActivity() {
    private val model: EditorViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            SystemBarStyle.dark(AppColors.background.toArgb()),
            SystemBarStyle.dark(AppColors.background.toArgb()),
        )
        setContent { AppTheme { EditorScreen(model) } }
        // After a rotation or a restart the same intent comes again, though its videos are already known.
        model.begin(returning = savedInstanceState != null)
        if (savedInstanceState == null) model.open(videosIn(intent))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        model.open(videosIn(intent))
    }

    /** The videos another app sent with "Open with" or Share. */
    private fun videosIn(intent: Intent): List<Uri> = when (intent.action) {
        Intent.ACTION_VIEW -> listOfNotNull(intent.data)
        Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        Intent.ACTION_SEND_MULTIPLE ->
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else -> emptyList()
    }
        // Other apps may only hand over content they own or may read, never this app's private files.
        .filter { it.scheme == ContentResolver.SCHEME_CONTENT }

    override fun onStart() {
        super.onStart()
        (application as App).exports.run {
            appVisible = true
            resume()
        }
    }

    override fun onStop() {
        super.onStop()
        (application as App).exports.appVisible = false
        model.pause()
    }
}
