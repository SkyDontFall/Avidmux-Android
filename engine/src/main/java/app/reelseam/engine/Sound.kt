// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import kotlin.math.abs

/** An audio track of a file. [bitrate] and [bits] per sample are 0 where they are unknown or have no meaning. */
data class AudioTrack(
    val codec: String, val channels: Int, val sampleRate: Int, val language: String,
    val layout: String = "", val bitrate: Long = 0, val bits: Int = 0, val isDefault: Boolean = false,
    val name: String = "",
)

/** An audio file that edits refer to. Edit operations need no more than this, so tests can do without files. */
interface AddedSound {
    val tracks: List<AudioTrack>
    /** Of the longest track, without what encoders add at both ends. */
    val durationUs: Long
}

/** Where an output track gets its sound. */
sealed interface SoundFrom {
    val track: Int

    /** This audio track of the videos on the timeline. It is cut and moved with them. */
    data class Videos(override val track: Int) : SoundFrom
    /** An added file. It starts with the edited video and runs on across cuts. */
    data class Added(val file: AddedSound, override val track: Int = 0) : SoundFrom
    /** The sound of a layer that starts at [startUs] of the edit. Only [Edit.soundTracks] makes these, a [Draft] never has them. */
    data class Layer(val segment: Segment, val startUs: Long, override val track: Int) : SoundFrom
}

/** The highest peak found in [part], which begins at [startUs] of the edit, in dBFS. Null means there is only silence. */
data class Peak(val db: Double?, val part: List<Segment>, val startUs: Long = 0)

sealed interface Level {
    val gainDb: Double

    data class Gain(override val gainDb: Double) : Level {
        init {
            require(gainDb in -MAX_DB..MAX_DB) { "bad gain $gainDb" }
        }
    }

    /** As loud as possible with peaks at [NORMAL_DB]. [measured] is null until the peak has been looked for. */
    data class Normalized(val measured: Peak? = null) : Level {
        override val gainDb: Double get() = measured?.db?.let { NORMAL_DB - it } ?: 0.0
    }

    companion object {
        const val MAX_DB = 30.0
        const val NORMAL_DB = -1.0
        val None = Gain(0.0)
    }
}

/** What happens to the channels. */
sealed interface Channels {
    /** Those of the source. More than 6 become stereo. */
    data object Same : Channels
    /** Mixed with the usual coefficients to mono, stereo or 5.1. */
    data class Mix(val count: Int) : Channels {
        init {
            require(count in COUNTS) { "bad number of channels $count" }
        }
    }
    /** The input channel for each output channel; null is silence. */
    data class Map(val inputs: List<Int?>) : Channels {
        init {
            require(inputs.size in COUNTS && inputs.all { it == null || it in 0..<MAX_INPUTS }) { "bad channels $inputs" }
        }
    }

    companion object {
        val COUNTS = listOf(1, 2, 6)
        const val MAX_INPUTS = 64

        /** The names of the channels of an output with this many. */
        fun names(count: Int): List<String> = when (count) {
            1 -> listOf("Mono")
            2 -> listOf("Left", "Right")
            6 -> listOf("Front left", "Front right", "Center", "Bass (LFE)", "Back left", "Back right")
            else -> List(count) { "Channel ${it + 1}" }
        }
        fun label(count: Int): String = when (count) { 1 -> "mono"; 2 -> "stereo"; 6 -> "5.1"; else -> "$count channels" }
    }
}

/** What sound can be converted to. The order matches the native enum, in which copying comes first. */
enum class SoundCodec(
    val label: String,
    /** Null where any rate goes. */
    private val rates: Set<Int>?,
    val maxChannels: Int,
    /** In kbit/s, empty where nothing is lost. */
    private val bitrates: List<Int>,
) {
    Aac("AAC", setOf(8000, 11025, 12000, 16000, 22050, 24000, 32000, 44100, 48000, 64000, 88200, 96000), 6,
        listOf(64, 96, 128, 160, 192, 256, 320, 384, 448, 576, 768, 960)),
    Ac3("AC3", setOf(32000, 44100, 48000), 6, listOf(64, 96, 128, 192, 256, 320, 384, 448, 640)),
    Flac("FLAC", null, 6, emptyList()),
    Pcm("PCM", null, 6, emptyList()),
    Opus("Opus", setOf(48000), 6, listOf(48, 64, 96, 128, 160, 192, 256, 320, 384, 510)),
    Mp3("MP3", setOf(32000, 44100, 48000), 2, listOf(64, 96, 128, 160, 192, 256, 320));

    val isLossless: Boolean get() = bitrates.isEmpty()
    fun takesRate(rate: Int): Boolean = rates == null || rate in rates
    /** The lowest rate possible that loses nothing, or else the highest one. */
    fun nearestRate(rate: Int): Int = if (takesRate(rate)) rate else rates!!.filter { it > rate }.minOrNull() ?: rates.max()

    /** The bitrates that make sense for this many channels, in kbit/s. */
    fun bitratesFor(channels: Int, rate: Int): List<Int> = bitrates.filter {
        when (this) {
            // A block of 1024 samples may take up to 6144 bits per channel.
            Aac -> it <= channels * 6 * rate / 1000 && it >= 32 * channels && it <= 256 * channels
            Opus -> it >= 24 * channels && it <= 256 * channels
            else -> it >= 32 * channels || it == bitrates.last()
        }
    }

    /** [source] is the bitrate of the sound to convert, or 0. */
    fun defaultBitrate(channels: Int, rate: Int, source: Long): Int = when (this) {
        Aac -> (source / 1000).coerceIn(96L * channels, 160L * channels).toInt().coerceAtMost(channels * 6 * rate / 1000)
        Ac3 -> when { channels == 1 -> 96; channels == 2 -> 192; channels <= 4 -> 384; else -> 448 }
        Opus -> when { channels == 1 -> 96; channels == 2 -> 160; else -> 64 * channels }
        Mp3 -> if (channels == 1) 128 else 192
        Flac, Pcm -> 0
    }
}

/** What to convert a track to. Null stands for a default that suits the sound. */
data class Encoding(val codec: SoundCodec, val kbps: Int? = null, val bits: Int? = null) {
    init {
        require(kbps == null || !codec.isLossless && kbps in 8..2000) { "bad bitrate $kbps" }
        require(bits == null || codec.isLossless && bits in BITS) { "bad sample size $bits" }
    }

    companion object {
        val BITS = listOf(16, 24)
    }
}

/** How strongly loud and quiet parts are brought together. The numbers behind each are in shaper.cpp and in the brief. */
enum class Compression(val label: String) { Off("Off"), Light("Light"), Medium("Medium"), Strong("Strong") }

/**
 * How much of its noise is taken out in percent, pitch in semitones, bands in dB, and compression, in this order. They come before the level,
 * so normalizing measures after them.
 * Another pitch keeps the length.
 */
data class SoundShape(
    val compression: Compression = Compression.Off, val bassDb: Int = 0, val middleDb: Int = 0, val trebleDb: Int = 0, val pitch: Int = 0,
    val noise: Int = 0,
) {
    init {
        require(listOf(bassDb, middleDb, trebleDb).all { it in BAND } && pitch in PITCH && noise in NOISE) { "bad shape $this" }
    }

    val isNone get() = this == NONE

    /** What is changed, for the user. */
    val names: List<String>
        get() = listOfNotNull(
            "noise removal".takeIf { noise != 0 }, "pitch".takeIf { pitch != 0 }, "compression".takeIf { compression != Compression.Off }, "bass".takeIf { bassDb != 0 },
            "middle".takeIf { middleDb != 0 }, "treble".takeIf { trebleDb != 0 },
        )

    companion object {
        val BAND = -12..12
        val PITCH = -12..12
        val NOISE = 0..100
        val NONE = SoundShape()
    }
}

/** A point of the volume curve of a track: a time of the edited video, and a change in dB. */
data class CurvePoint(val atUs: Long, val db: Double) {
    init {
        require(atUs >= 0 && db in LOWEST_DB..HIGHEST_DB) { "bad point $this" }
    }

    companion object {
        const val LOWEST_DB = -40.0
        const val HIGHEST_DB = 12.0
    }
}

/**
 * A track gets quieter by [depthDb] while someone speaks in the sound that it is mixed with, within [attackMs], and is back [releaseMs] after that.
 */
data class Ducking(val depthDb: Int = 12, val attackMs: Int = 200, val releaseMs: Int = 800) {
    init {
        require(depthDb in DEPTH && attackMs in ATTACK_MS && releaseMs in RELEASE_MS) { "bad ducking $this" }
    }

    companion object {
        val DEPTH = 1..40
        val ATTACK_MS = 10..2000
        val RELEASE_MS = 10..5000
    }
}

/** An audio track of the result. Without [encoding] it is copied. */
data class SoundTrack(
    val from: SoundFrom,
    /** Three letters of ISO 639-2. */
    val language: String = UNKNOWN_LANGUAGE,
    val isDefault: Boolean = false,
    /** Positive makes the sound later. */
    val shiftMs: Int = 0,
    val level: Level = Level.None,
    /** Null keeps the source's. */
    val rate: Int? = null,
    val channels: Channels = Channels.Same,
    val encoding: Encoding? = null,
    val shape: SoundShape = SoundShape.NONE,
    /** Only of an added file, in percent. Its pitch stays. The videos' own sound follows the speed of their picture. */
    val tempo: Int = 100,
    /** At the start and the end of the export. */
    val fadeInMs: Int = 0, val fadeOutMs: Int = 0,
    /** In order of time, each time once. Before the first point and after the last one, their value goes on. */
    val curve: List<CurvePoint> = emptyList(),
    /** All tracks that have this make one track of the result, at the place of the first of them and with its language and format. */
    val mixed: Boolean = false,
    val ducking: Ducking? = null,
) {
    init {
        require(from.track >= 0 && language.matches(LANGUAGE) && shiftMs in -MAX_SHIFT_MS..MAX_SHIFT_MS) { "bad track $this" }
        require(tempo in TEMPO && (tempo == 100 || from is SoundFrom.Added)) { "bad tempo $tempo" }
        require(fadeInMs in 0..LONGEST_FADE_MS && fadeOutMs in 0..LONGEST_FADE_MS) { "bad fades $fadeInMs, $fadeOutMs" }
        require(curve.zipWithNext().all { (a, b) -> a.atUs < b.atUs }) { "bad curve $curve" }
        require(rate == null || rate in RATES) { "bad rate $rate" }
        if (encoding != null) require(rate == null || encoding.codec.takesRate(rate)) { "bad rate for ${encoding.codec}" }
        val count = when (channels) { Channels.Same -> 0; is Channels.Mix -> channels.count; is Channels.Map -> channels.inputs.size }
        if (encoding != null) require(count <= encoding.codec.maxChannels) { "too many channels for ${encoding.codec}" }
    }

    /** Whether the settings need the sound to be decoded. Moving it does not. */
    val isProcessed: Boolean
        get() = level != Level.None || rate != null || channels != Channels.Same || !shape.isNone || tempo != 100 || fadeInMs > 0 || fadeOutMs > 0 ||
            curve.isNotEmpty() || mixed || ducking != null

    /** The same in an export of these [segments], whose fades and transitions of the picture can change the videos' own sound. */
    fun isProcessedIn(segments: List<Segment>): Boolean = isProcessed || from is SoundFrom.Videos && segments.any { it.fadesSound || it.transition != null }

    /** Whether the peak still has to be found for an export of [part], which begins at [startUs] of the edit. That decides which part of an added file is heard. */
    fun needsMeasuring(part: List<Segment>, startUs: Long): Boolean =
        level is Level.Normalized && (level.measured?.part != part || from is SoundFrom.Added && level.measured.startUs != startUs)

    companion object {
        const val UNKNOWN_LANGUAGE = "und"
        const val MAX_SHIFT_MS = 24 * 3600 * 1000
        val RATES = listOf(32000, 44100, 48000, 96000)
        val TEMPO = 25..400
        const val LONGEST_FADE_MS = 10_000
        private val LANGUAGE = Regex("[a-z]{3}")

        /** The tracks of a file as they are. */
        fun allOf(tracks: List<AudioTrack>, from: (Int) -> SoundFrom): List<SoundTrack> = tracks.mapIndexed { i, t ->
            SoundTrack(from(i), t.language.takeIf { it.matches(LANGUAGE) } ?: UNKNOWN_LANGUAGE, t.isDefault)
        }
    }
}

/** What a track is converted to, with every choice made. [kbps] and [bits] are 0 where they have no meaning. */
data class SoundFormat(val codec: SoundCodec, val rate: Int, val channels: Int, val kbps: Int, val bits: Int) {
    /** FFmpeg's name for it, as in [AudioTrack.codec]. */
    val codecName: String get() = if (codec == SoundCodec.Pcm) "pcm_s${bits}le" else codec.name.lowercase()
}

/** What this track of a file comes out as when it is converted to [to]. Fills in what the settings leave open. */
fun SoundTrack.formatFor(source: AudioTrack, to: Encoding = encoding ?: Encoding(SoundCodec.Aac)): SoundFormat {
    val codec = to.codec
    val wanted = rate ?: source.sampleRate
    val channels = channelsFor(source).let { if (it <= codec.maxChannels) it else 2 }
    val rate = codec.nearestRate(wanted)
    val kbps = if (codec.isLossless) 0 else {
        val possible = codec.bitratesFor(channels, rate)
        to.kbps?.let { k -> possible.minByOrNull { abs(it - k) } ?: k } ?: codec.defaultBitrate(channels, rate, source.bitrate)
    }
    return SoundFormat(codec, rate, channels, kbps, if (codec.isLossless) to.bits ?: if (source.bits > 16) 24 else 16 else 0)
}

/** How many channels this track has after mixing. */
fun SoundTrack.channelsFor(source: AudioTrack): Int = when (channels) {
    Channels.Same -> if (source.channels <= 6) source.channels else 2
    is Channels.Mix -> channels.count
    is Channels.Map -> channels.inputs.size
}

/** What the file has that this track is made from, given the videos of the export. Null if none of those has sound. */
fun SoundTrack.sourceTrack(main: Footage, segments: List<Segment>): AudioTrack? = when (from) {
    is SoundFrom.Added -> from.file.tracks.getOrNull(from.track)
    is SoundFrom.Layer -> from.segment.source.info.audio[from.track]
    is SoundFrom.Videos -> soundModel(main, segments).run { trackFor(from.track)?.let { info.audio[it] } }
}

// Changes to the list of output tracks. Each returns a new list.

/** With one track changed. A peak measured before no longer counts if the change could move it. */
fun List<SoundTrack>.changed(index: Int, change: (SoundTrack) -> SoundTrack): List<SoundTrack> = mapIndexed { i, old ->
    if (i != index) return@mapIndexed old
    val new = change(old)
    val same = new.from == old.from && new.shiftMs == old.shiftMs && new.rate == old.rate && new.channels == old.channels && new.shape == old.shape &&
        new.tempo == old.tempo
    if (same || new.level !is Level.Normalized) new else new.copy(level = Level.Normalized())
}

/** Without this track. If it was the default one, the first of the others takes its place. */
fun List<SoundTrack>.removed(index: Int): List<SoundTrack> {
    val rest = filterIndexed { i, _ -> i != index }
    return if (this[index].isDefault && rest.none { it.isDefault }) rest.mapIndexed { i, t -> if (i == 0) t.copy(isDefault = true) else t } else rest
}

/** With this track moved to place [to]. */
fun List<SoundTrack>.moved(index: Int, to: Int): List<SoundTrack> = toMutableList().apply { add(to, removeAt(index)) }

/** With a second one of this track after it. */
fun List<SoundTrack>.duplicated(index: Int): List<SoundTrack> = toMutableList().apply { add(index + 1, get(index).copy(isDefault = false)) }

/** With this track as the only default one. */
fun List<SoundTrack>.withDefault(index: Int): List<SoundTrack> = mapIndexed { i, t -> t.copy(isDefault = i == index) }

/** With the tracks of an added file at the end. */
fun List<SoundTrack>.withAdded(file: AddedSound): List<SoundTrack> =
    this + SoundTrack.allOf(file.tracks) { SoundFrom.Added(file, it) }.mapIndexed { i, t -> t.copy(isDefault = isEmpty() && i == 0) }

/** The video that says how many audio tracks there are and what they are like: the main one, unless it is silent. */
fun soundModel(main: Footage, segments: List<Segment>): Footage =
    if (main.info.audio.isNotEmpty()) main else segments.map { it.source }.firstOrNull { it.info.audio.isNotEmpty() } ?: main

/** Which of its audio tracks a video gives for this track number: its last one if it has fewer. Null if it is silent. */
fun Footage.trackFor(track: Int): Int? = if (info.audio.isEmpty()) null else minOf(track, info.audio.lastIndex)

/** Whether a fade of the picture of this segment fades its own sound too. */
val Segment.fadesSound: Boolean get() = effects.fadeIn?.sound == true || effects.fadeOut?.sound == true

/** How quiet silence is, in dBFS, as the user can choose it. */
val SILENCE_LIMITS = -60..-20
const val SILENCE_LIMIT = -40

/** How long silence lasts at least, as the user can choose it. */
val SHORTEST_SILENCES = 300_000L..5_000_000L
const val SHORTEST_SILENCE_US = 1_000_000L

/** What stays of each end of a silent part, so that words are not cut. */
const val KEPT_OF_SILENCE_US = 100_000L
