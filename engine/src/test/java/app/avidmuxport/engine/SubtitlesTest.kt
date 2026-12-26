// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitlesTest {
    private fun text(language: String, name: String = "", place: Boolean = false, default: Boolean = false) =
        OtherTrack(TrackKind.Subtitles, "subrip", "", SubtitleInfo("subrip", 3, "Hello", place), language, name, default)

    private fun video(name: String, vararg others: OtherTrack) = FakeFootage(name, 50, info = FakeFootage.info().copy(others = others.toList()))
    private val pictures = OtherTrack(TrackKind.Subtitles, "dvd_subtitle", language = "fre")
    private val a = video("a", pictures, text("ger", "Forced", default = true))
    private val b = video("b", text("eng"), text("ita", "Notes"))
    private val file = SubtitleFile("film.srt", "1\n00:00:00,000 --> 00:00:01,000\nHello\n")
    private val added = SubtitleTrack(SubtitlesFrom.Added(file, b), "spa", isDefault = true)

    @Test
    fun theResultHasAllTracksThatTheVideosHave() {
        val draft = Draft(Timeline.of(listOf(a.whole(), b.whole())))
        assertEquals(
            listOf(SubtitleTrack(SubtitlesFrom.Videos(0), "ger", "Forced", true), SubtitleTrack(SubtitlesFrom.Videos(1), "ita", "Notes")),
            draft.subtitleTracks,
        )
        assertEquals(1, Draft(Timeline.of(a)).subtitleTracks.size)
        assertEquals(emptyList<Any>(), Draft(Timeline.of(video("c", pictures))).subtitleTracks)
        assertEquals(setOf(a, b), draft.subtitleTracks[0].infoIn(listOf(a, b)).keys)
        assertEquals(setOf(b), draft.subtitleTracks[1].infoIn(listOf(a, b)).keys)
    }

    @Test
    fun choicesStayWithEveryEdit() {
        val draft = Draft(Timeline.of(listOf(a.whole(), b.whole()))).withSubtitles { it + added }
        assertFalse(draft.sameEdit(draft.copy(subtitles = null)))
        val all = draft.subtitles
        val edited = draft.mark(10..19).deleteMarked()!!
        for (step in listOf(edited, edited.insert(listOf(a.whole()))!!, edited.append(listOf(a.whole())), edited.mark(5..60).keepMarked()!!, edited.moveSegment(0, edited.timeline.frameCount)!!))
            assertEquals(all, step.subtitles)
        val same = Draft(Timeline.of(a))
        assertNull("nothing chosen", same.withSubtitles { it }.subtitles)
        assertNull(same.mark(10..19).deleteMarked()!!.subtitles)
    }

    @Test
    fun tracksWithoutTheirVideoAreNotExported() {
        // What the file holds is not asked, as that needs the engine.
        assertEquals(emptyMap<Any, Any>(), added.infoIn(listOf(a)))
        val tracks = Draft(Timeline.of(listOf(a.whole(), b.whole()))).subtitleTracks.drop(1)
        assertEquals(tracks, tracks.kept(listOf(b.whole()), emptySet()))
        assertEquals(emptyList<Any>(), (tracks + added).kept(listOf(a.whole()), emptySet()))
    }

    @Test
    fun aPlaceInTheTextIsLeftOutWithThePlace() {
        val drone = video("drone", text("und", "Flight", place = true), text("eng", "Title"))
        assertTrue(drone.info.others[0].mayHoldPlace)
        val parts = listOf(drone.whole())
        val tracks = SubtitleTrack.allOf(parts)
        assertEquals(listOf("Title"), tracks.kept(parts, Extras.PRIVATE).map { it.name })
        assertEquals(listOf("Flight", "Title"), tracks.kept(parts, emptySet()).map { it.name })
        assertEquals(listOf("", ""), tracks.kept(parts, setOf(Fact.Title)).map { it.name })
    }

    @Test
    fun projectsHoldTheTextItself() {
        val draft = Draft(Timeline.of(listOf(a.whole(), b.whole()))).withSubtitles { it.take(1) + added }
        fun saved(draft: Draft) = Project.of(draft, a, ExportChoices(), { error("no sounds") }) { ProjectSource("content://$it", "$it", 1, it.index.count) }.toJson()
        assertEquals(draft.subtitles, Project.fromJson(saved(draft)).toDraft(listOf(a, b), emptyList()).subtitles)
        assertNull(Project.fromJson(saved(draft.copy(subtitles = null))).toDraft(listOf(a, b), emptyList()).subtitles)
        assertEquals(emptyList<Any>(), Project.fromJson(saved(draft.copy(subtitles = emptyList()))).toDraft(listOf(a, b), emptyList()).subtitles)
        val without = draft.mark(50..99).deleteMarked()!!
        assertEquals("the file of a video that is gone", draft.subtitles!!.take(1), Project.fromJson(saved(without)).toDraft(listOf(a), emptyList()).subtitles)
    }

    @Test
    fun unicodeIsReadWithoutAsking() {
        val text = "Café „Zürich“ 🎬 日本"
        fun mark(vararg bytes: Int) = ByteArray(bytes.size) { bytes[it].toByte() }
        assertEquals(text, SubtitleFile.decode(text.toByteArray()))
        assertEquals(text, SubtitleFile.decode(mark(0xEF, 0xBB, 0xBF) + text.toByteArray()))
        assertEquals(text, SubtitleFile.decode(mark(0xFF, 0xFE) + text.toByteArray(Charsets.UTF_16LE)))
        assertEquals(text, SubtitleFile.decode(mark(0xFE, 0xFF) + text.toByteArray(Charsets.UTF_16BE)))
        assertEquals(text, SubtitleFile.decode(text.toByteArray(Charsets.UTF_16LE)))
        assertEquals(text, SubtitleFile.decode(text.toByteArray(Charsets.UTF_16BE)))
        assertEquals("", SubtitleFile.decode(ByteArray(0)))
    }

    @Test
    fun olderFilesNeedAnAnswer() {
        for ((coding, text) in listOf("windows-1252" to "Café „Zürich“ €", "windows-1251" to "Привет", "Shift_JIS" to "日本語", "windows-1253" to "Καλημέρα")) {
            val bytes = text.toByteArray(charset(coding))
            assertNull(coding, SubtitleFile.decode(bytes))
            assertEquals(text, SubtitleFile.decode(bytes, coding))
        }
        assertEquals("windows-1252", SubtitleFile.CODINGS[0].first)
    }

    @Test
    fun namesOfFilesTellTheLanguage() {
        for ((name, code) in listOf("film.en.srt" to "eng", "film.GER.srt" to "deu", "film.deu.ass" to "deu", "film.french.srt" to "fra", "film.srt" to "und", "film.x7.srt" to "und", "en" to "und"))
            assertEquals(name, code, Languages.inFileName(name))
    }
}
