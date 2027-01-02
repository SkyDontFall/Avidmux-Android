// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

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
        Timeline.of(listOf(Segment(b, 5..9), Segment(a, 20..29), Segment(b, 0..0))), Markers(3, 13), frame = 7,
        named = listOf(NamedMarker(0, "Start"), NamedMarker(15, "Ünïcode \"end\"")),
    )
    private val project = Project.of(draft, a, ExportChoices(Container.Mkv, Sound.Converted)) {
        ProjectSource("content://$it", "Ünïcode \"$it\".mp4", 5_000_000_000, it.index.count)
    }

    private fun failure(text: String) = assertThrows(EngineException::class.java) { Project.fromJson(text) }.message!!
    private fun changed(change: JSONObject.() -> Unit) = JSONObject(project.toJson()).apply(change).toString()

    @Test
    fun comesBackTheSame() {
        val read = Project.fromJson(project.toJson())
        assertEquals(project, read)
        assertEquals(draft, read.toDraft(listOf(a, b)))
        assertEquals(ExportChoices(Container.Mkv, Sound.Converted), read.export)
        assertEquals(null, Project.fromJson(project.copy(export = ExportChoices()).toJson()).export.container)
        for (container in Container.entries) {
            val export = ExportChoices(container, look = Look(270, 239, 100))
            assertEquals(export, Project.fromJson(project.copy(export = export).toJson()).export)
        }
        for (export in listOf(ExportChoices(leaveOut = emptySet()), ExportChoices(leaveOut = Fact.entries.toSet(), chapters = false), ExportChoices(tags = mapOf("title" to "Mine"))))
            assertEquals(export, Project.fromJson(project.copy(export = export).toJson()).export)
        for (video in VideoEncoder.entries.map { VideoSettings(it) } + VideoSettings(VideoEncoder.X264, 2500, Quality.Small, Effort.Slow, true, 10, 720) + VideoSettings(fileSize = 25_000_000))
            assertEquals(video, Project.fromJson(project.copy(export = ExportChoices(video = video)).toJson()).export.video)
        assertEquals("This project file is damaged.", failure(changed { getJSONObject("export").put("video", VideoSettings().toJson().put("side", -1)) }))
        assertEquals("This project file is damaged.", failure(changed { getJSONObject("export").put("video", VideoSettings().toJson().put("fileSize", 99_999)) }))
        assertEquals("an encoder of a newer version", VideoSettings(side = 720), Project.fromJson(
            changed { getJSONObject("export").put("video", VideoSettings(side = 720).toJson().put("encoder", "x266")) }).export.video)
        val old = changed { getJSONObject("export").apply { remove("leaveOut"); remove("chapters") } }
        assertEquals("older projects do not tell the place either", Extras.PRIVATE, Project.fromJson(old).export.leaveOut)
        assertEquals("This project file is damaged.", failure(changed { getJSONObject("export").put("look", JSONObject().put("turn", 45).put("wide", 0).put("high", 0)) }))
    }

    @Test
    fun splitsComeBack() {
        val split = Draft(Timeline.of(a)).goTo(7).split()!!
        val saved = Project.of(split, a, ExportChoices()) { ProjectSource("content://$it", "$it", 1, it.index.count) }
        assertEquals(split, Project.fromJson(saved.toJson()).toDraft(listOf(a)))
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
                listOf(ProjectSegment(0, 3, 9), ProjectSegment(0, 20, 29)), 0, 17, 4, ExportChoices(Container.Mp4, Sound.Original),
            ),
            Project.fromJson(text),
        )
    }

    /** The same for version 2, which has audio tracks. In both, the end marker is the last marked frame. */
    @Test
    fun readsAVersion2File() {
        val text = """{"format":"reelseam-project","version":2,
            "sources":[{"uri":"content://x","name":"x.mp4","size":123,"frames":30}],
            "segments":[{"source":0,"first":3,"last":9},{"source":0,"first":20,"last":29}],
            "markers":{"first":4,"last":5},"position":4,"export":{"container":"mkv","sound":"aac"},
            "sounds":[{"uri":"content://y","name":"y.mp3","size":9,"durationUs":1000}],
            "tracks":[{"sound":0,"track":0,"language":"und","default":true,"shiftMs":-40,"gainDb":2.5}]}"""
        val read = Project.fromJson(text)
        assertEquals(4..5, read.toDraft(listOf(FakeFootage("x", 30)), listOf(FakeSound("y", 1, 1000))).markers.frames)
        assertEquals(listOf(ProjectSound("content://y", "y.mp3", 9, 1000)), read.sounds)
        assertEquals(SoundTrack(SoundFrom.Videos(0), "und", true, -40, Level.Gain(2.5)), read.tracks!!.single().settings)
        assertEquals(emptyList<NamedMarker>(), read.named)
        assertTrue(failure(text.replace("\"first\":4,\"last\":5", "\"first\":5,\"last\":4")).contains("damaged"))
    }

    /** Version 4 brought effects and a size of the result. Projects without them can still be opened with older versions of the app. */
    @Test
    fun effectsComeBackTheSame() {
        assertEquals(3, JSONObject(project.toJson()).getInt("version"))
        val effects = Effects(90, mirrored = true, crop = Crop(2, 4, 200, 100, bare = Crop(2, 4, 202, 110)), fill = Fill.Cut, fadeOut = Fade(0, 1_000_000, Fade.WHITE),
            tilt = -123, border = 0x1565C0, blurred = true, zoom = Zoom(ZoomPart.ALL, ZoomPart.middle(1.5), 40_000, 900_000), deinterlaced = true,
            grade = Grade(5, 6, -7, 8, EffectFile("00112233445566778899aabbccddeeff.cube", "a.cube")), denoise = 100, sharpen = 25,
            hidden = listOf(Area(0.0, 0.5, 0.5, 0.5), Area(0.2, 0.2, 0.1, 0.1, Hiding.Fill)),
            pictures = listOf(Overlay(EffectFile("00112233445566778899aabbccddeeff.png", "logo.png"), 1.5, -0.1, 0.9, 0.3, 50, Span(0, 900_000))),
            drawings = listOf(Drawing(Figure.Oval, listOf(Point(0.1, 0.1), Point(0.9, 0.8)), Fade.BLACK, 4)),
            titles = listOf(Title("Title\nsecond line", 0.5, 0.5, 5, 140, Fade.BLACK, TitleEdge.None, Span(null, 500_000))), subtitles = Burn(track = 0, size = 75))
        for (changed in listOf(draft.withEffects(5..14) { effects }, draft.copy(canvas = PictureSize(1080, 1920)), draft.copy(rate = FrameRate(30000, 1001)), draft.copy(sdr = true),
            draft.withSpeed(5..14, null, 150), draft.withSpeed(5..14, null, 25, 400, keepsPitch = false),
            draft.withMotion(5..14, null) { Motion(reversed = true, silent = true) }, draft.freeze(2_000_000, false)!!, draft.freeze(200_000, true)!!)) {
            val saved = projectOf(changed)
            assertEquals(4, JSONObject(saved.toJson()).getInt("version"))
            assertEquals(saved, Project.fromJson(saved.toJson()))
            assertEquals(changed, Project.fromJson(saved.toJson()).toDraft(listOf(a, b)))
        }
        fun broken(change: JSONObject.() -> Unit) = failure(JSONObject(projectOf(draft.withEffects(5..14) { effects }.copy(canvas = PictureSize(64, 64))).toJson()).apply(change).toString())
        assertEquals("This project file is damaged.", broken { getJSONObject("canvas").put("width", 63) })
        assertEquals("This project file is damaged.", broken { getJSONObject("canvas").put("width", 100_000) })
        assertEquals("This project file is damaged.", broken { getJSONArray("segments").getJSONObject(1).getJSONObject("effects").put("turn", 91) })
        assertEquals("This project file is damaged.", broken { getJSONArray("segments").getJSONObject(1).getJSONObject("effects").put("fill", "zoom") })
        assertEquals("This project file is damaged.", broken { getJSONArray("segments").getJSONObject(1).getJSONObject("effects").put("tilt", 451) })
        assertEquals("This project file is damaged.", broken { getJSONArray("segments").getJSONObject(1).getJSONObject("effects").getJSONObject("zoom").getJSONObject("end").put("size", 0) })
        assertEquals("This project file is damaged.", broken { getJSONArray("segments").getJSONObject(1).put("motion", JSONObject().put("speed", 401).put("keepsPitch", true).put("reversed", false).put("silent", false).put("hold", 0)) })
        fun effectsOf(o: JSONObject) = o.getJSONArray("segments").getJSONObject(1).getJSONObject("effects")
        assertEquals("This project file is damaged.", broken { effectsOf(this).getJSONObject("grade").put("contrast", 101) })
        assertEquals("This project file is damaged.", broken { effectsOf(this).getJSONObject("grade").getJSONObject("lut").put("name", "../x.cube") })
        assertEquals("This project file is damaged.", broken { effectsOf(this).put("sharpen", -1) })
        assertEquals("This project file is damaged.", broken { effectsOf(this).getJSONArray("hidden").getJSONObject(0).put("width", 0) })
        assertEquals("This project file is damaged.", broken { effectsOf(this).getJSONArray("hidden").getJSONObject(0).put("how", "melt") })
        assertEquals("This project file is damaged.", broken { effectsOf(this).getJSONArray("pictures").getJSONObject(0).put("opacity", 101) })
        assertEquals("This project file is damaged.", broken { effectsOf(this).getJSONArray("drawings").getJSONObject(0).put("figure", "star") })
        assertEquals("This project file is damaged.", broken { effectsOf(this).getJSONArray("drawings").getJSONObject(0).getJSONArray("points").put(0.5) })
        assertEquals("This project file is damaged.", broken { put("rate", "0/1") })
        assertEquals("This project file is damaged.", broken { put("sdr", "perhaps") })
    }

    private val file = EffectFile("00112233445566778899aabbccddeeff.gif", "a.gif")
    private fun moving(vararg points: Pair<Long, Double>) = Moving(points.mapIndexed { i, (at, value) -> MovePoint(at, value, Easing.entries[i % 4]) })
    private val style = LayerStyle(
        Placing(moving(0L to 0.25, 500L to 0.75), moving(0L to 0.5, 500L to -1.0), moving(0L to 1.0, 9L to 2.5, 10L to 0.5), moving(5L to -90.0), moving(0L to 0.0, 100L to 100.0, 200L to 50.5, 300L to 0.0)),
        Box(0.25, 0.0, 0.5, 1.0), KeyColor(0x10F020, 55, 5, KeyMatrix.Bt601), Mask(MaskShape.Vignette, Box(0.125, 0.25, 0.5, 0.5), 30), Blend.Multiply, -6.5,
    )
    private val layered = draft.copy(
        layers = listOf(
            LayerTrack(listOf(
                Layer(LayerContent.Video(Segment(c, 2..7, Effects(turn = 90), Motion(silent = true))), 0, style), Layer(LayerContent.Image(file, 2_000_000), 240_000),
                Layer(LayerContent.Animation(file, false, 1_000_000), 3_000_000, LayerStyle(blend = Blend.Overlay)),
            ), muted = true, locked = true),
            LayerTrack(hidden = true),
            LayerTrack(listOf(Layer(LayerContent.Text("Two\nlines", 500_000, 100, 0x123456, TitleEdge.Box), 7), Layer(LayerContent.Video(Segment(a, 0..9)), 500_007))),
        ),
        beats = Beats(listOf(5, 500_000), 120.5, -20_000),
    )

    /** Version 5 brought all of Phase 6 at once. */
    @Test
    fun transitionsLayersAndBeatsComeBackTheSame() {
        val long = Draft(Timeline.of(listOf(a.whole(), b.whole())))
        val transition = long.withTransition(1, Transition(TransitionKind.Zoom, 400_000))!!
        val photos = Draft(Timeline.of(listOf(Segment(a, 0..0, motion = Motion(holdUs = 3_000_000)), Segment(b, 0..0, motion = Motion(holdUs = 3_000_000)))))
            .withTransition(1, Transition(TransitionKind.Crossfade, 1_000_000))!!.goToEnd().copy(atEnd = false)
        val mixed = processed.copy(sound = processed.sound!!.map { it.copy(mixed = true, ducking = Ducking(20, 100, 1500)) })
        for (changed in listOf(layered, draft.copy(layers = listOf(LayerTrack())), draft.copy(beats = Beats()), transition, transition.copy(frame = 119, named = listOf(NamedMarker(95, "x"))), photos, mixed)) {
            val saved = projectOf(changed)
            assertEquals(5, JSONObject(saved.toJson()).getInt("version"))
            assertEquals(saved, Project.fromJson(saved.toJson()))
            val videos = saved.sources.map { s -> listOf(a, b, c).first { "$it" == s.name } }
            assertEquals(changed, Project.fromJson(saved.toJson()).toDraft(videos, if (saved.sounds.isEmpty()) emptyList() else listOf(music)))
        }
        assertEquals("the video of a layer comes last", listOf("a", "b", "c"), projectOf(layered).sources.map { it.name })
        assertEquals("also if it was opened first", listOf("b", "a"), projectOf(Draft(Timeline.of(b), layers = listOf(LayerTrack(listOf(Layer(LayerContent.Video(Segment(a, 0..9)))))))).sources.map { it.name })
    }

    @Test
    fun damagedLayersAreRefused() {
        val long = Draft(Timeline.of(listOf(a.whole(), b.whole()))).withTransition(1, Transition(TransitionKind.Zoom, 400_000))!!.copy(layers = layered.layers, beats = layered.beats)
        val text = projectOf(long).toJson()
        assertEquals(long, Project.fromJson(text).toDraft(listOf(a, b, c)))
        fun JSONObject.item(track: Int, i: Int) = getJSONArray("layers").getJSONObject(track).getJSONArray("items").getJSONObject(i)
        fun JSONObject.style() = item(0, 0).getJSONObject("style")
        for (change in listOf<JSONObject.() -> Unit>(
            { getJSONArray("segments").getJSONObject(1).getJSONObject("transition").put("lengthUs", 1) }, { getJSONArray("segments").getJSONObject(1).getJSONObject("transition").put("kind", "melt") },
            { item(0, 0).getJSONObject("video").put("source", 3) }, { item(0, 0).getJSONObject("video").put("last", 10) }, { item(0, 0).remove("video") },
            { item(0, 0).getJSONObject("video").put("transition", JSONObject().put("kind", "wipe").put("lengthUs", 100_000)) }, { item(0, 0).put("startUs", -1) },
            { item(0, 1).getJSONObject("content").put("lengthUs", 0) }, { item(0, 1).getJSONObject("content").getJSONObject("image").put("name", "../a.gif") }, { getJSONArray("layers").getJSONObject(0).remove("locked") },
            { style().put("blend", "burn") }, { style().put("volumeDb", 13) }, { style().getJSONObject("mask").put("softness", 101) }, { style().getJSONObject("mask").put("width", 0.9) },
            { style().getJSONObject("key").put("strength", 101) }, { style().getJSONObject("crop").put("left", -0.1) }, { style().getJSONArray("x").getJSONObject(1).put("atUs", 400) },
            { style().getJSONArray("scale").getJSONObject(1).put("value", 0) }, { style().getJSONArray("turn").getJSONObject(0).put("easing", "bounce") }, { style().put("opacity", org.json.JSONArray()) },
            { getJSONObject("beats").put("perMinute", 401) }, { getJSONObject("beats").put("found", org.json.JSONArray(listOf(5, 4))) },
        )) JSONObject(text).apply(change).toString().let { assertEquals(it, "This project file is damaged.", failure(it)) }
        val overlap = JSONObject(text).apply { item(0, 1).put("startUs", 5) }.toString()
        assertThrows("the videos say how long layers are", IllegalArgumentException::class.java) { Project.fromJson(overlap).toDraft(listOf(a, b, c)) }
    }

    @Test
    fun markersAtOnePlaceComeBack() {
        val nothing = draft.copy(markers = Markers(5, 5))
        assertEquals(nothing, Project.fromJson(projectOf(nothing).toJson()).toDraft(listOf(a, b)))
    }

    private val music = FakeSound("music", 2, 123_456_789)
    private val processed = draft.copy(sound = listOf(
        SoundTrack(SoundFrom.Added(music, 1), "fra", true, -1500, Level.Gain(-3.5), 44100, Channels.Map(listOf(1, null)), Encoding(SoundCodec.Mp3, 256),
            SoundShape(Compression.Medium, 3, -12, 12, pitch = -7), tempo = 150),
        SoundTrack(SoundFrom.Videos(0), "und", false, 250, Level.Normalized(Peak(-12.25, draft.exportSegments, draft.exportStartUs)), channels = Channels.Mix(6),
            fadeInMs = 1500, fadeOutMs = 10_000, curve = listOf(CurvePoint(0, -40.0), CurvePoint(1_234_567, 12.0), CurvePoint(2_000_000, -3.5))),
        SoundTrack(SoundFrom.Videos(0), level = Level.Normalized(Peak(null, draft.exportSegments, draft.exportStartUs)), encoding = Encoding(SoundCodec.Flac, bits = 24)),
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

    /** Version 3 did not know how the sound can be shaped, and would lose it without a word. */
    @Test
    fun whatOlderVersionsWouldLoseOfTheSoundNeedsVersion4() {
        val plain = SoundTrack(SoundFrom.Videos(0), shiftMs = 20)
        fun version(track: SoundTrack) = JSONObject(projectOf(draft.copy(sound = listOf(track))).toJson()).getInt("version")
        assertEquals(3, version(plain))
        for (track in listOf(plain.copy(shape = SoundShape(bassDb = 3)), plain.copy(fadeInMs = 100), plain.copy(fadeOutMs = 100), plain.copy(curve = listOf(CurvePoint(0, -3.0))), SoundTrack(SoundFrom.Added(music), tempo = 150)))
            assertEquals("$track", 4, version(track))
    }

    /** Version 6 did not know that noise can be taken out. */
    @Test
    fun noiseRemovalIsSavedAndNeedsVersion7() {
        val cleaned = draft.copy(sound = listOf(SoundTrack(SoundFrom.Videos(0), shape = SoundShape(noise = 60))))
        val text = projectOf(cleaned).toJson()
        assertEquals(7, JSONObject(text).getInt("version"))
        assertEquals(cleaned, Project.fromJson(text).toDraft(listOf(a, b)))
        val wrong = JSONObject(text).apply { getJSONArray("tracks").getJSONObject(0).getJSONObject("shape").put("noise", 101) }.toString()
        assertEquals("This project file is damaged.", failure(wrong))
    }

    @Test
    fun peaksOfAnotherPartAreNotSaved() {
        val read = Project.fromJson(projectOf(processed.mark(0..3)).toJson()).toDraft(listOf(a, b), listOf(music))
        assertEquals(Level.Normalized(), read.sound!![1].level)
    }

    @Test
    fun damagedAudioSettingsAreRefused() {
        fun changedTrack(change: JSONObject.() -> Unit) =
            JSONObject(projectOf(processed).toJson()).apply { getJSONArray("tracks").getJSONObject(0).change() }.toString()
        for (text in listOf<JSONObject.() -> Unit>(
            { put("sound", 1) }, { put("track", -1) }, { put("gainDb", 31) }, { put("rate", 1) }, { put("language", "x") }, { remove("shiftMs") },
            { getJSONObject("convert").put("codec", "midi") }, { put("map", org.json.JSONArray(listOf(1, 2, 3))) },
            { getJSONObject("shape").put("compression", "loud") }, { getJSONObject("shape").put("bass", 13) }, { getJSONObject("shape").remove("treble") },
            { getJSONObject("shape").put("pitch", 13) }, { put("tempo", 401) }, { put("fadeInMs", 10_001) }, { put("fadeOutMs", -1) },
            { put("curve", org.json.JSONArray().put(JSONObject().put("atUs", 5).put("db", 0)).put(JSONObject().put("atUs", 5).put("db", 1))) },
            { put("curve", org.json.JSONArray().put(JSONObject().put("atUs", 5).put("db", 12.5))) },
        ).map(::changedTrack)) assertEquals(text, "This project file is damaged.", failure(text))
        val videos = JSONObject(projectOf(processed).toJson()).apply { getJSONArray("tracks").getJSONObject(1).put("tempo", 120) }.toString()
        assertEquals("only an added file has a tempo", "This project file is damaged.", failure(videos))
    }

    @Test
    fun wrongFilesAreRefused() {
        assertTrue(failure("{}").startsWith("This is not"))
        assertTrue(failure(changed { put("version", 8) }).contains("newer version"))
        val damaged = listOf(
            "", "[", project.toJson().dropLast(20), changed { remove("segments") }, changed { put("position", 16) },
            changed { put("position", -1) }, changed { getJSONObject("markers").put("end", 17) },
            changed { getJSONObject("markers").put("start", 14) }, changed { getJSONArray("named").getJSONObject(0).put("frame", 16) },
            changed { getJSONArray("named").getJSONObject(0).put("frame", 15) }, changed { getJSONArray("named").getJSONObject(0).put("name", " ") },
            changed { getJSONArray("segments").getJSONObject(0).put("source", 2) },
            changed { getJSONArray("segments").getJSONObject(0).put("last", 30) },
            changed { getJSONArray("segments").getJSONObject(1).put("first", 30) },
            changed { put("segments", org.json.JSONArray()) },
            changed { put("subtitles", org.json.JSONArray("""[{"language":"eng","name":"","default":true,"files":[]}]""")) },
            changed { put("subtitles", org.json.JSONArray("""[{"language":"eng","name":"","default":true,"files":[{"video":0,"file":"a","text":"x"},{"video":9,"file":"a","text":"x"}]}]""")) },
        )
        for (text in damaged) assertEquals(text, "This project file is damaged.", failure(text))
    }
}
