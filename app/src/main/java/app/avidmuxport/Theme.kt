// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object AppColors {
    val background = Color(0xFF0E1416)
}

/** Always dark: a bright surround makes it harder to judge a picture. */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFFFFC857),
            onPrimary = Color(0xFF2B1F00),
            primaryContainer = Color(0xFF4A3A0E),
            onPrimaryContainer = Color(0xFFFFE3A3),
            secondaryContainer = Color(0xFF24363B),
            onSecondaryContainer = Color(0xFFD3E8EE),
            background = AppColors.background,
            onBackground = Color(0xFFE2E8EA),
            surface = AppColors.background,
            onSurface = Color(0xFFE2E8EA),
            surfaceVariant = Color(0xFF1C272A),
            onSurfaceVariant = Color(0xFFB3C2C7),
            outline = Color(0xFF6F8086),
        ),
        content = content,
    )
}
