// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.app.Application

class App : Application() {
    val exports by lazy { ExportManager(this) }
}
