// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The files in `resources/projects` are as each version of the format was written: 3 and 4 by the code of 0.5.0, 1 and 2 after the
 * code of commit d2b3e65 and of 0.3.0. They must never change, or projects of users can no longer be opened.
 */
class OldProjectsTest {
    private val a = FakeFootage("a", 100)
    private val b = FakeFootage("b", 30)
    private val music = FakeSound("music", 2, 123_456_789)

    private val cuts = Draft(Timeline.of(listOf(Segment(b, 5..9), Segment(a, 20..29), Segment(b, 0..0))), Markers(3, 13), 7)
    private val withSound = cuts.copy(sound = listOf(
        SoundTrack(SoundFrom.Added(music, 1), "fra", true, -1500, Level.Gain(-3.5), 44100, Channels.Map(listOf(1, null)), Encoding(SoundCodec.Mp3, 256)),
        SoundTrack(SoundFrom.Videos(0), "und", false, 250, Level.Normalized(Peak(-12.25, cuts.exportSegments, cuts.exportStartUs)), channels = Channels.Mix(6)),
    ))
    private val withNames = withSound.copy(
        markers = Markers(5, 5), named = listOf(NamedMarker(0, "Start"), NamedMarker(15, "Ünïcode \"end\"")),
        subtitles = listOf(SubtitleTrack(SubtitlesFrom.Videos(1), "deu", "", true), SubtitleTrack(SubtitlesFrom.Added(SubtitleFile("a.srt", "1\n00:00:00,000 --> 00:00:01,000\nHi\n"), b), "eng", "Added", false)),
        sound = listOf(withSound.sound!![0], SoundTrack(SoundFrom.Videos(0), level = Level.Normalized())),
    )
    private val effects = Effects(90, mirrored = true, crop = Crop(2, 4, 200, 100), fill = Fill.Cut, fadeOut = Fade(0, 1_000_000, Fade.WHITE, sound = false),
        tilt = -123, border = 0x1565C0, blurred = true, zoom = Zoom(ZoomPart.ALL, ZoomPart.middle(2.0), 40_000, 900_000), deinterlaced = true,
        grade = Grade(5, 6, -7, 8, EffectFile("00112233445566778899aabbccddeeff.cube", "a.cube")), denoise = 100, sharpen = 25,
        hidden = listOf(Area(0.0, 0.5, 0.5, 0.5, path = listOf(PathStep(0, 0.25, 0.75), PathStep(40_000, 0.5, 0.75))), Area(0.25, 0.25, 0.125, 0.125, Hiding.Fill)),
        pictures = listOf(Overlay(EffectFile("00112233445566778899aabbccddeeff.png", "logo.png"), 1.5, -0.25, 0.75, 0.5, 50, Span(0, 900_000))),
        drawings = listOf(Drawing(Figure.Oval, listOf(Point(0.25, 0.25), Point(0.75, 0.875)), Fade.BLACK, 4)),
        titles = listOf(Title("Title\nsecond line", 0.5, 0.5, 5, 140, Fade.BLACK, TitleEdge.Box, Span(null, 500_000))), subtitles = Burn(track = 0, size = 75))
    private val withEffects = withNames.withEffects(5..14) { effects }.withSpeed(0..4, null, 50, 200, keepsPitch = false)
        .withMotion(15..15, null) { Motion(silent = true) }.freeze(2_000_000, false)!!
        .copy(canvas = PictureSize(1080, 1920), rate = FrameRate(30000, 1001), sdr = true, sound = listOf(
            withSound.sound!![0].copy(shape = SoundShape(Compression.Medium, 3, -12, 12, pitch = -7), tempo = 150),
            SoundTrack(SoundFrom.Videos(0), fadeInMs = 1500, fadeOutMs = 10_000, curve = listOf(CurvePoint(0, -40.0), CurvePoint(1_234_567, 12.0))),
        ))
    private val layered = Draft(Timeline.of(listOf(Segment(a, 0..59), Segment(b, 0..29)))).withTransition(1, Transition(TransitionKind.Zoom, 400_000))!!.let {
        it.copy(
            subtitles = withNames.subtitles, beats = Beats(listOf(5, 500_000), 120.5, -20_000), layers = listOf(LayerTrack(listOf(Layer(LayerContent.Video(Segment(a, 0..9)), 200_000)), muted = true)),
            sound = listOf(
                SoundTrack(SoundFrom.Videos(0), mixed = true),
                SoundTrack(SoundFrom.Added(music, 0), mixed = true, ducking = Ducking(20, 100, 1500)),
            ),
        )
    }
    private val video = VideoSettings(VideoEncoder.X264, 2500, Quality.Small, Effort.Slow, true, 10, 720)

    private fun text(version: Int) = javaClass.getResource("/projects/version-$version.avidmux")!!.readText()

    private fun check(version: Int, expected: Draft, export: ExportChoices) {
        val project = Project.fromJson(text(version))
        val draft = project.toDraft(listOf(a, b), if (project.sounds.isEmpty()) emptyList() else listOf(music))
        assertEquals(expected, draft)
        assertEquals(export, project.export)
        // Saved again, it is what 0.5.0 made of it, but for the app's new name in "format".
        assertEquals(maxOf(3, version), JSONObject(project.toJson()).getInt("version"))
        if (version >= 3) assertEquals(text(version).replace("avidmuxport-project", "reelseam-project"), project.toJson() + "\n")
    }

    @Test fun version1() = check(1, cuts, ExportChoices(Container.Mp4, Sound.Original))
    @Test fun version2() = check(2, withSound, ExportChoices(Container.Mkv, Sound.Converted))
    @Test fun version3() = check(3, withNames, ExportChoices(Container.Mov, name = "x", look = Look(270, 239, 100), leaveOut = emptySet(), chapters = false, video = video))
    @Test fun version4() = check(4, withEffects, ExportChoices(Container.Mp4, name = "x", video = VideoSettings(fileSize = 25_000_000)))
    /** Written by the code of 0.7.0. */
    @Test fun version5() = check(5, layered, ExportChoices(Container.Mkv, name = "x"))
}
