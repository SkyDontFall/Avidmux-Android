// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import app.avidmuxport.engine.PhoneDecoder
import app.avidmuxport.engine.VideoInfo
import app.avidmuxport.engine.phoneDecoder

/** Which of the phone's decoders exports can use. Those that showed something wrong count again once the app or Android is updated. */
class PhoneDecoders(context: Context) {
    private val wrong = context.getSharedPreferences("decoders", Context.MODE_PRIVATE)
    private val version = "${Build.FINGERPRINT} ${context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode}"
    private val PhoneDecoder.key get() = "$name $codec $bitDepth"

    /** Why videos like this one cannot be decoded by the phone, or null if they can. Not for the main thread. */
    fun problem(video: VideoInfo): String? = phoneDecoder(video).run {
        problem ?: "It showed some frames wrong when it was compared with the software. The app tries it again after an update of the app or of Android."
            .takeIf { wrong.getString(key, null) == version }
    }

    fun distrust(decoder: PhoneDecoder) = wrong.edit { putString(decoder.key, version) }
}
