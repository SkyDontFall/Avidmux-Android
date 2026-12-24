// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the user chose for the app itself. What belongs to an edit is in its draft instead. */
data class Settings(
    /** Shows the rows of buttons that are otherwise in "Go to…" and "More". */
    val showAll: Boolean = false,
)

/** Keeps the [Settings] when the app ends. */
class SettingsStore(context: Context) {
    private val file = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(Settings(showAll = file.getBoolean(SHOW_ALL, false)))
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    fun change(operation: (Settings) -> Settings) {
        val new = operation(settings.value)
        _settings.value = new
        file.edit { putBoolean(SHOW_ALL, new.showAll) }
    }

    private companion object {
        const val SHOW_ALL = "showAll"
    }
}
