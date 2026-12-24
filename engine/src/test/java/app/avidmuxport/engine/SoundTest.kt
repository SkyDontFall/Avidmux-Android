// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeSound(private val name: String, count: Int = 1, override val durationUs: Long = 3_000_000) : AddedSound {
    override val tracks = List(count) { AudioTrack("mp3", 2, 44100, "fra") }
    override fun toString() = name
}

/** The audio settings as part of the edit. */
class SoundTest {
    private val two = listOf(AudioTrack("aac", 2, 48000, "eng", isDefault = true), AudioTrack("ac3", 6, 48000, ""))
    private val a = FakeFootage("a", 100, info = FakeFootage.info().copy(audio = two))
    private val silent = FakeFootage("silent", 30, info = FakeFootage.info(audio = 0))
    private val one = FakeFootage("one", 30)
    private val music = FakeSound("music")
    private val start = Draft(Timeline.of(a))
    private val tracks = start.soundTracks(a)

    private fun Draft.change(change: List<SoundTrack>.() -> List<SoundTrack>) = withSound(a) { it.change() }
    private fun List<SoundTrack>.numbers() = map { it.from.track }

    @Test
    fun untouchedTracksFollowTheMainVideo() {
        assertNull(start.sound)
        assertEquals(listOf(SoundTrack(SoundFrom.Videos(0), "eng", true), SoundTrack(SoundFrom.Videos(1), "und", false)), tracks)
        assertEquals("a silent main video takes the tracks of the first other one", 1, Draft(Timeline.of(listOf(silent.whole(), one.whole()))).soundTracks(silent).size)
        assertEquals(emptyList<SoundTrack>(), Draft(Timeline.of(silent)).soundTracks(silent))
        assertNull("a change that changes nothing", start.change { changed(0) { it.copy(shiftMs = 0) } }.sound)
    }

    @Test
    fun clipsWithFewerTracksGiveTheirLastOne() {
        assertEquals(listOf(0, 1, 1), (0..2).map(a::trackFor))
        assertEquals(0, one.trackFor(1))
        assertNull(silent.trackFor(0))
    }

    @Test
    fun removeMoveDuplicateAndDefault() {
        assertEquals(listOf(1), tracks.removed(0).numbers())
        assertTrue("the next one becomes the default", tracks.removed(0)[0].isDefault)
        assertTrue(tracks.removed(1)[0].isDefault)
        assertEquals("no sound at all", emptyList<SoundTrack>(), tracks.removed(0).removed(0))
        assertEquals(listOf(1, 0), tracks.moved(0, 1).numbers())
        assertEquals(listOf(0, 0, 1), tracks.duplicated(0).numbers())
        assertEquals("only one default", listOf(true, false, false), tracks.duplicated(0).map { it.isDefault })
        assertEquals(listOf(false, true), tracks.withDefault(1).map { it.isDefault })
    }

    @Test
    fun addedFilesComeLast() {
        val file = FakeSound("both", 2)
        val with = tracks.withAdded(file)
        assertEquals(listOf(SoundFrom.Added(file, 0), SoundFrom.Added(file, 1)), with.drop(2).map { it.from })
        assertEquals("fra", with[2].language)
        assertEquals(1, with.count { it.isDefault })
        assertTrue("the only sound is the default one", emptyList<SoundTrack>().withAdded(file)[0].isDefault)
    }

    @Test
    fun everySettingIsAnUndoStep() {
        val changes = listOf<(SoundTrack) -> SoundTrack>(
            { it.copy(shiftMs = 200) }, { it.copy(language = "deu") }, { it.copy(level = Level.Gain(-3.0)) }, { it.copy(level = Level.Normalized()) },
            { it.copy(rate = 44100) }, { it.copy(channels = Channels.Mix(1)) }, { it.copy(channels = Channels.Map(listOf(1, null))) },
            { it.copy(encoding = Encoding(SoundCodec.Flac, bits = 24)) },
        )
        var h = History(start)
        for (c in changes) h = h.edit(h.present.change { changed(0, c) })
        h = h.edit(h.present.change { removed(1) })
        assertEquals(changes.size + 1, h.past.size)
        assertFalse(h.present.sameEdit(start))
        val last = h.present
        repeat(h.past.size) { h = h.undo() }
        assertSame(start, h.present)
        repeat(h.future.size) { h = h.redo() }
        assertSame(last, h.present)
        assertThrows(IllegalArgumentException::class.java) { h.look(start) }
    }

    @Test
    fun editsKeepTheSound() {
        val sound = tracks.removed(0)
        val d = start.copy(marked = 20..39, sound = sound)
        for (edited in listOf(d.deleteMarked()!!, d.keepMarked(), d.insert(listOf(one.whole())), d.append(listOf(one.whole())),
            d.deleteMarked()!!.moveSegment(-1)!!, d.goTo(5).markStart())) assertEquals(sound, edited.sound)
    }

    @Test
    fun undoKeepsAddedFilesOpen() {
        val h = History(start).edit(start.change { withAdded(music) })
        assertEquals(setOf<AddedSound>(music), h.sounds)
        assertEquals(setOf<AddedSound>(music), h.undo().sounds)
        assertEquals("a new edit ends redo", emptySet<AddedSound>(), h.undo().edit(start.copy(marked = 0..9).keepMarked()).sounds)
    }

    @Test
    fun aPeakCountsOnlyForWhatWasMeasured() {
        val part = start.markedSegments
        val measured = tracks.changed(0) { it.copy(level = Level.Normalized(Peak(-7.5, part))) }
        assertEquals(6.5, measured[0].level.gainDb, 1e-9)
        assertFalse(measured[0].needsMeasuring(part))
        assertTrue("another part", measured[0].needsMeasuring(start.copy(marked = 0..9).markedSegments))
        assertFalse("not normalized", tracks[0].needsMeasuring(part))
        for (change in listOf<(SoundTrack) -> SoundTrack>({ it.copy(shiftMs = 5) }, { it.copy(rate = 48000) }, { it.copy(channels = Channels.Mix(1)) }))
            assertTrue(measured.changed(0, change)[0].needsMeasuring(part))
        for (change in listOf<(SoundTrack) -> SoundTrack>({ it.copy(language = "deu") }, { it.copy(encoding = Encoding(SoundCodec.Aac)) }))
            assertFalse(measured.changed(0, change)[0].needsMeasuring(part))
        assertEquals("silence is left alone", 0.0, Level.Normalized(Peak(null, part)).gainDb, 0.0)
    }

    @Test
    fun onlySoundThatIsProcessedNeedsDecoding() {
        val t = tracks[0]
        assertFalse(t.isProcessed)
        assertFalse(t.copy(shiftMs = 300, language = "deu", isDefault = false).isProcessed)
        assertTrue(t.copy(level = Level.Gain(1.0)).isProcessed)
        assertTrue(t.copy(level = Level.Normalized()).isProcessed)
        assertTrue(t.copy(rate = 48000).isProcessed)
        assertTrue(t.copy(channels = Channels.Mix(2)).isProcessed)
    }

    @Test
    fun impossibleSettingsAreRefused() {
        val bad = listOf(
            { tracks[0].copy(level = Level.Gain(30.5)) }, { tracks[0].copy(rate = 22050) }, { tracks[0].copy(language = "en") },
            { tracks[0].copy(channels = Channels.Mix(3)) }, { tracks[0].copy(channels = Channels.Map(listOf(-1))) },
            { tracks[0].copy(rate = 44100, encoding = Encoding(SoundCodec.Opus)) },
            { tracks[0].copy(channels = Channels.Mix(6), encoding = Encoding(SoundCodec.Mp3)) },
            { tracks[0].copy(encoding = Encoding(SoundCodec.Pcm, kbps = 128)) }, { tracks[0].copy(encoding = Encoding(SoundCodec.Aac, bits = 16)) },
        )
        for ((i, make) in bad.withIndex()) assertThrows("$i", IllegalArgumentException::class.java) { make() }
    }

    @Test
    fun defaultBitratesAreOffered() {
        for (codec in SoundCodec.entries.filter { !it.isLossless }) for (channels in 1..codec.maxChannels) for (rate in SoundTrack.RATES) if (codec.takesRate(rate)) {
            val all = codec.bitratesFor(channels, rate)
            assertTrue("$codec $channels", all.size >= 2)
            if (codec == SoundCodec.Ac3 || codec == SoundCodec.Mp3) assertTrue("$codec $channels", codec.defaultBitrate(channels, rate, 0) in all)
        }
        assertEquals("as in earlier versions", listOf(192, 200, 320), listOf(1000L, 200_000L, 900_000L).map { SoundCodec.Aac.defaultBitrate(2, 48000, it) })
        assertNotEquals(0, SoundCodec.Opus.defaultBitrate(6, 48000, 0))
    }

    @Test
    fun languagesAreFoundByNameAndBothCodes() {
        assertEquals("und", Languages.all.first().code)
        assertTrue(Languages.all.size > 150)
        assertTrue(Languages.all.all { it.code.matches(Regex("[a-z]{3}")) })
        assertEquals("fra", Languages.search("fre").first().code)
        assertEquals("deu", Languages.search("Germ").first().code)
        assertTrue(Languages.search("ger").any { it.code == "deu" })
        assertEquals(emptyList<Any>(), Languages.search("xyzzy"))
        assertEquals("German", Languages.nameOf("ger"))
        assertEquals("German", Languages.nameOf("deu"))
        assertEquals("qaa", Languages.nameOf("qaa"))
    }

    @Test
    fun aConversionFillsInWhatIsLeftOpen() {
        val source = AudioTrack("aac", 6, 44100, "eng", bitrate = 384_000)
        val t = SoundTrack(SoundFrom.Videos(0))
        assertEquals(SoundFormat(SoundCodec.Aac, 44100, 6, 576, 0), t.formatFor(source))
        // Opus knows only 48 kHz and MP3 only two channels.
        assertEquals(SoundFormat(SoundCodec.Opus, 48000, 6, 384, 0), t.formatFor(source, Encoding(SoundCodec.Opus)))
        assertEquals(SoundFormat(SoundCodec.Mp3, 44100, 2, 192, 0), t.formatFor(source, Encoding(SoundCodec.Mp3)))
        assertEquals(SoundFormat(SoundCodec.Pcm, 44100, 6, 0, 16), t.formatFor(source, Encoding(SoundCodec.Pcm)))
        assertEquals(24, t.formatFor(source.copy(bits = 24), Encoding(SoundCodec.Flac)).bits)
        // A bitrate that no longer fits the channels becomes the nearest one that does.
        val mono = t.copy(channels = Channels.Mix(1), encoding = Encoding(SoundCodec.Aac, kbps = 960))
        assertEquals(SoundFormat(SoundCodec.Aac, 44100, 1, 256, 0), mono.formatFor(source))
        assertEquals(2, t.formatFor(source.copy(channels = 8)).channels)
        assertEquals(96000, t.formatFor(source.copy(sampleRate = 192000)).rate)
    }

    @Test
    fun aTrackKnowsWhatItIsMadeFrom() {
        val both = listOf(a.whole(), silent.whole())
        assertEquals(two[1], SoundTrack(SoundFrom.Videos(1)).sourceTrack(a, both))
        assertEquals("the last one", two[1], SoundTrack(SoundFrom.Videos(3)).sourceTrack(a, both))
        assertNull(SoundTrack(SoundFrom.Videos(0)).sourceTrack(silent, listOf(silent.whole())))
        assertEquals(music.tracks[0], SoundTrack(SoundFrom.Added(music)).sourceTrack(silent, listOf(silent.whole())))
    }

    @Test
    fun aCopyKeepsAddedSoundInPlaceWhenItsStartMoves() {
        val plan = CopyPlan.of(listOf(Segment(a, 33..80)))!!
        val moved = a.index.startUs(33) - a.index.startUs(plan.segments[0].frames.first)
        assertTrue(moved > 0)
        assertEquals(1_000_000 - moved, plan.startUs(1_000_000))
    }
}
