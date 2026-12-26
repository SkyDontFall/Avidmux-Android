// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import app.avidmuxport.engine.Burn
import app.avidmuxport.engine.Container
import app.avidmuxport.engine.Conversion
import app.avidmuxport.engine.Crop
import app.avidmuxport.engine.Edit
import app.avidmuxport.engine.EffectFile
import app.avidmuxport.engine.Effects
import app.avidmuxport.engine.EngineException
import app.avidmuxport.engine.Figure
import app.avidmuxport.engine.Hiding
import app.avidmuxport.engine.Effort
import app.avidmuxport.engine.ExportMode
import app.avidmuxport.engine.Fade
import app.avidmuxport.engine.Fill
import app.avidmuxport.engine.FrameRate
import app.avidmuxport.engine.PictureSize
import app.avidmuxport.engine.Speed
import app.avidmuxport.engine.TitleEdge
import app.avidmuxport.engine.VideoEncoder
import app.avidmuxport.engine.VideoSettings
import app.avidmuxport.engine.VideoSource
import app.avidmuxport.engine.ZoomPart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** The panel in which the user chooses effects. */
class EffectsPanelTest : ScreenTest() {
    private val effects get() = draft.timeline.segments.map { it.effects }

    private fun tap(text: String) {
        screen.onNodeWithText(text).performScrollTo().performClick()
        screen.waitForIdle()
    }

    /** Opens the menu that shows [now], and takes [then]. If several show it, [which] of them, from the top. */
    private fun pick(now: String, then: String, which: Int = 0) {
        screen.onAllNodesWithText(now)[which].performScrollTo().performClick()
        screen.waitForIdle()
        screen.onAllNodesWithText(then).run { get(fetchSemanticsNodes().size - 1) }.performScrollTo().performClick()
        screen.waitForIdle()
    }

    @Test
    fun oneVideo() {
        open("h264_bf.mp4")
        press("Effects: none")
        screen.onNodeWithText("This segment").assertDoesNotExist()
        tap("Turn right")
        assertEquals(listOf(Effects(turn = 90)), effects)
        waitFor("picture") { state.picture?.run { width to height } == 360 to 640 }
        tap("Mirror")
        tap("Turn left")
        assertEquals("a turn is what the user sees", listOf(Effects(turn = 180, mirrored = true)), effects)
        pick("Nothing cut off", "1:1")
        assertEquals(Crop(140, 0, 360, 360), effects[0].crop)
        screen.onNodeWithText("1:1, 360×360").assertExists()
        picture("effects")
        // The numbers count from the sides of the picture as it is seen.
        tap("By hand, straighten")
        screen.onNodeWithContentDescription("Cut off top in pixels").performScrollTo().performTextReplacement("20")
        screen.onNodeWithContentDescription("Cut off top in pixels").performImeAction()
        screen.waitForIdle()
        tap("Done")
        assertEquals(Crop(140, 20, 360, 340), effects[0].crop)
        assertEquals(PictureSize(360, 340), state.output!!.size)
        screen.onNodeWithText("This picture has another shape than the result:").assertDoesNotExist()
        pick("360×340", "1920×1080", 1) // The first one is the crop.
        assertEquals(PictureSize(1920, 1080), draft.canvas)
        tap("Cut off the edges")
        assertEquals(Fill.Cut, effects[0].fill)
        pick("None", "1 s", 1) // The first one is the zoom.
        assertEquals(Fade(0, 1_000_000), effects[0].fadeIn)
        pick("Black", "White")
        assertEquals(Fade(0, 1_000_000, Fade.WHITE), effects[0].fadeIn)
        picture("effects_more")
        press("Undo")
        assertEquals(Fade(0, 1_000_000), effects[0].fadeIn)
        tap("Remove these effects")
        assertEquals(listOf(Effects.NONE), effects)
        press("Close")
        screen.onNodeWithContentDescription("Effects: none").assertIsDisplayed()
    }

    @Test
    fun severalSegments() {
        open("h264_bf.mp4", "insert.mp4")
        val first = draft.timeline.framesOf(0).count()
        // Two parts of the first video, and the other one after them.
        mark(40..59)
        model.deleteMarked()
        model.goTo(10)
        press("Effects: none")
        tap("Turn right")
        assertEquals("all of this video", listOf(90, 90, 0), effects.map { it.turn })
        tap("This segment")
        tap("Flip")
        assertEquals(listOf(true, false, false), effects.map { it.flipped })
        pick("None", "0.5 s", 1)
        assertEquals(listOf(Fade(0, 500_000), null, null), effects.map { it.fadeIn })
        // A part of a segment gets its own.
        press("Close")
        mark(50..69)
        press("Effects: turn, mirror, fade")
        tap("Marked part")
        tap("Mirror")
        assertEquals(listOf(0..39, 60..69, 70..89, 90..<first), draft.timeline.segments.dropLast(1).map { it.frames })
        assertEquals(listOf(false, false, true, false, false), effects.map { it.mirrored })
        picture("effects_segments")
    }

    /** Part F on the screen: colors, sharpen, an area to hide and a drawing, each one undo step, and the still picture shows them. */
    @Test
    fun textAndSubtitlesInThePicture() {
        open("described.mkv")
        press("Effects: none")
        tap("Add text…")
        screen.onNode(hasSetTextAction()).performTextReplacement("First line\nsecond")
        screen.onNodeWithText("Done").performClick()
        screen.waitForIdle()
        assertEquals("First line\nsecond", effects[0].titles.single().text)
        pick("Bottom", "Top left")
        assertEquals(7, effects[0].titles.single().align)
        assertEquals(0.08, effects[0].titles.single().y, 1e-9)
        pick("Outline", "Box")
        assertEquals(TitleEdge.Box, effects[0].titles.single().edge)
        tap("Change")
        screen.onNode(hasSetTextAction()).performTextReplacement("Changed")
        screen.onNodeWithText("Done").performClick()
        screen.waitForIdle()
        assertEquals("Changed", effects[0].titles.single().text)
        // The subtitles of the video's first text track.
        screen.onAllNodesWithText("None").onLast().performScrollTo().performClick()
        screen.waitForIdle()
        screen.onAllNodesWithText("Track 1", substring = true).onLast().performClick()
        screen.waitForIdle()
        assertEquals(Burn(track = 0), effects[0].subtitles)
        pick("100 %", "150 %")
        assertEquals(150, effects[0].subtitles?.size)
        waitFor("the finished picture") { state.pictureFrame == state.wantedPicture && state.picture != null }
        assertNull(state.pictureProblem)
        assertEquals(listOf("text", "subtitles in the picture"), effects[0].names)
        screen.onNodeWithContentDescription("Remove text 1").performScrollTo().performClick()
        screen.waitForIdle()
        assertEquals(emptyList<Any>(), effects[0].titles)
    }

    @Test
    fun colorsAreasAndDrawings() {
        open("h264_bf.mp4")
        press("Effects: none")
        screen.onNodeWithContentDescription("Brightness").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(40f) }
        screen.waitForIdle()
        assertEquals(40, effects[0].grade.brightness)
        screen.onNodeWithText("Sharpen").performScrollTo()
        pick("None", "Medium", 3)
        assertEquals(50, effects[0].sharpen)
        tap("Hide an area…")
        assertEquals(Adjust.Area, state.adjusting?.what)
        waitFor("the picture without the area") { state.pictureFrame == state.wantedPicture }
        val area = screen.onNodeWithContentDescription("The hidden area. Drag its corners, sides or middle")
        // The middle to the left: it stays within the picture.
        area.performTouchInput { down(Offset(width / 2f, height / 2f)); repeat(10) { moveBy(Offset(-width / 10f, 0f)) }; up() }
        screen.waitForIdle()
        assertEquals(0.0, effects[0].hidden.single().left, 0.01)
        tap("Squares")
        assertEquals(Hiding.Pixelate, effects[0].hidden.single().how)
        tap("Done")
        tap("Draw…")
        tap("Box")
        waitFor("the picture to draw on") { state.pictureFrame == state.wantedPicture }
        screen.onNodeWithContentDescription("Draw: drag a finger over the picture")
            .performTouchInput { down(Offset(width * 0.2f, height * 0.2f)); repeat(10) { moveBy(Offset(width / 20f, height / 20f)) }; up() }
        screen.waitForIdle()
        val box = effects[0].drawings.single()
        assertEquals(Figure.Box, box.figure)
        assertEquals(0.2, box.points[0].x, 0.02)
        assertEquals(0.7, box.points[1].y, 0.02)
        tap("Done")
        waitFor("the finished picture") { state.pictureFrame == state.wantedPicture && state.picture != null }
        assertNull(state.pictureProblem)
        picture("effects_part_f")
        screen.onNodeWithText("Remove drawing 1").assertDoesNotExist()
        screen.onNodeWithContentDescription("Remove drawing 1").performScrollTo().performClick()
        screen.waitForIdle()
        assertEquals(emptyList<Any>(), effects[0].drawings)
        press("Undo")
        assertEquals(listOf(box), effects[0].drawings)
        assertEquals(listOf("hidden areas", "colors", "sharpen", "drawings"), effects[0].names)
    }

    /** G1: the effects of a segment go to another one, and one tap shows the frame before and after them. */
    @Test
    fun copyEffectsBeforeAndAfter() {
        open("h264_bf.mp4", "insert.mp4")
        model.goTo(10)
        press("Effects: none")
        screen.onNodeWithText("Show before").assertDoesNotExist()
        screen.onNodeWithContentDescription("Brightness").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(40f) }
        screen.waitForIdle()
        tap("Deinterlace")
        assertEquals(listOf(listOf("deinterlace", "colors"), emptyList()), effects.map { it.names })
        // Only the colors go to the other video.
        tap("deinterlace")
        screen.onNodeWithText("Segment 2", substring = true).performScrollTo().performClick()
        screen.waitForIdle()
        tap("Copy to 1 segment")
        assertEquals(listOf(listOf("deinterlace", "colors"), listOf("colors")), effects.map { it.names })
        assertEquals(40, effects[1].grade.brightness)
        waitFor("the finished picture") { state.pictureFrame == state.wantedPicture && state.picture != null }
        val after = state.picture!!.getPixel(100, 100)
        screen.onNodeWithText("Show before").performClick()
        screen.waitForIdle()
        assertEquals(true, state.showsBefore)
        waitFor("the picture before") { state.pictureFrame == state.wantedPicture && state.picture != null }
        assertEquals(Effects(), state.pictureFrame!!.finish!!.effects)
        assertNotEquals("brighter after", after, state.picture!!.getPixel(100, 100))
        screen.onNodeWithText("Before: show after").performClick()
        screen.waitForIdle()
        assertEquals(false, state.showsBefore)
        // A change shows its result at once.
        screen.onNodeWithText("Show before").performClick()
        screen.waitForIdle()
        screen.onNodeWithContentDescription("Brightness").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(20f) }
        screen.waitForIdle()
        assertEquals(false, state.showsBefore)
    }

    /** G2: the stabilizer examines the video first, and the still picture then shows it stabilized. */
    @Test
    fun stabilizer() {
        open("h264_bf.mp4")
        press("Effects: none")
        tap("Examine and stabilize")
        waitFor("examined") { state.searching == null && state.message != null }
        assertEquals("The picture is stabilized. It is a little larger, so that no edge shows.", state.message)
        val moves = effects[0].steady!!
        assertEquals(draft.timeline.lastFrame + 1, moves.file.readLines().size)
        assertEquals(listOf("stabilize"), effects[0].names)
        model.dismissMessage()
        waitFor("the stabilized picture") { state.pictureFrame == state.wantedPicture && state.picture != null }
        assertNull(state.pictureProblem)
        tap("Remove")
        assertNull(effects[0].steady)
    }

    /** A hidden area follows what it covers (F7), and stands still again on request. */
    @Test
    fun areaFollowsSomething() {
        open("h264_bf.mp4")
        press("Effects: none")
        tap("Hide an area…")
        tap("Done")
        screen.onNodeWithText("Stands still").assertExists()
        tap("Follow from here")
        waitFor("followed") { state.searching == null && state.message != null }
        val area = effects[0].hidden.single()
        val message = state.message!!
        assert(message == "The area follows it to the end of the part." || message.startsWith("Lost it at ")) { message }
        assertEquals(0L, area.path.first().us)
        assertEquals("one step for each frame up to the end or where it lost it", message.startsWith("Lost"), area.path.size < draft.timeline.lastFrame + 1)
        assertEquals(listOf("hidden areas"), effects[0].names)
        model.dismissMessage()
        screen.waitForIdle()
        screen.onNodeWithText("Follows something").assertExists()
        tap("Stop following")
        assertEquals(area.at(0), effects[0].hidden.single())
    }

    /** Files for effects: the engine says why a LUT cannot be used, and how large a picture is. */
    @Test
    fun filesForEffects() {
        val folder = kotlin.io.path.createTempDirectory("effects").toFile()
        val before = EffectFile.folder
        try {
            EffectFile.folder = folder
            val good = EffectFile.store("LUT_3D_SIZE 2\n0 0 0\n1 0 0\n0 1 0\n1 1 0\n0 0 1\n1 0 1\n0 1 1\n1 1 1\n".byteInputStream(), "good.cube")
            assertNull(good.lutProblem())
            assertEquals("This is a 1D LUT. Only 3D LUTs can be used.", EffectFile.store("LUT_1D_SIZE 2\n0 0 0\n".byteInputStream(), "one.cube").lutProblem())
            val picture = java.io.File(clips, "images/png_alpha").listFiles()!!.first { it.name.endsWith(".png") }
            val kept = picture.inputStream().use { EffectFile.store(it, picture.name) }
            assertNotEquals(0, kept.pictureSize().width)
            assertThrows(EngineException::class.java) { good.pictureSize() }
        } finally {
            EffectFile.folder = before
            folder.deleteRecursively()
        }
    }

    @Test
    fun cropAndStraightenByHand() {
        open("h264_bf.mp4")
        press("Effects: none")
        tap("By hand, straighten")
        waitFor("all of the picture") { state.pictureFrame == state.wantedPicture }
        val frame = screen.onNodeWithContentDescription("The part that stays. Drag its corners, sides or middle")
        // The upper left corner to a quarter of the picture.
        frame.performTouchInput { down(Offset(2f, 2f)); repeat(10) { moveBy(Offset(width / 40f, height / 40f)) }; up() }
        screen.waitForIdle()
        val crop = effects[0].crop!!
        assertEquals("$crop", 160.0, crop.left.toDouble(), 24.0)
        assertEquals("$crop", 90.0, crop.top.toDouble(), 14.0)
        assertEquals("the other corner stays", 640 to 360, crop.left + crop.width to crop.top + crop.height)
        assertEquals("all of the picture stays visible", PictureSize(640, 360), state.wantedPicture!!.finish!!.output.size)
        picture("effects_by_hand")
        // The middle moves all of it, but not out of the picture.
        frame.performTouchInput { down(Offset(width * 0.6f, height * 0.6f)); repeat(10) { moveBy(Offset(-width / 10f, 0f)) }; up() }
        screen.waitForIdle()
        assertEquals(crop.copy(left = 0), effects[0].crop)
        press("Undo")
        assertEquals(crop, effects[0].crop)
        press("Undo")
        assertNull(effects[0].crop)
        // Straightened by 5 degrees, the empty corners are cut off, until the user wants to see them.
        screen.onNodeWithContentDescription("Straighten").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(50f) }
        screen.waitForIdle()
        assertEquals(50, effects[0].tilt)
        assertEquals(Crop.within(PictureSize(640, 360), 50), effects[0].crop)
        press("0.1 degrees to the right")
        assertEquals(51, effects[0].tilt)
        assertEquals("cut off again for the new angle", Crop.within(PictureSize(640, 360), 51), effects[0].crop)
        picture("effects_straighten")
        tap("Show the empty corners")
        assertNull(effects[0].crop)
        tap("Reset")
        assertEquals(Effects.NONE, effects[0])
        press("Close")
        waitFor("the frame as it is") { state.adjusting == null && state.pictureFrame == state.currentFrame }
    }

    @Test
    fun hdrToNormalColors() {
        open("hdr10.mp4")
        waitFor("picture") { state.picture != null }
        val before = state.picture!!.run { getPixel(width / 2, height / 2) }
        press("Effects: none")
        tap("Convert to normal colors (SDR)")
        assertEquals(true, draft.sdr)
        assertEquals(Conversion.Video, state.output!!.conversion)
        waitFor("converted picture") { assertNull(state.pictureProblem); state.pictureFrame == state.wantedPicture && state.picture != null }
        assertNotEquals("another color", before, state.picture!!.run { getPixel(width / 2, height / 2) })
        picture("effects_sdr")
        tap("Convert to normal colors (SDR)")
        assertNull("the frames as they are", state.output)
        press("Undo")
        // A picture for a file without HDR gets the colors of a picture instead.
        assertEquals(Conversion.Picture, state.outputFor(PictureFormat.Jpeg)!!.conversion)
        assertEquals(Conversion.Video, state.outputFor(PictureFormat.Png)!!.conversion)
        model.export(Edit(state.main!!.source, draft.exportSegments, ExportMode.Reencode, output = state.output, video = VideoSettings(VideoEncoder.X264, effort = Effort.Fast)), Container.Mp4)
        waitFor("saved") { model.exportState.value.let { it !is ExportState.Running && it != ExportState.Idle } }
        val saved = model.exportState.value as ExportState.Saved
        screen.activity.contentResolver.openFileDescriptor(saved.uri, "r")!!.use { VideoSource.open(it) }.use {
            assertEquals("bt709" to 8, it.info.transfer to it.info.bitDepth)
            assertEquals(false, it.info.isHdr)
        }
    }

    @Test
    fun bordersRateAndZoom() {
        open("h264_bf.mp4")
        press("Effects: none")
        tap("Remove black borders")
        waitFor("searched") { state.searching == null && state.message != null }
        assertEquals("There are no black borders.", state.message)
        model.dismissMessage()
        screen.waitForIdle()
        pick("640×360", "Another size…")
        screen.onNode(hasSetTextAction() and isFocused()).performTextReplacement("400x400")
        screen.onAllNodesWithText("Set").onLast().performClick()
        screen.waitForIdle()
        assertEquals(PictureSize(400, 400), draft.canvas)
        pick("Black", "Blurred picture")
        assertEquals(true, effects[0].blurred)
        waitFor("picture") { state.picture?.run { width to height } == 400 to 400 && state.pictureFrame == state.wantedPicture }
        picture("effects_blurred")
        pick("Blurred picture", "Blue")
        assertEquals(0x1565C0 to false, effects[0].run { border to blurred })
        pick("As it is", "50")
        assertEquals(FrameRate(50, 1), draft.rate)
        screen.onNodeWithText("frames are repeated.", substring = true).assertExists()
        pick("50", "23.976")
        assertEquals(FrameRate(24000, 1001), draft.rate)
        screen.onAllNodesWithText("None")[0].performScrollTo().performClick()
        tap("In, 1.5×")
        assertEquals(ZoomPart.ALL to ZoomPart.middle(1.5), effects[0].zoom!!.run { start to end })
        assertEquals("over the whole segment", 0L to draft.timeline.startUs(draft.timeline.lastFrame), effects[0].zoom!!.run { startUs to endUs })
        pick("In, 1.5×", "By hand…")
        tap("At the start")
        waitFor("all of the picture") { state.pictureFrame == state.wantedPicture }
        screen.onNodeWithContentDescription("The part that stays. Drag its corners, sides or middle")
            .performTouchInput { down(Offset(width - 2f, height - 2f)); repeat(10) { moveBy(Offset(-width / 20f, -height / 20f)) }; up() }
        screen.waitForIdle()
        val start = effects[0].zoom!!.start
        assertEquals("$start", 0.5, start.size, 0.08)
        assertEquals("$start", 0.0, start.left, 0.0)
        assertEquals(ZoomPart.middle(1.5), effects[0].zoom!!.end)
        picture("effects_zoom")
        tap("Done")
        tap("Deinterlace")
        assertEquals(true, effects[0].deinterlaced)
        assertEquals(listOf("zoom", "deinterlace"), effects[0].names)
    }

    @Test
    fun speed() {
        open("h264_bf.mp4")
        press("Effects: none")
        val before = draft.timeline.durationUs
        pick("Normal", "2×")
        assertEquals(Speed(200), draft.timeline.segments[0].speed)
        assertEquals(before / 2, draft.timeline.durationUs)
        tap("Keep the pitch")
        assertEquals(Speed(200, keepsPitch = false), draft.timeline.segments[0].speed)
        picture("effects_speed")
        pick("2×", "Another…")
        screen.onNode(hasSetTextAction() and isFocused()).performTextReplacement("0.8")
        screen.onAllNodesWithText("Set").onLast().performClick()
        screen.waitForIdle()
        assertEquals(Speed(80, keepsPitch = false), draft.timeline.segments[0].speed)
        pick("0.8×", "Normal")
        assertEquals(Speed.NORMAL, draft.timeline.segments[0].speed)
        model.undo()
        assertEquals("undone", 80, draft.timeline.segments[0].speed.percent)
    }

    @Test
    fun rampsAndDirection() {
        open("h264_bf.mp4")
        press("Effects: none")
        val motion = { draft.timeline.segments[0].motion }
        pick("The same", "2×")
        assertEquals(100 to 200, motion().speed.run { percent to ramp?.toPercent })
        tap("Backwards")
        assertEquals("the ramp stays where it is in the video", 100 to 200, motion().speed.run { percent to ramp?.toPercent })
        assertEquals(true, motion().reversed)
        pick("2×", "4×")
        assertEquals("the first speed that is seen", 100 to 400, motion().speed.run { percent to ramp?.toPercent })
        tap("Without its sound")
        assertEquals(listOf("speed", "backwards", "no sound"), motion().names)
        picture("effects_motion")
        tap("Backwards")
        pick("4×", "The same")
        assertEquals(Speed.NORMAL, motion().speed)
        tap("Without its sound")
        assertEquals(true, motion().isUsual)
    }

    @Test
    fun aFrameStays() {
        open("h264_bf.mp4")
        model.goTo(30)
        press("Effects: none")
        fun freeze(seconds: String, soundGoesOn: Boolean) {
            tap("Freeze this frame…")
            screen.onNode(hasSetTextAction() and isFocused()).performTextReplacement(seconds)
            if (soundGoesOn) screen.onNodeWithText("The sound goes on").performClick()
            picture("effects_freeze")
            screen.onAllNodesWithText("Freeze").onLast().performClick()
            screen.waitForIdle()
        }
        val before = draft.timeline.durationUs
        freeze("2.5", soundGoesOn = false)
        assertEquals(before + 2_500_000, draft.timeline.durationUs)
        assertEquals(2_500_000L, draft.timeline.segments[1].motion.holdUs)
        model.undo()
        freeze("1", soundGoesOn = true)
        assertEquals(before, draft.timeline.durationUs)
        assertEquals(30, draft.timeline.segments[1].motion.still)
        model.undo()
        model.changeMotion(draft.timeline.all, null) { it.copy(reversed = true) }
        val back = draft
        freeze("1", soundGoesOn = true)
        assertEquals("nothing changed", back, draft)
        assertEquals("The sound can go on only in a part that is played forwards.", state.message)
    }

    /** The first or the last frame is only the color, whatever is cut away later. */
    @Test
    fun fadesAtBothEnds() {
        open("h264_bf.mp4")
        mark(10..60)
        model.keepMarked()
        val index = draft.timeline.segments[0].source.index
        model.changeFade(draft.timeline.all, null, true, 400_000, Fade.BLACK)
        model.changeFade(draft.timeline.all, null, false, 100_000_000, Fade.WHITE)
        assertEquals(Fade(index.startUs(10), index.startUs(20)), effects[0].fadeIn)
        assertEquals("no longer than the segment", Fade(index.startUs(10), index.startUs(60), Fade.WHITE), effects[0].fadeOut)
        model.goTo(0)
        mark(0..4)
        model.deleteMarked()
        assertEquals("a cut leaves the other frames as they were", Fade(index.startUs(10), index.startUs(20)), effects[0].fadeIn)
        model.changeFade(draft.timeline.all, null, true, 0, Fade.BLACK)
        assertNull(effects[0].fadeIn)
    }
}
