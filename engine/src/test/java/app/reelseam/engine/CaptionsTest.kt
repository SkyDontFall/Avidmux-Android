// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptionsTest {
    // 25 frames a second.
    private val a = FakeFootage("a", 500)
    private val b = FakeFootage("b", 500)
    private val ownSound = SoundTrack(SoundFrom.Videos(0))

    /** One word for each number, a second long, from that second on. */
    private fun words(vararg at: Double, text: (Int) -> String = { " w$it" }) = at.mapIndexed { i, s -> SpokenWord((s * 1e6).toLong(), (s * 1e6).toLong() + 400_000, text(i)) }
    private fun Map<Footage?, List<Caption>>.of(video: Footage?) = getValue(video).map { Triple(it.fromMs, it.toMs, it.text) }

    @Test
    fun framesTakeTheTimeThatTheseTestsCountOn() = assertEquals(20_000_000, a.index.durationUs)

    @Test
    fun srtIsReadAndWritten() {
        val text = "1\n00:00:01,000 --> 00:00:02,500\nHello\nthere\n\n2\n01:00:03,040 --> 01:00:04,000\n<i>Bye</i>\n\n"
        val captions = listOf(Caption(1000, 2500, "Hello\nthere"), Caption(3_603_040, 3_604_000, "<i>Bye</i>"))
        assertEquals(captions, captionsIn(text))
        assertEquals(text, captions.toSrt())
        // As other programs write them: without numbers or empty lines, with points, other ends of lines, places and in any order.
        assertEquals(captions, captionsIn("\uFEFF01:00:03.04 --> 01:00:04.0  X1:10\r\n<i>Bye</i>\r\n7\r\n00:00:01,000 --> 00:00:02,500\r\nHello\r\nthere"))
        assertEquals(listOf(Caption(0, 1000, "12\n7")), captionsIn("1\n00:00:00,000 --> 00:00:01,000\n12\n7\n"))
        assertEquals("a number as the only text", listOf(Caption(0, 1000, "12"), Caption(2000, 3000, "x")), captionsIn("1\n00:00:00,000 --> 00:00:01,000\n12\n\n2\n00:00:02,000 --> 00:00:03,000\nx\n"))
        assertEquals(emptyList<Caption>(), captionsIn(""))
        assertNull(captionsIn("[Script Info]\nTitle: x\n"))
        assertEquals("no time, no text", emptyList<Caption>(), captionsIn("1\n00:00:01,000 --> 00:00:01,000\nx\n\n2\n00:00:02,000 --> 00:00:03,000\n\n"))
        assertEquals("1\n00:00:00,000 --> 00:00:01,000\na\nb\n\n", listOf(Caption(0, 1000, "a\n\nb")).toSrt())
        for (hour in listOf("99999999999999999999", "3000000000000")) for (times in listOf("$hour:00:00,000 --> $hour:00:01,000", "$hour:00:00,000 --> 00:00:03,000", "00:00:02,000 --> $hour:00:00,000"))
            assertEquals(times, listOf(Caption(0, 1000, "a")), captionsIn("1\n00:00:00,000 --> 00:00:01,000\na\n\n2\n$times\nbad\n"))
    }

    @Test
    fun wordsBecomeCaptionsThatCanBeRead() {
        fun texts(vararg words: SpokenWord) = captionsOf(words.toList()).map(::textOf)
        val fast = List(40) { SpokenWord(it * 100_000L, it * 100_000L + 90_000, " word") }
        val all = captionsOf(fast)
        assertEquals(fast, all.flatten())
        for (text in all.map(::textOf)) assertTrue(text, text.lines().let { it.size <= 2 && it.all { line -> line.length <= 45 } })
        // A pause, and a sentence with a short one.
        assertEquals(listOf("one", "two"), texts(SpokenWord(0, 1, " one"), SpokenWord(800_001, 800_002, " two")))
        assertEquals(listOf("one.", "Two three"), texts(SpokenWord(0, 1, " one."), SpokenWord(300_000, 400_000, " Two"), SpokenWord(700_000, 800_000, " three")))
        assertEquals("nothing is longer than 6 s", listOf(6, 4), captionsOf(List(10) { SpokenWord(it * 1_000_000L, it * 1_000_000L + 900_000, " w") }).map { it.size })
        // Languages without spaces, whose letters are wider.
        val chinese = captionsOf(List(60) { SpokenWord(it * 50_000L, it * 50_000L + 50_000, "字") }).map(::textOf)
        assertEquals(listOf("字".repeat(21) + "\n" + "字".repeat(21), "字".repeat(18)), chinese)
    }

    @Test
    fun captionsGoToTheirVideosAndFollowTheirCuts() {
        // Seconds 4 to 8 of a, then 0 to 4 of b.
        val draft = Draft(Timeline.of(listOf(Segment(a, 100..199), Segment(b, 0..99))))
        val captions = draft.captionsFor(words(1.0, 3.7, 4.2, 6.0), ownSound)
        assertEquals(listOf(Triple(5000L, 6000L, "w0"), Triple(7700L, 8000L, "w1")), captions.of(a))
        assertEquals("a cut ends a caption", listOf(Triple(200L, 1200L, "w2"), Triple(2000L, 3000L, "w3")), captions.of(b))

        val shown = draft.timeline.shown(a, captions.getValue(a)) + draft.timeline.shown(b, captions.getValue(b))
        assertEquals(listOf(1_000_000L, 3_700_000L, 4_200_000L, 6_000_000L), shown.map { it.fromUs })
        // The second before the first caption goes away, and b comes first.
        val cut = draft.mark(0..24).deleteMarked()!!.moveSegment(1, 0)!!
        assertEquals(listOf(4_000_000L, 6_700_000L), cut.timeline.shown(a, captions.getValue(a)).map { it.fromUs })
        assertEquals(listOf(200_000L, 2_000_000L), cut.timeline.shown(b, captions.getValue(b)).map { it.fromUs })
        assertEquals("what was cut away has no caption", emptyList<ShownCaption>(), draft.mark(0..99).deleteMarked()!!.timeline.shown(a, captions.getValue(a)))
    }

    @Test
    fun aCaptionOverACutIsOne() {
        val caption = listOf(Caption(1000, 3000, "x"))
        val draft = Draft(Timeline.of(a))
        assertEquals(listOf(1_000_000L to 2_000_000L), draft.mark(40..64).deleteMarked()!!.timeline.shown(a, caption).map { it.fromUs to it.toUs })
        assertEquals("twice in the edit", 2, Timeline.of(listOf(a.whole(), b.whole(), a.whole())).shown(a, caption).size)
    }

    @Test
    fun speedAndDirection() {
        val fast = Draft(Timeline.of(a)).withSpeed(a.whole().frames, null, 200, keepsPitch = true)
        val captions = fast.captionsFor(words(2.0), ownSound)
        assertEquals(listOf(Triple(4000L, 6000L, "w0")), captions.of(a))
        assertEquals(listOf(2_000_000L to 3_000_000L), fast.timeline.shown(a, captions.getValue(a)).map { it.fromUs to it.toUs })
        val back = Draft(Timeline.of(listOf(Segment(a, 0..249, motion = Motion(reversed = true)))))
        assertEquals(listOf(8_000_000L to 9_000_000L), back.timeline.shown(a, listOf(Caption(1000, 2000, "x"))).map { it.fromUs to it.toUs })
        val both = back.captionsFor(words(8.0), ownSound)
        assertEquals(listOf(Triple(1000L, 2000L, "w0")), both.of(a))
        val frozen = Timeline.of(listOf(Segment(a, 50..50, motion = Motion(holdUs = 3_000_000))))
        assertEquals(listOf(0L to 3_000_000L), frozen.shown(a, listOf(Caption(1500, 2500, "x"))).map { it.fromUs to it.toUs })
        assertEquals(0, frozen.shown(a, listOf(Caption(2010, 2500, "x"))).size)
    }

    @Test
    fun anAddedSoundKeepsTheTimesOfTheEdit() {
        val draft = Draft(Timeline.of(listOf(a.whole(), b.whole())))
        val captions = draft.captionsFor(words(1.0, 19.5, 39.8, 60.0), SoundTrack(SoundFrom.Added(FakeSound("voice", 1, 60_000_000), 0)))
        assertEquals(setOf(null), captions.keys)
        assertEquals("no cut ends one, but the edit does", listOf(1000L to 2000L, 19_500L to 20_500L, 39_800L to 40_000L), captions.of(null).map { it.first to it.second })
        assertEquals(3, draft.timeline.shown(null, captions.getValue(null)).size)
        assertEquals(1, Timeline.of(b).shown(null, captions.getValue(null)).count { it.toUs <= 19_000_000 })
    }

    @Test
    fun aPartThatIsThereTwiceIsWrittenOnce() {
        val draft = Draft(Timeline.of(listOf(Segment(a, 0..99), Segment(a, 0..99))))
        assertEquals(1, draft.captionsFor(words(1.0, 5.0) { " same" }, ownSound).of(a).size)
        assertEquals(emptyMap<Any, Any>(), draft.captionsFor(emptyList(), ownSound))
    }

    @Test
    fun projectsHoldATextForEachVideo() {
        val files = mapOf<Footage?, SubtitleFile>(a to SubtitleFile("Captions.srt", "x"), b to SubtitleFile("Captions.srt", "y"))
        fun save(files: Map<Footage?, SubtitleFile>): Pair<Int, Draft> {
            val draft = Draft(Timeline.of(listOf(b.whole(), a.whole())), subtitles = listOf(SubtitleTrack(SubtitlesFrom.Added(files), "eng", "Captions", true)))
            val text = Project.of(draft, b, ExportChoices()) { ProjectSource("$it", "$it", 1, it.index.count) }.toJson()
            val back = Project.fromJson(text).toDraft(listOf(b, a))
            assertEquals(draft, back)
            return org.json.JSONObject(text).getInt("version") to back
        }
        assertEquals(6, save(files).first)
        assertEquals(6, save(mapOf(null to SubtitleFile("Captions.srt", "z"))).first)
        assertEquals("what older versions of the app can open", 3, save(mapOf(a to files.getValue(a))).first)
        // One of the videos is not in the edit any more.
        val less = Draft(Timeline.of(a), subtitles = listOf(SubtitleTrack(SubtitlesFrom.Added(files))))
        assertEquals(mapOf<Int?, SubtitleFile>(0 to files.getValue(a)), Project.of(less, a, ExportChoices()) { ProjectSource("$it", "$it", 1, it.index.count) }.subtitles!!.single().files)
    }

    private val file = SubtitlesFrom.Added(mapOf(a to SubtitleFile("Captions.srt", listOf(Caption(1000, 2000, "one"), Caption(5000, 6000, "two")).toSrt())))

    @Test
    fun aTextCanBeWrittenForAnyTimeOfTheEdit() {
        // Seconds 4 to 8 of a, then 0 to 4 of b, then the first 4 s of a at double speed, and backwards.
        val line = Timeline.of(listOf(Segment(a, 100..199), Segment(b, 0..99), Segment(a, 0..99, motion = Motion(Speed.of(200, true))), Segment(a, 0..99, motion = Motion(reversed = true))))
        assertEquals(Caption(5000, 6000, "x"), line.captionAt(a, 1_000_000, 2_000_000, "x"))
        assertEquals("it ends with its part", Caption(7000, 8000, "x"), line.captionAt(a, 3_000_000, 5_000_000, "x"))
        assertEquals(Caption(1000, 3000, "x"), line.captionAt(a, 8_500_000, 9_500_000, "x"))
        assertEquals(Caption(2000, 3000, "x"), line.captionAt(a, 11_000_000, 12_000_000, "x"))
        assertEquals("of the edit itself", Caption(3000, 5000, "x"), line.captionAt(null, 3_000_000, 5_000_000, "x"))
        assertNull("another video is seen then", line.captionAt(b, 1_000_000, 2_000_000, "x"))
        assertNull(line.captionAt(a, 2_000_000, 2_000_000, "x"))
        // And back.
        for (us in listOf(500_000L, 9_000_000L, 12_000_000L)) {
            val caption = line.captionAt(a, us, us + 400_000, "x")!!
            assertTrue("$us", line.shown(a, listOf(caption)).any { it.fromUs == us && it.toUs == us + 400_000 })
        }
    }

    @Test
    fun textsAreChangedAddedAndRemoved() {
        fun SubtitlesFrom.Added.texts() = captions(a)!!.map { it.fromMs to it.text }
        assertEquals(listOf(1000L to "one", 5000L to "2"), file.with(a, 1, Caption(5000, 6000, "2")).texts())
        assertEquals(listOf(5000L to "two"), file.with(a, 0, null).texts())
        assertEquals("in order of time", listOf(1000L to "one", 3000L to "new", 5000L to "two"), file.with(a, null, Caption(3000, 4000, "new")).texts())
        val both = file.with(b, null, Caption(0, 1000, "b"))
        assertEquals("Captions.srt", both.files.getValue(b).name)
        val line = Timeline.of(listOf(b.whole(), a.whole()))
        assertEquals(listOf("b", "one", "two"), line.shown(both)!!.map { it.caption.text })
        assertNull("ASS files stay as they are", line.shown(SubtitlesFrom.Added(SubtitleFile("a.ass", "[Script Info]\n"), a)))
        // The file of the marked part, from 20.5 s on.
        assertEquals(listOf(Caption(500, 1500, "one"), Caption(4500, 5500, "two")), captionsIn(line.srt(both, 20_500_000, 30_000_000)!!))
    }

    @Test
    fun drawnTextsFollowChanges() {
        val folder = EffectFile.folder
        EffectFile.folder = java.nio.file.Files.createTempDirectory("effects").toFile()
        try {
            val line = Timeline.of(listOf(Segment(a, 0..99), Segment(b, 0..99), Segment(a, 100..199)))
            fun Timeline.drawn() = segments.map { s -> s.effects.subtitles?.file?.file?.readText()?.let { t -> captionsIn(t)!!.map { it.fromMs to it.text } } }
            val drawn = line.drawing(file, true)
            assertTrue(drawn.draws(file) && !line.draws(file))
            val all = listOf(1000L to "one", 5000L to "two")
            assertEquals("the video counts the times, so all parts have the same file", listOf(all, null, all), drawn.drawn())
            assertEquals(listOf("two"), drawn.drawing(file.with(a, 0, null), true).drawn()[0]!!.map { it.second })
            assertEquals(line, drawn.drawing(file, false))
            // Texts of the edit itself: 3.5 to 4.5 s lies over the first cut.
            val edit = SubtitlesFrom.Added(mapOf(null to SubtitleFile("Captions.srt", listOf(Caption(3500, 4500, "over"), Caption(9000, 9500, "late")).toSrt())))
            assertEquals(listOf(listOf(3500L to "over"), listOf(0L to "over"), listOf(5000L to "late")), line.drawing(edit, true).drawn())
            // What the user has drawn there stays when ours is taken away.
            val own = Burn(track = 0)
            val mixed = Draft(line).withEffects(100..199, b) { Effects(subtitles = own) }.timeline
            assertEquals(mixed, mixed.drawing(file, false))
        } finally {
            EffectFile.folder.deleteRecursively()
            EffectFile.folder = folder
        }
    }
}
