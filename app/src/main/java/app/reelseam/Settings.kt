// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.content.Context
import androidx.core.content.edit
import app.reelseam.engine.VideoSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONException
import org.json.JSONObject

/** What the user chose for the app itself. What belongs to an edit is in its draft instead. */
data class Settings(
    /** Shows the rows of buttons that are otherwise in "Go to…" and "More". */
    val showAll: Boolean = false,
    /** How much of the height the picture gets when the screen is upright, or 0 for all that the controls leave. */
    val pictureHeight: Float = 0f,
    /** The same for the width on a wide screen. */
    val pictureWidth: Float = 0f,
    /** Where the bar is in full screen: 0 is at the left or top, 1 at the right or bottom. */
    val barX: Float = 0.5f,
    val barY: Float = 1f,
    /** What the timeline shows. */
    val smallPictures: Boolean = true,
    val waveform: Boolean = true,
    /** Markers and segments that are dragged snap to what they come near. */
    val snap: Boolean = true,
    /** How the picture is re-encoded unless the user chooses something else for an edit. */
    val video: VideoSettings = VideoSettings(),
    /** Whether the phone's decoder reads videos that are re-encoded, wherever it can. */
    val phoneDecoder: Boolean = false,
    /** Whether the queue of exports waits while the phone is hot or its battery low. */
    val pauseWhenHot: Boolean = true,
)

/** Keeps the [Settings] when the app ends. */
class SettingsStore(context: Context) {
    private val file = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(Settings().run {
        Settings(
            file.getBoolean("showAll", showAll), file.getFloat("pictureHeight", pictureHeight), file.getFloat("pictureWidth", pictureWidth),
            file.getFloat("barX", barX), file.getFloat("barY", barY),
            file.getBoolean("smallPictures", smallPictures), file.getBoolean("waveform", waveform), file.getBoolean("snap", snap),
            file.getString("video", null)?.let(::readVideo) ?: video, file.getBoolean("phoneDecoder", phoneDecoder),
            file.getBoolean("pauseWhenHot", pauseWhenHot),
        )
    })
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    fun change(operation: (Settings) -> Settings) {
        val new = operation(settings.value)
        _settings.value = new
        file.edit {
            putBoolean("showAll", new.showAll).putFloat("pictureHeight", new.pictureHeight).putFloat("pictureWidth", new.pictureWidth)
                .putFloat("barX", new.barX).putFloat("barY", new.barY)
                .putBoolean("smallPictures", new.smallPictures).putBoolean("waveform", new.waveform).putBoolean("snap", new.snap)
                .putString("video", new.video.toJson().toString()).putBoolean("phoneDecoder", new.phoneDecoder).putBoolean("pauseWhenHot", new.pauseWhenHot)
        }
    }

    private fun readVideo(text: String): VideoSettings? = try {
        VideoSettings.fromJson(JSONObject(text))
    } catch (_: JSONException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}
