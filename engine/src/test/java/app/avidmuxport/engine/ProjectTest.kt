// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectTest {
    private val a = FakeFootage("a", 100)
    private val b = FakeFootage("b", 30)
    private val c = FakeFootage("c", 10)
    private val draft = Draft(
        Timeline.of(listOf(Segment(b, 5..9), Segment(a, 20..29), Segment(b, 0..0))), marked = 3..12, frame = 7,
    )
    private val project = Project.of(draft, a, ExportChoices(Container.Mkv, Sound.Aac)) {
        ProjectSource("content://$it", "Ünïcode \"$it\".mp4", 5_000_000_000, it.index.count)
    }

    private fun failure(text: String) = assertThrows(EngineException::class.java) { Project.fromJson(text) }.message!!
    private fun changed(change: JSONObject.() -> Unit) = JSONObject(project.toJson()).apply(change).toString()

    @Test
    fun comesBackTheSame() {
        val read = Project.fromJson(project.toJson())
        assertEquals(project, read)
        assertEquals(draft, read.toDraft(listOf(a, b)))
        assertEquals(ExportChoices(Container.Mkv, Sound.Aac), read.export)
        assertEquals(null, Project.fromJson(project.copy(export = ExportChoices()).toJson()).export.container)
    }

    @Test
    fun theMainVideoComesFirstAndUnusedOnesAreLeftOut() {
        assertEquals(listOf("content://a", "content://b"), project.sources.map { it.uri })
        val without = Project.of(draft, c, ExportChoices()) { ProjectSource("content://$it", "$it", 1, it.index.count) }
        assertEquals(listOf("content://b", "content://a"), without.sources.map { it.uri })
    }

    /** What version 1 looks like must never change, or older projects can no longer be read. */
    @Test
    fun readsAVersion1File() {
        val text = """{"format":"avidmuxport-project","version":1,
            "sources":[{"uri":"content://x","name":"x.mp4","size":123,"frames":30}],
            "segments":[{"source":0,"first":3,"last":9},{"source":0,"first":20,"last":29}],
            "markers":{"first":0,"last":16},"position":4,"export":{"container":"mp4","sound":"original"},
            "something new":true}"""
        assertEquals(
            Project(
                listOf(ProjectSource("content://x", "x.mp4", 123, 30)),
                listOf(ProjectSegment(0, 3, 9), ProjectSegment(0, 20, 29)), 0, 16, 4, ExportChoices(Container.Mp4, Sound.Original),
            ),
            Project.fromJson(text),
        )
    }

    private val music = FakeSound("music", 2, 123_456_789)
    private val processed = draft.copy(sound = listOf(
        SoundTrack(SoundFrom.Added(music, 1), "fra", true, -1500, Level.Gain(-3.5), 44100, Channels.Map(listOf(1, null)), Encoding(SoundCodec.Mp3, 256)),
        SoundTrack(SoundFrom.Videos(0), "und", false, 250, Level.Normalized(Peak(-12.25, draft.markedSegments)), channels = Channels.Mix(6)),
        SoundTrack(SoundFrom.Videos(0), level = Level.Normalized(Peak(null, draft.markedSegments)), encoding = Encoding(SoundCodec.Flac, bits = 24)),
        SoundTrack(SoundFrom.Videos(0), level = Level.Normalized()),
    ))

    private fun projectOf(draft: Draft) = Project.of(
        draft, a, ExportChoices(), { ProjectSound("content://$it", "$it.mp3", 77, it.durationUs) },
    ) { ProjectSource("content://$it", "$it", 1, it.index.count) }

    @Test
    fun audioSettingsComeBackTheSame() {
        val project = projectOf(processed)
        assertEquals(listOf(ProjectSound("content://music", "music.mp3", 77, 123_456_789)), project.sounds)
        val read = Project.fromJson(project.toJson())
        assertEquals(project, read)
        assertEquals(processed, read.toDraft(listOf(a, b), listOf(music)))
        assertEquals("no sound at all is not the same as untouched", emptyList<SoundTrack>(),
            Project.fromJson(projectOf(draft.copy(sound = emptyList())).toJson()).toDraft(listOf(a, b)).sound)
        assertEquals(null, Project.fromJson(projectOf(draft).toJson()).toDraft(listOf(a, b)).sound)
    }

    @Test
    fun peaksOfAnotherPartAreNotSaved() {
        val read = Project.fromJson(projectOf(processed.copy(marked = 0..3)).toJson()).toDraft(listOf(a, b), listOf(music))
        assertEquals(Level.Normalized(), read.sound!![1].level)
    }

    @Test
    fun damagedAudioSettingsAreRefused() {
        fun changedTrack(change: JSONObject.() -> Unit) =
            JSONObject(projectOf(processed).toJson()).apply { getJSONArray("tracks").getJSONObject(0).change() }.toString()
        for (text in listOf<JSONObject.() -> Unit>(
            { put("sound", 1) }, { put("track", -1) }, { put("gainDb", 31) }, { put("rate", 1) }, { put("language", "x") }, { remove("shiftMs") },
            { getJSONObject("convert").put("codec", "midi") }, { put("map", org.json.JSONArray(listOf(1, 2, 3))) },
        ).map(::changedTrack)) assertEquals(text, "This project file is damaged.", failure(text))
    }

    @Test
    fun wrongFilesAreRefused() {
        assertTrue(failure("{}").startsWith("This is not"))
        assertTrue(failure(changed { put("version", 3) }).contains("newer version"))
        val damaged = listOf(
            "", "[", project.toJson().dropLast(20), changed { remove("segments") }, changed { put("position", 16) },
            changed { put("position", -1) }, changed { getJSONObject("markers").put("last", 99) },
            changed { getJSONArray("segments").getJSONObject(0).put("source", 2) },
            changed { getJSONArray("segments").getJSONObject(0).put("last", 30) },
            changed { getJSONArray("segments").getJSONObject(1).put("first", 30) },
            changed { put("segments", org.json.JSONArray()) },
        )
        for (text in damaged) assertEquals(text, "This project file is damaged.", failure(text))
    }
}
