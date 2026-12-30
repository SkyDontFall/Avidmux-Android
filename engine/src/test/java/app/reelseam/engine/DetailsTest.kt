// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What files say about themselves, and what of it goes into new files. */
class DetailsTest {
    private fun fact(key: String, track: Int? = null) = Tag(key, "x", track).fact

    @Test
    fun tagsAreSortedIntoFacts() {
        for (key in listOf(
            "location", "LOCATION", "location-eng", "com.apple.quicktime.location.ISO6709", "com.apple.quicktime.location.accuracy.horizontal", "GPSLatitude", "RECORDING_LOCATION",
        )) assertEquals(key, Fact.Place, fact(key))
        for (key in listOf("creation_time", "date", "com.apple.quicktime.creationdate", "DATE_RECORDED", "year")) assertEquals(key, Fact.Date, fact(key))
        for (key in listOf("title", "album", "show")) assertEquals(key, Fact.Title, fact(key))
        for (key in listOf("comment", "DESCRIPTION", "comment-deu", "lyrics")) assertEquals(key, Fact.Comment, fact(key))
        for (key in listOf("artist", "author", "copyright", "album_artist", "com.apple.quicktime.author")) assertEquals(key, Fact.Person, fact(key))
        for (key in listOf("make", "com.apple.quicktime.model", "com.android.manufacturer", "com.android.version", "com.apple.quicktime.software")) assertEquals(key, Fact.Device, fact(key))
        for (key in listOf("genre", "my own words")) assertEquals(key, Fact.Other, fact(key))
        for (key in listOf("major_brand", "encoder", "handler_name", "BPS", "BPS-eng", "_STATISTICS_TAGS", "DURATION", "com.android.capture.fps", "com.android.video.temporal_layers_count"))
            assertEquals(key, null, fact(key))
    }

    @Test
    fun tracksTellTheirNameAndPlaceOnly() {
        assertEquals(Fact.Title, fact("title", 1))
        assertEquals(Fact.Title, fact("name", 1))
        assertEquals(Fact.Place, fact("location", 1))
        assertEquals("the file says it, too", null, fact("creation_time", 0))
        assertEquals(null, fact("handler_name", 0))
    }

    private val info = FakeFootage.info().copy(
        tags = listOf(
            Tag("com.apple.quicktime.location.ISO6709", "+48.1+011.6/"), Tag("location-eng", "+48.1+011.6/"), Tag("creation_time", "2021"), Tag("title", "My film"),
            Tag("title", "Commentary", 1), Tag("com.apple.quicktime.make", "Maker"), Tag("com.apple.quicktime.creationdate", "2021-02"), Tag("encoder", "x"), Tag("mood", "good"),
        ),
    )

    @Test
    fun newFilesGetWhatTheyCanStoreButNoPlace() {
        assertEquals(mapOf("creation_time" to "2021", "title" to "My film", "date" to "2021-02"), info.tagsFor(Container.Mp4, Extras.PRIVATE))
        assertEquals(mapOf("creation_time" to "2021", "title" to "My film", "date" to "2021-02", "make" to "Maker"), info.tagsFor(Container.Mov, Extras.PRIVATE))
        assertEquals("good", info.tagsFor(Container.Mkv, Extras.PRIVATE)["mood"])
        assertEquals(mapOf("title" to "My film"), info.tagsFor(Container.Ts, Extras.PRIVATE))
        for (container in Container.entries) assertTrue("$container", info.tagsFor(container, Extras.PRIVATE).keys.none { "location" in it })
        for (container in listOf(Container.Mpg, Container.RawH264)) assertEquals(emptyMap<String, String>(), info.tagsFor(container, emptySet()))
    }

    @Test
    fun whatTheUserWroteCountsFirst() {
        val wrote = mapOf("title" to "Mine", "artist" to "Me", "comment" to " ")
        assertEquals(mapOf("creation_time" to "2021", "title" to "Mine", "date" to "2021-02", "artist" to "Me"), info.tagsFor(Container.Mp4, Extras.PRIVATE, wrote))
        assertEquals("also if the original's is left out", "Mine", info.tagsFor(Container.Mp4, Fact.entries.toSet(), wrote)["title"])
        assertEquals("what this type cannot store", mapOf("title" to "Mine"), info.tagsFor(Container.Ts, Extras.PRIVATE, wrote))
    }

    @Test
    fun theUserDecidesOverEachFact() {
        assertEquals("+48.1+011.6/", info.tagsFor(Container.Mp4, emptySet())["location"])
        assertEquals(setOf("creation_time", "date", "location"), info.tagsFor(Container.Mp4, setOf(Fact.Title)).keys)
        assertEquals(emptyMap<String, String>(), info.tagsFor(Container.Mkv, Fact.entries.toSet()))
        assertEquals("both names of the place are one fact", 2, info.tagsOf(Fact.Title).size)
        assertEquals(1, info.tagsOf(Fact.Place).size)
    }

    private fun video(name: String, frames: Int, vararg chapters: Pair<Long, String>) =
        FakeFootage(name, frames, info = FakeFootage.info().copy(chapters = chapters.map { Chapter(it.first, it.second) }))

    @Test
    fun chaptersBecomeNamedMarkers() {
        // Files round to milliseconds, so 0.079 is meant to be frame 2. A frame takes 0.04 s.
        val a = video("a", 100, 0L to "Start", 79_000L to " Two\nlines ", 1_200_000L to "", 9_000_000L to "after the end")
        assertEquals(listOf(NamedMarker(0, "Start"), NamedMarker(2, "Two lines"), NamedMarker(30, "Chapter 3")), listOf(a.whole()).chapterMarkers())
        val b = video("b", 50, 0L to "", 400_000L to "In b")
        assertEquals("the unnamed one at the start is no marker", listOf(NamedMarker(10, "In b")), listOf(b.whole()).chapterMarkers())
        assertEquals(listOf(0, 2, 30, 110), listOf(a.whole(), b.whole()).chapterMarkers().map { it.frame })
        assertEquals("only what is in the part", listOf(NamedMarker(5, "Chapter 3")), listOf(Segment(a, 25..99)).chapterMarkers())

        val draft = Draft(Timeline.of(a), named = listOf(a.whole()).chapterMarkers())
        val parts = listOf(b.whole())
        assertEquals(listOf(0, 2, 30, 110), draft.append(parts, parts.chapterMarkers()).named.map { it.frame })
        val inserted = draft.goTo(20).insert(parts, parts.chapterMarkers())
        assertEquals(listOf(0 to "Start", 2 to "Two lines", 30 to "In b", 80 to "Chapter 3"), inserted.named.map { it.frame to it.name })
    }

    @Test
    fun namedMarkersBecomeChapters() {
        val a = FakeFootage("a", 100)
        val draft = Draft(Timeline.of(a), named = listOf(NamedMarker(3, "x"), NamedMarker(20, "y"), NamedMarker(35, "z"), NamedMarker(90, "late")))
        assertEquals(listOf(120_000L, 800_000L, 1_400_000L, 3_600_000L), draft.exportChapters().map { it.startUs })
        assertEquals("they count from the start of the file", listOf(Chapter(0, "y"), Chapter(600_000, "z")), draft.mark(20..89).exportChapters())
    }

    @Test
    fun chaptersFollowCutsThatMove() {
        val a = FakeFootage("a", 150, keys = intArrayOf(0, 30, 60, 90, 120))
        fun chapters(vararg parts: IntRange, named: List<Int>): List<Pair<String, Long>> {
            val draft = Draft(Timeline.of(parts.map { Segment(a, it) }), named = named.map { NamedMarker(it, "$it") })
            return draft.exportChapters(CopyPlan.of(draft.exportSegments)!!).map { it.name to it.startUs / 40_000 }
        }
        // Grows to 30..89, so that everything comes one frame later.
        assertEquals(listOf("0" to 1L, "5" to 6L), chapters(31..61, named = listOf(0, 5)))
        // 0..32 ends at 29 already, and 88..149 starts at 90. What was in between is now the first frame after it.
        assertEquals(listOf("29" to 29L, "31" to 30L, "40" to 35L), chapters(0..32, 88..149, named = listOf(29, 31, 33, 40)))
        // The end moves before the last marker.
        assertEquals(listOf("2" to 2L), chapters(0..29, 60..91, named = listOf(2, 61)).take(1))
        assertEquals(listOf("2" to 2L), chapters(0..29, 60..91, named = listOf(2, 61)))
    }
}
