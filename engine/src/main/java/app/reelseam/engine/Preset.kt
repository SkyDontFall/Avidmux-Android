// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import org.json.JSONException
import org.json.JSONObject

/**
 * Export settings to use again, on any video. It has nothing that belongs to one: no times, places in the picture,
 * track numbers or files of the user.
 */
data class Preset(
    val name: String,
    /** Whether the picture is encoded anew, or the frames are kept as they are. */
    val reencodes: Boolean,
    /** How the file is made. Its name is not used; [pattern] is. */
    val export: ExportChoices = ExportChoices(),
    /** Of the names of results, with `{name}`, `{date}` and `{index}`. */
    val pattern: String = "{name}",
    /** Only what [lookOf] keeps. */
    val picture: Effects = Effects.NONE,
    val canvas: PictureSize? = null,
    val rate: FrameRate? = null,
    val sdr: Boolean = false,
    /** How each audio track is processed, or null to leave the sound as it is. */
    val sound: SoundTrack? = null,
) {
    /** A preset applied to an edit: the edit and the choices for it, and what could not be done, for the user. */
    data class Applied(val draft: Draft, val export: ExportChoices, val problems: List<String>)

    /** [main] is the main video of [draft]. The name of the result is left to the caller. */
    fun applyTo(draft: Draft, main: Footage): Applied {
        val problems = mutableListOf<String>()
        val lut = picture.grade.lut?.takeIf { it.file.exists() }
        if (lut == null) picture.grade.lut?.let { problems += "The color look ${it.label} is not there any more, so it is left out." }
        val videos = draft.timeline.segments.map { it.source }.distinct()
        if (picture.deinterlaced && videos.none { it.info.interlaced }) problems += "Deinterlacing has nothing to do, as no video is interlaced."
        var cropsLost = false
        var new = draft.withEffects(draft.timeline.all) { segment ->
            val old = segment.effects
            // A crop counts in the turned picture, so it has no meaning after another turn.
            val turns = old.turn != picture.turn
            if (turns && (old.crop != null || old.zoom != null)) cropsLost = true
            old.copy(
                turn = picture.turn, mirrored = picture.mirrored, flipped = picture.flipped, grade = picture.grade.copy(lut = lut),
                denoise = picture.denoise, sharpen = picture.sharpen, deinterlaced = picture.deinterlaced,
                crop = old.crop.takeUnless { turns }, zoom = old.zoom.takeUnless { turns },
            )
        }.copy(canvas = canvas, rate = rate, sdr = sdr)
        if (cropsLost) problems += "The crop is left out, as the preset turns the picture."
        sound?.let { wanted ->
            if (new.soundTracks(main).isEmpty()) problems += "There is no sound, so the preset's audio settings do nothing."
            else new = new.withSound(main) { tracks -> tracks.map { it.processedLike(wanted, problems) } }
        }
        return Applied(new, export.copy(name = null), problems.distinct())
    }

    fun toJson(): JSONObject = JSONObject().put("name", name).put("reencodes", reencodes).put("pattern", pattern)
        .put("export", with(Project) { export.copy(name = null).toJson() })
        .put("picture", picture.toJson())
        .put("canvas", canvas?.let { JSONObject().put("width", it.width).put("height", it.height) })
        .put("rate", rate?.toString())
        .put("sdr", sdr)
        .put("sound", sound?.let { JSONObject().apply { with(Project) { write(ProjectTrack(null, it)) } } })

    companion object {
        /** The settings of [draft] and [export]. The picture's settings are those of its first segment. */
        fun of(name: String, pattern: String, draft: Draft, main: Footage, export: ExportChoices, reencodes: Boolean): Preset {
            val picture = lookOf(draft.timeline.segments.first().effects)
            val sound = draft.sound?.let { draft.soundTracks(main).firstOrNull() }?.let(::processingOf)
            return Preset(
                name, reencodes || !picture.isNone || draft.canvas != null || draft.rate != null || draft.sdr,
                export.copy(name = null), pattern, picture, draft.canvas, draft.rate, draft.sdr, sound,
            )
        }

        private fun lookOf(e: Effects) = Effects(
            turn = e.turn, mirrored = e.mirrored, flipped = e.flipped, grade = e.grade,
            denoise = e.denoise, sharpen = e.sharpen, deinterlaced = e.deinterlaced,
        )

        /** Null if the track is not processed. Which channel goes where depends on the video, so that is not kept. */
        private fun processingOf(t: SoundTrack): SoundTrack? {
            val kept = SoundTrack(
                SoundFrom.Videos(0), level = if (t.level is Level.Normalized) Level.Normalized() else t.level,
                rate = t.rate, channels = t.channels as? Channels.Mix ?: Channels.Same, encoding = t.encoding, shape = t.shape,
            )
            return kept.takeUnless { it == SoundTrack(SoundFrom.Videos(0)) }
        }

        private fun SoundTrack.processedLike(wanted: SoundTrack, problems: MutableList<String>): SoundTrack = try {
            copy(
                level = if (wanted.level is Level.Normalized && level is Level.Normalized) level else wanted.level,
                rate = wanted.rate, channels = wanted.channels, encoding = wanted.encoding, shape = wanted.shape,
            )
        } catch (_: IllegalArgumentException) {
            problems += "The preset's audio settings do not fit a track, so it stays as it is."
            this
        }

        /** Throws [JSONException] or [IllegalArgumentException] if that is no preset. */
        fun fromJson(json: JSONObject): Preset = Preset(
            json.getString("name"), json.getBoolean("reencodes"),
            with(Project) { json.getJSONObject("export").toExportChoices() },
            json.getString("pattern"),
            lookOf(Effects.fromJson(json.getJSONObject("picture"))),
            json.optJSONObject("canvas")?.run { PictureSize(getInt("width"), getInt("height")) },
            if (json.has("rate")) FrameRate.read(json.getString("rate")) ?: throw JSONException("unknown rate") else null,
            json.getBoolean("sdr"),
            json.optJSONObject("sound")?.let { with(Project) { it.readTrack().settings } },
        )
    }
}
