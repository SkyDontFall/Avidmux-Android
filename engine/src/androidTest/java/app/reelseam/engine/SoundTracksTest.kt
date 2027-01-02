// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The audio settings of an edit, in files that this phone made. */
class SoundTracksTest {
    private val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
    private val own = SoundTrack(SoundFrom.Videos(0))
    private val aac = Encoding(SoundCodec.Aac)

    private fun ms(seconds: Double) = "%.1f ms".format(seconds * 1000)

    private fun Edit.isCopied(container: Container) = Exporter.planSound(this, container).map { it.format == null }

    private fun packets(segments: List<Segment>) =
        segments.flatMap { Native.videoPacketHashes((it.source as VideoSource).handle, it.frames.first, it.frames.last).asList() }.toLongArray()

    private fun List<Long>.isRunOf(all: List<Long>) = all.windowed(size).any { it == this }

    // The scenario that ends the phase

    /** 24 segments from two videos. With whole groups the picture can be copied. Shifts need room at both ends of a video. */
    private fun many(a: VideoSource, b: VideoSource, groups: Boolean, room: Boolean) = List(24) { i ->
        val s = if (i % 3 == 1) b else a
        if (groups) {
            val starts = (0..s.index.lastFrame).filter { s.index.canJoinAt(it) }
            val margin = if (room) 1 else 0
            val first = starts[margin + (i * 5 + i / 4) % (starts.size - 2 * margin)]
            Segment(s, first..s.index.copyEndFrom(first)!!)
        } else {
            val margin = if (room) 15 else 0
            val first = margin + (i * 37 + 11) % (s.index.count - 2 * margin - 45)
            Segment(s, first..first + 28 + i % 11)
        }
    }

    private fun manySegments(mode: ExportMode) {
        Clips.open("pairs/h264_first.mp4").use { a ->
            Clips.open("pairs/h264_same.mp4").use { b ->
                // Re-encoding converts the sound if it comes from several videos, so copied sound needs a run with one.
                val runs = if (mode == ExportMode.Copy) listOf(b) else listOf(b, a)
                for (second in runs) for (shift in listOf(0, 300, -450)) for (container in USUAL) {
                    val name = "$mode, ${if (second === a) "one video" else "two videos"}, ${container.label}, $shift ms"
                    val copies = mode == ExportMode.Copy || second === a
                    val segments = many(a, second, mode == ExportMode.Copy, shift != 0)
                    val moved = own.copy(shiftMs = shift)
                    val edit = Edit(a, segments, mode, tracks = listOf(moved, moved.copy(encoding = aac), own))
                    assertEquals(name, listOf(copies, false, copies), edit.isCopied(container))
                    exported(edit, container) { out, file ->
                        assertEquals("$name frames", segments.flatMap { s -> s.frames.map { if (s.source == b) it + 1000 else it } }, out.codes(0..out.index.lastFrame))
                        if (mode == ExportMode.Copy) assertArrayEquals("$name packets", packets(segments), Native.videoPacketHashes(out.handle, 0, out.index.lastFrame))
                        val known = listOf(a, b).flatMap { Native.audioPacketHashes(it.handle, 0).asList() }.toSet()
                        if (copies) assertTrue("$name: copied sound was changed", Native.audioPacketHashes(out.handle, 0).all { it in known })
                        val by = shift / 1e3
                        val copied = checkBeeps("$name copied", segments, beepsIn(out.sound(0), RATE), if (copies) 0.05 else 0.005, by)
                        val converted = checkBeeps("$name converted", segments, beepsIn(out.sound(1), RATE), 0.005, by)
                        checkBeeps("$name not shifted", segments, beepsIn(out.sound(2), RATE), if (copies) 0.05 else 0.005)
                        val phone = (0..1).map { checkBeeps("$name, phone's decoder, track $it", segments, phoneSound(file, it).beeps, 0.05, by) }
                        val times = phoneDecodes(file)
                        assertEquals("$name: frames from the phone's decoder", out.index.count, times.size)
                        assertEquals("$name: order", times.sorted(), times)
                        println("$name: ${if (copies) "copied" else "converted too"} ${ms(copied)}, converted ${ms(converted)}; by the phone's decoder ${ms(phone[0])}, ${ms(phone[1])}")
                    }
                }
            }
        }
    }

    @Test fun manyShiftedSegmentsWithThePictureCopied() = manySegments(ExportMode.Copy)
    @Test fun manyShiftedSegmentsWithThePictureReencoded() = manySegments(ExportMode.Reencode)

    @Test
    fun aShiftedCopyHasTheSourcesPackets() {
        Clips.open("h264_bf.mp4").use { source ->
            val part = source.index.snapForCopy(50..90)!!
            val all = Native.audioPacketHashes(source.handle, 0).asList()
            for (shift in listOf(0, 500, -700)) {
                val edit = Edit(source, listOf(Segment(source, part)), ExportMode.Copy, tracks = listOf(own.copy(shiftMs = shift)))
                assertEquals("$shift", listOf(true), edit.isCopied(Container.Mp4))
                exported(edit, Container.Mp4) { out, _ ->
                    assertTrue("$shift: the packets are not a run of the source's", Native.audioPacketHashes(out.handle, 0).asList().isRunOf(all))
                }
            }
        }
    }

    // Tracks

    @Test
    fun orderLanguagesAndDefaultTrack() {
        Clips.open("sounds/languages.mkv").use { source ->
            val tracks = listOf(
                SoundTrack(SoundFrom.Videos(2), "fra"), SoundTrack(SoundFrom.Videos(0), "eng", isDefault = true), SoundTrack(SoundFrom.Videos(2), "jpn"),
            )
            for (mode in ExportMode.entries) for (container in USUAL + Container.Mov) {
                val name = "$mode to ${container.label}"
                val edit = Edit(source, listOf(source.whole()), mode, tracks = tracks)
                assertEquals(name, listOf(true, true, true), edit.isCopied(container))
                exported(edit, container) { out, file ->
                    assertEquals(name, listOf("fra", "eng", "jpn"), out.info.audio.map { it.language })
                    assertEquals(name, listOf(false, true, false), out.info.audio.map { it.isDefault })
                    for ((i, from) in listOf(2, 0, 2).withIndex()) assertTrue(
                        "$name: track $i is another one",
                        Native.audioPacketHashes(out.handle, i).asList().isRunOf(Native.audioPacketHashes(source.handle, from).asList()),
                    )
                    for (i in 0..2) assertNotNull("$name track $i", phoneSound(file, i).samples)
                }
                exported(edit.copy(tracks = emptyList()), container) { out, _ -> assertEquals(name, 0, out.info.audio.size) }
            }
        }
    }

    // Kinds of sound

    private val mimes = mapOf(
        SoundCodec.Aac to "audio/mp4a-latm", SoundCodec.Ac3 to "audio/ac3", SoundCodec.Flac to "audio/flac",
        SoundCodec.Pcm to "audio/raw", SoundCodec.Opus to "audio/opus", SoundCodec.Mp3 to "audio/mpeg",
    )

    /** Every pair the app offers: complete for FFmpeg, found by Android's reader and played by its decoder if there is one. */
    @Test
    fun everyOfferedKindOfSound() {
        for (container in Container.entries.filter { !it.isRaw }) Clips.open(if (container == Container.Mpg) "mpeg2.mpg" else "h264_bf.mp4").use { source ->
            val segments = listOf(Segment(source, source.index.snapForCopy(60..110)!!))
            for (codec in Exporter.codecsFor(container))
                for (channels in Channels.COUNTS.filter { it <= codec.maxChannels }) {
                    val name = "${codec.label} in ${container.label}, ${Channels.label(channels)}"
                    val edit = Edit(source, segments, ExportMode.Copy, tracks = listOf(own.copy(channels = Channels.Mix(channels), encoding = Encoding(codec))))
                    exported(edit, container) { out, file ->
                        assertArrayEquals("$name packets", packets(segments), Native.videoPacketHashes(out.handle, 0, out.index.lastFrame))
                        assertEquals(name, channels, out.info.audio.single().channels)
                        val error = checkBeeps(name, segments, beepsIn(out.sound(0), RATE), 0.005)
                        // Android reads no FLV files at all.
                        val phone = if (container == Container.Flv) null else phoneSound(file)
                        val planned = Exporter.planSound(edit, container).single()
                        assertEquals(name, container == Container.Mov && codec == SoundCodec.Pcm && channels > 2, planned.reason != null)
                        if (phone != null) assertEquals(name, mimes[planned.format!!.codec], phone.mime)
                        val heard = phone?.samples?.let { checkBeeps("$name, phone's decoder", segments, phone.beepsAfter(phonePictureStart(file)), 0.05) }
                        println("$name: ${ms(error)}, by the phone's decoder ${heard?.let(::ms) ?: "nothing, it has none"}")
                    }
                }
        }
    }

    /** Not a requirement, but what decides whether the app may offer them: the other kinds of sound. */
    @Test
    fun whatThisPhoneReadsOfTheOthers() {
        Clips.open("h264_bf.mp4").use { source ->
            val edit = Edit(source, listOf(source.whole()), ExportMode.Copy, tracks = listOf(own))
            for (container in Container.entries.filter { !it.isRaw && it != Container.Mpg }) for (codec in SoundCodec.entries - Exporter.codecsFor(container).toSet()) {
                val track = own.copy(encoding = Encoding(codec))
                val plan = PlannedTrack(track, source.info.audio[0], track.formatFor(source.info.audio[0]))
                val file = File.createTempFile("out", "." + container.extension, cache)
                val result = runCatching {
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE).use { fd ->
                        val none = emptyArray<String>()
                        edit.flat(listOf(plan)).run {
                            Native.exportCopy(
                                sources, ranges, start, longs, ints, gains, languages, 0, 0, 0, none, false, longArrayOf(), none,
                                longArrayOf(), intArrayOf(), none, container.ordinal, fd.fd, null,
                            )
                        }
                    }
                    val phone = phoneSound(file)
                    "${phone.mime}, " + (phone.samples?.let { "worst error " + ms(checkBeeps(codec.label, edit.segments, phone.beeps, 0.05)) } ?: "no decoder")
                }
                file.delete()
                println("${codec.label} in ${container.label}: ${result.getOrElse { "FAILS: $it" }}")
            }
        }
    }

    // Processing. The results are WAV files, read here without the engine.

    private class Wav(val rate: Int, val channels: List<FloatArray>) {
        val peakDb get() = 20 * log10(channels.maxOf { c -> c.maxOf { abs(it) } }.toDouble())
    }

    private fun wavOf(edit: Edit, track: Int = 0): Wav {
        assertEquals(SoundContainer.Wav, Exporter.planSoundFile(edit, track).second)
        return soundFile(edit, track) { file ->
            val b = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            var at = 12
            var channels = 0
            var rate = 0
            var bytes = 0
            while (true) {
                val id = String(b.array(), at, 4, Charsets.US_ASCII)
                val size = b.getInt(at + 4)
                if (id == "fmt ") {
                    channels = b.getShort(at + 10).toInt()
                    rate = b.getInt(at + 12)
                    bytes = b.getShort(at + 22) / 8
                }
                if (id == "data") {
                    val n = size / bytes / channels
                    return@soundFile Wav(rate, List(channels) { c ->
                        FloatArray(n) { i ->
                            val p = at + 8 + (i * channels + c) * bytes
                            if (bytes == 2) b.getShort(p) / 32768f else ((b.get(p + 2).toInt() shl 16) or (b.getShort(p).toInt() and 0xFFFF)) / 8388608f
                        }
                    })
                }
                at += 8 + size + size % 2
            }
            @Suppress("UNREACHABLE_CODE") error("no samples")
        }
    }

    private fun <T> soundFile(edit: Edit, track: Int, progress: Progress? = null, use: (File) -> T): T {
        val file = File.createTempFile("sound", "." + Exporter.planSoundFile(edit, track).second.extension, cache)
        try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE).use { Exporter.exportSound(edit, track, it, progress) }
            return use(file)
        } finally {
            file.delete()
        }
    }

    private val pcm = Encoding(SoundCodec.Pcm, bits = 24)

    private fun only(source: VideoSource, track: SoundTrack) = Edit(source, listOf(source.whole()), ExportMode.Copy, tracks = listOf(track))

    @Test
    fun gainAndNormalizing() {
        for (clip in listOf("quiet", "loud")) Clips.open("sounds/$clip.mp4").use { source ->
            val before = wavOf(only(source, own.copy(encoding = pcm))).peakDb
            for (gain in listOf(-30.0, -6.0) + if (clip == "quiet") listOf(12.0, 30.0) else emptyList()) {
                val after = wavOf(only(source, own.copy(encoding = pcm, level = Level.Gain(gain)))).peakDb
                assertEquals("$clip by $gain dB", gain, after - before, 0.05)
            }
            val edit = only(source, own.copy(encoding = pcm, level = Level.Normalized()))
            assertEquals(clip, -1.0, wavOf(edit).peakDb, 0.05)
            val normalized = edit.copy(tracks = listOf(own.copy(encoding = aac, level = Level.Normalized())))
            exported(normalized, Container.Mp4) { out, _ ->
                val peak = 20 * log10(out.sound(0).maxOf { abs(it) }.toDouble())
                println("$clip: normalized AAC peaks at %.2f dBFS".format(peak))
                assertEquals(clip, -1.0, peak, 1.0)
            }
        }
        Clips.open("noaudio.mp4").use { assertNull(Exporter.measure(only(it, own), own).db) }
    }

    @Test
    fun sampleRates() {
        Clips.open("h264_bf.mp4").use { source ->
            for (rate in SoundTrack.RATES) {
                val wav = wavOf(only(source, own.copy(encoding = pcm, rate = rate)))
                assertEquals(rate, wav.rate)
                checkBeeps("$rate Hz", listOf(source.whole()), beepsIn(wav.channels[0], rate), 0.005)
            }
        }
    }

    private fun Wav.tone(channel: Int, hz: Int): Double {
        val a = rate / 2
        val b = rate * 7 / 2
        var re = 0.0
        var im = 0.0
        for (i in a until b) {
            val w = 2 * PI * hz * i / rate
            val v = channels[channel][i] * (0.5 - 0.5 * cos(2 * PI * (i - a) / (b - a)))
            re += v * cos(w)
            im += v * sin(w)
        }
        return 4 * hypot(re, im) / (b - a) / 0.2
    }

    /** Each input channel has a tone of its own. */
    @Test
    fun mixingAndRemappingChannels() {
        val h = sqrt(0.5)
        val stereo = 1 / (1 + 2 * h)
        val mono = 1 / (2 * h + 2)
        val cases = listOf(
            Channels.Mix(2) to listOf(listOf(stereo, 0.0, h * stereo, 0.0, h * stereo, 0.0), listOf(0.0, stereo, h * stereo, 0.0, 0.0, h * stereo)),
            Channels.Mix(1) to listOf(listOf(h * mono, h * mono, mono, 0.0, mono / 2, mono / 2)),
            Channels.Map(listOf(1, 0, null, 3, 5, 4)) to listOf(1, 0, null, 3, 5, 4).map { from -> List(6) { if (it == from) 1.0 else 0.0 } },
            Channels.Map(listOf(4, null)) to listOf(List(6) { if (it == 4) 1.0 else 0.0 }, List(6) { 0.0 }),
        )
        for (clip in listOf("surround.mp4", "surround.mkv")) Clips.open("sounds/$clip").use { source ->
            for ((channels, wanted) in cases) {
                val wav = wavOf(only(source, own.copy(encoding = pcm, channels = channels)))
                assertEquals("$clip $channels", wanted.size, wav.channels.size)
                for (c in wanted.indices) for ((i, hz) in listOf(400, 600, 800, 60, 1000, 1200).withIndex())
                    assertEquals("$clip $channels: input $i in output $c", wanted[c][i], wav.tone(c, hz), 0.03)
            }
        }
    }

    /** What the player gets is what an export has before encoding, wherever playing starts. */
    @Test
    fun playingAndExportingHaveTheSameSamples() {
        Clips.open("h264_bf.mp4").use { a ->
            Clips.open("insert.mp4").use { b ->
                Clips.openSound("sounds/beep.mp3").use { file ->
                    val segments = listOf(Segment(a, 13..61), Segment(b, 5..50), Segment(a, 0..99))
                    val plain = Encoding(SoundCodec.Pcm, bits = 16)
                    for (track in listOf(
                        own.copy(encoding = plain, shiftMs = 120), own.copy(encoding = plain, rate = 44100, level = Level.Gain(-6.0)),
                        SoundTrack(SoundFrom.Added(file), encoding = plain, shiftMs = -200),
                    )) {
                        val edit = Edit(a, segments, ExportMode.Reencode, tracks = listOf(track))
                        val wav = wavOf(edit)
                        SoundReader(edit, track).use { reader ->
                            assertEquals(wav.rate, reader.rate)
                            val out = ShortArray(5000 * reader.channels)
                            for (first in listOf(0, 90_001, 40_000, 123_456)) {
                                reader.read(first.toLong(), out, 5000)
                                for (c in wav.channels.indices) for (i in 0 until 5000) assertEquals(
                                    "$track: sample ${first + i}", wav.channels[c][first + i] * 32768, out[i * reader.channels + c].toFloat(), 1.01f,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    /** The signal of `noises` in sound_test.cpp: a buzz with the strong parts of a vowel, in syllables, with a steady hiss. Before second 1 and after second 6, only the hiss. */
    private fun noisyVoice(): File {
        val random = java.util.Random(5)
        val samples = ByteBuffer.allocate(44 + 9 * 48000 * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.put("RIFF".toByteArray()).putInt(samples.capacity() - 8).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
        samples.putInt(48000).putInt(96000).putShort(2).putShort(16).put("data".toByteArray()).putInt(samples.capacity() - 44)
        for (i in 0 until 9 * 48000) {
            val t = i / 48e3
            val phase = 2 * PI * (130 * t + 1.5 * sin(2 * PI * 1.3 * t))
            fun near(k: Int, hz: Int, width: Double) = ((130 * k - hz) / width).let { kotlin.math.exp(-it * it) }
            val voice = if (t < 1 || t > 6) 0.0 else (1 until 30).sumOf { k -> sin(k * phase) * (near(k, 600, 250.0) + 0.5 * near(k, 1500, 300.0) + 0.05 / k) }
            samples.putShort(((0.12 * voice * maxOf(0.0, sin(2 * PI * 3 * t)) + 0.02 * random.nextGaussian()) * 32767).toInt().coerceIn(-32768, 32767).toShort())
        }
        return File.createTempFile("noisy", ".wav", cache).apply { writeBytes(samples.array()) }
    }

    /** Steady noise goes, the voice and the length stay, and ten minutes of stereo take at most 0.1 s more for each second. Without it, sound is still copied. */
    @Test
    fun noiseRemoval() {
        NoiseModel.from(InstrumentationRegistry.getInstrumentation().targetContext)
        fun edit(source: VideoSource, sound: SoundSource, noise: Int, encoding: Encoding? = pcm) =
            only(source, SoundTrack(SoundFrom.Added(sound), encoding = encoding, shape = SoundShape(noise = noise)))
        Clips.open("sounds/long.mp4").use { source ->
            val file = noisyVoice()
            Clips.openSound(file).use { voice ->
                val (before, after) = listOf(0, 100).map { noise ->
                    wavOf(Edit(source, listOf(Segment(source, 0..224)), ExportMode.Copy, tracks = edit(source, voice, noise).tracks))
                }
                assertEquals(before.channels.map { it.size }, after.channels.map { it.size })
                fun changed(from: Double, to: Double): Double {
                    fun power(w: Wav) = (w.rate * from).toInt().until((w.rate * to).toInt()).sumOf { w.channels[0][it].toDouble().let { v -> v * v } }
                    return 10 * log10((power(after) + 1e-12) / power(before))
                }
                val noise = changed(7.0, 8.5)
                val kept = changed(2.0, 6.0)
                println("noise removal: noise %.1f dB, voice %.1f dB".format(noise, kept))
                assertTrue("the noise changed by only $noise dB", noise < -15)
                assertEquals("the voice", 0.0, kept, 3.0)
            }
            file.delete()
            Clips.openSound("sounds/vbr.mp3").use { stereo ->
                assertEquals(listOf(true), edit(source, stereo, 0, null).isCopied(Container.Mp4))
                assertEquals(listOf(false), edit(source, stereo, 1, null).isCopied(Container.Mp4))
                val seconds = edit(source, stereo, 0).durationUs / 1e6
                val (without, with) = listOf(0, 100).map { noise ->
                    val start = System.nanoTime()
                    soundFile(edit(source, stereo, noise), 0) { (System.nanoTime() - start) / 1e9 }
                }
                println("noise removal: %.0f s of stereo took %.1f s without, %.1f s with it".format(seconds, without, with))
                assertTrue("${with - without} s more for $seconds s", with - without < 0.1 * seconds)
            }
        }
    }

    // Added files

    private val files = listOf(
        "beep.mp3", "beep.aac", "beep.m4a", "beep.flac", "beep.wav", "beep24.wav", "beep.ogg", "beep.ac3", "beep.eac3", "beep.mka", "vorbis.ogg",
    )

    /** Files of raw packets cannot say how much their encoder put in front. */
    private fun hiddenDelay(name: String) = when (name) { "beep.ac3", "beep.eac3" -> 256 / 48e3; "beep.aac" -> 1024 / 48e3; else -> 0.0 }

    /** They start with the edited video and run on across its cuts. */
    @Test
    fun addedFilesRunOnAcrossCuts() {
        Clips.open("h264_bf.mp4").use { source ->
            val g = source.index.snapForCopy(60..70)!!
            val segments = listOf(Segment(source, g), Segment(source, g), Segment(source, g))
            val length = segments.sumOf { it.durationUs } / 1e6
            for (name in files) Clips.openSound("sounds/$name").use { file ->
                val copy = SoundTrack(SoundFrom.Added(file))
                val edit = Edit(source, segments, ExportMode.Copy, tracks = listOf(copy, copy.copy(encoding = aac)), startUs = 1_400_000)
                exported(edit, Container.Mkv) { out, _ ->
                    for (t in 0..1) {
                        val beeps = beepsIn(out.sound(t), RATE)
                        val wanted = generateSequence(2) { it + 1 }.map { it - 1.4 + hiddenDelay(name) }.takeWhile { it < length - 0.15 }.toList()
                        for (w in wanted) {
                            val error = beeps.minOfOrNull { abs(it - w) } ?: 9.0
                            assertTrue("$name track $t: the beep due at $w s is off by ${ms(error)}", error < if (t == 0) 0.05 else 0.005)
                        }
                    }
                }
            }
        }
    }

    /** Almost 11 minutes with an MP3 file whose bitrate changes all the time. */
    @Test
    fun aLongFileWithChangingBitrateStaysInSync() {
        Clips.open("sounds/long.mp4").use { source ->
            Clips.openSound("sounds/vbr.mp3").use { file ->
                val copy = SoundTrack(SoundFrom.Added(file))
                val edit = Edit(source, listOf(source.whole()), ExportMode.Copy, tracks = listOf(copy, copy.copy(encoding = aac)))
                assertEquals(listOf(true, false), edit.isCopied(Container.Mp4))
                exported(edit, Container.Mp4) { out, _ ->
                    for (t in 0..1) {
                        // A low rate is enough for beeps and saves memory.
                        val beeps = beepsIn(out.sound(t, 8000), 8000)
                        val error = checkBeeps("track $t", edit.segments, beeps, if (t == 0) 0.05 else 0.005)
                        println("vbr.mp3 ${if (t == 0) "copied" else "converted"}: ${ms(error)} at worst over ${beeps.size} beeps")
                        assertTrue("the last beep is at ${beeps.last()}", beeps.last() > 638)
                    }
                }
            }
        }
    }

    // Sound alone

    /** Every kind of file has the right length and opens in Android's reader, except those the app warns about. */
    @Test
    fun soundFiles() {
        Clips.open("h264_bf.mp4").use { source ->
            val segments = listOf(Segment(source, 33..121))
            fun check(name: String, edit: Edit) = soundFile(edit, 0) { file ->
                val length = edit.durationUs / 1e6
                Clips.openSound(file).use { assertEquals("$name length", length, it.durationUs / 1e6, 0.06) }
                if (!Exporter.planSoundFile(edit, 0).second.opensInAndroid) {
                    println("$name: not for Android's reader, which says ${runCatching { phoneSound(file) }.exceptionOrNull()}")
                    return@soundFile
                }
                val phone = phoneSound(file)
                if (phone.durationUs > 0) assertEquals("$name length for Android", length, phone.durationUs / 1e6, 0.1)
                val samples = phone.samples
                if (samples != null) assertEquals("$name decoded length", length, samples.size.toDouble() / phone.rate, 0.1)
                println("$name: ${phone.mime}, ${phone.durationUs / 1000} ms, ${if (samples == null) "no decoder" else "decoded"}")
            }
            for (codec in SoundCodec.entries) check(codec.label, Edit(source, segments, ExportMode.Copy, tracks = listOf(own.copy(encoding = Encoding(codec)))))
            check("copied AAC", Edit(source, segments, ExportMode.Copy, tracks = listOf(own)))
            for (name in files) Clips.openSound("sounds/$name").use { file ->
                val edit = Edit(source, segments, ExportMode.Copy, tracks = listOf(SoundTrack(SoundFrom.Added(file))), startUs = 1_320_000)
                assertNull(name, Exporter.planSoundFile(edit, 0).first.format)
                check("$name copied", edit)
            }
            Clips.openSound("sounds/silence.flac").use { file ->
                check("silent FLAC copied", Edit(source, segments, ExportMode.Copy, tracks = listOf(SoundTrack(SoundFrom.Added(file)))))
            }
        }
    }

    @Test
    fun soundFilesCanBeCancelled() {
        Clips.open("sounds/long.mp4").use { source ->
            val edit = only(source, own.copy(encoding = Encoding(SoundCodec.Opus)))
            assertThrows(CancellationException::class.java) { soundFile(edit, 0, { it < 0.2 }) { } }
            assertThrows(CancellationException::class.java) { Exporter.measure(edit, own) { it < 0.2 } }
        }
    }
}
