// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.ui.graphics.toArgb

class MainActivity : ComponentActivity() {
    private val model: EditorViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            SystemBarStyle.dark(AppColors.background.toArgb()),
            SystemBarStyle.dark(AppColors.background.toArgb()),
        )
        setContent { AppTheme { EditorScreen(model) } }
    }

    override fun onStart() {
        super.onStart()
        (application as App).exports.appVisible = true
    }

    override fun onStop() {
        super.onStop()
        (application as App).exports.appVisible = false
        model.pause()
    }
}
