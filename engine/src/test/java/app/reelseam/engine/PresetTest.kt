// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetTest {
    private val small = FakeFootage("small", 100)
    private val large = FakeFootage("large", 40, times = LongArray(41) { it * 33_366L }, info = FakeFootage.info(width = 1920, audio = 2))

    private fun draft(footage: Footage) = Draft(Timeline.of(listOf(footage.whole())))

    private fun made(): Preset {
        val edited = draft(small)
            .withEffects(0..<100) { it.effects.copy(turn = 90, grade = Grade(brightness = 10), sharpen = 30, fadeIn = Fade(0, 400_000)) }
            .copy(canvas = PictureSize(720, 1280))
            .withSound(small) { tracks -> tracks.map { it.copy(level = Level.Gain(-6.0), shiftMs = 200, shape = SoundShape(bassDb = 3, noise = 40)) } }
        val export = ExportChoices(Container.Mkv, name = "holiday", video = VideoSettings(quality = Quality.High))
        return Preset.of("Upright", "{name}_up", edited, small, export, reencodes = false)
    }

    @Test
    fun keepsOnlyWhatFitsAnyVideo() {
        val preset = made()
        assertTrue("a turned picture needs an encoder", preset.reencodes)
        assertNull(preset.export.name)
        assertNull("times of one video are not kept", preset.picture.fadeIn)
        assertEquals(0, preset.sound!!.shiftMs)
        assertEquals(preset, Preset.fromJson(preset.toJson()))
    }

    @Test
    fun appliesToAVideoOfAnotherSizeAndRate() {
        val fade = draft(large).withEffects(0..<40) { it.effects.copy(fadeOut = Fade(0, 100_000)) }
        val (draft, export, problems) = made().applyTo(fade, large)
        assertEquals(emptyList<String>(), problems)
        val effects = draft.timeline.segments.single().effects
        assertEquals(Effects(turn = 90, grade = Grade(brightness = 10), sharpen = 30, fadeOut = Fade(0, 100_000)), effects)
        assertEquals(PictureSize(720, 1280), draft.canvas)
        assertEquals(Container.Mkv, export.container)
        assertEquals(Quality.High, export.video!!.quality)
        val tracks = draft.soundTracks(large)
        assertEquals(2, tracks.size)
        assertTrue(tracks.all { it.level == Level.Gain(-6.0) && it.shape.bassDb == 3 && it.shiftMs == 0 })
    }

    @Test
    fun saysWhatCannotBeDone() {
        val cropped = draft(large).withEffects(0..<40) { it.effects.copy(crop = Crop(0, 0, 100, 100), deinterlaced = false) }
        val silent = FakeFootage("silent", 40, info = FakeFootage.info(audio = 0))
        val preset = made().copy(picture = made().picture.copy(deinterlaced = true))
        val applied = preset.applyTo(cropped, large)
        assertNull(applied.draft.timeline.segments.single().effects.crop)
        assertEquals(2, applied.problems.size)
        assertEquals(1, made().applyTo(draft(silent), silent).problems.size)
    }

    @Test
    fun aPlainEditMakesAPresetThatCopies() {
        val preset = Preset.of("Copy", "{name}", draft(small), small, ExportChoices(Container.Mp4), reencodes = false)
        assertTrue(!preset.reencodes)
        assertNull(preset.sound)
        val applied = preset.applyTo(draft(large), large)
        assertNull(applied.draft.sound)
        assertNull(applied.draft.output(large))
    }
}
