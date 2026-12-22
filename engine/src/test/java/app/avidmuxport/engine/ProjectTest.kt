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

    @Test
    fun wrongFilesAreRefused() {
        assertTrue(failure("{}").startsWith("This is not"))
        assertTrue(failure(changed { put("version", 2) }).contains("newer version"))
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
