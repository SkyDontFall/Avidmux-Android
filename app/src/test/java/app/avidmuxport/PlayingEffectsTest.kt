// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.graphics.Matrix
import android.os.ParcelFileDescriptor
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.RgbMatrix
import app.avidmuxport.engine.Crop
import app.avidmuxport.engine.Effects
import app.avidmuxport.engine.Fade
import app.avidmuxport.engine.Fill
import app.avidmuxport.engine.OutputPicture
import app.avidmuxport.engine.PictureSize
import app.avidmuxport.engine.Segment
import app.avidmuxport.engine.Timeline
import app.avidmuxport.engine.VideoSource
import app.avidmuxport.engine.Zoom
import app.avidmuxport.engine.ZoomPart
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** ExoPlayer's effects while playing put the picture where the engine puts it. The clip is 640 by 360. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [HostParcelFileDescriptor::class])
class PlayingEffectsTest {
    @get:Rule val host = HostEngine()

    private fun <T> withClip(use: (VideoSource) -> T): T =
        ParcelFileDescriptor.open(File(clips, "h264_bf.mp4"), ParcelFileDescriptor.MODE_READ_ONLY).use { VideoSource.open(it) }.use(use)

    /** Where points of the picture, -1 to 1 with y up, end up in the output, in the same terms. */
    private fun PlayedPlace.map(vararg points: Float): FloatArray = points.copyOf().also { visible.mapPoints(it); placed.mapPoints(it) }

    private fun Matrix.map(vararg points: Float): FloatArray = points.copyOf().also { mapPoints(it) }

    private fun assertNear(message: String, expected: FloatArray, actual: FloatArray) = assertArrayEquals(message, expected, actual, 0.002f)

    @Test
    fun withoutEffectsEverythingStays() = withClip { video ->
        val place = placeOf(Segment(video, 0..9), 0, PictureSize(640, 360))
        assertNear("corners", floatArrayOf(-1f, 1f, 1f, -1f, 0f, 0f), place.map(-1f, 1f, 1f, -1f, 0f, 0f))
    }

    @Test
    fun theCropFillsTheOutput() = withClip { video ->
        val crop = Segment(video, 0..9, Effects(crop = Crop(160, 90, 320, 180)))
        val place = placeOf(crop, 0, PictureSize(640, 360))
        // The corners of the crop are a quarter of the way in.
        assertNear("corners of the crop", floatArrayOf(-1f, 1f, 1f, -1f), place.map(-0.5f, 0.5f, 0.5f, -0.5f))
        // What lies outside of it is outside of the output as well, so it is cut off.
        assertNear("outside", floatArrayOf(-2f, 2f), place.visible.map(-1f, 1f))
    }

    @Test
    fun turnedAndMirrored() = withClip { video ->
        val turned = placeOf(Segment(video, 0..9, Effects(turn = 90)), 0, PictureSize(360, 640))
        assertNear("turned clockwise, the top left corner goes to the top right", floatArrayOf(1f, 1f, -1f, -1f), turned.map(-1f, 1f, 1f, -1f))
        val mirrored = placeOf(Segment(video, 0..9, Effects(mirrored = true)), 0, PictureSize(640, 360))
        assertNear("mirrored", floatArrayOf(1f, 1f), mirrored.map(-1f, 1f))
        val flipped = placeOf(Segment(video, 0..9, Effects(flipped = true)), 0, PictureSize(640, 360))
        assertNear("flipped", floatArrayOf(-1f, -1f), flipped.map(-1f, 1f))
        val both = placeOf(Segment(video, 0..9, Effects(turn = 90, mirrored = true)), 0, PictureSize(360, 640))
        assertNear("turned, then mirrored", floatArrayOf(-1f, 1f), both.map(-1f, 1f))
    }

    @Test
    fun theOutputShapeAndHowItIsFilled() = withClip { video ->
        val square = PictureSize(640, 640)
        fun corners(fill: Fill) = placeOf(Segment(video, 0..9, Effects(fill = fill)), 0, square).map(-1f, 1f, 1f, -1f)
        assertNear("borders above and below", floatArrayOf(-1f, 0.5625f, 1f, -0.5625f), corners(Fill.Borders))
        assertNear("stretched", floatArrayOf(-1f, 1f, 1f, -1f), corners(Fill.Stretch))
        // Cut: the middle 360 of 640 columns fill the width.
        val cut = placeOf(Segment(video, 0..9, Effects(fill = Fill.Cut)), 0, square)
        assertNear("cut", floatArrayOf(-1f, 1f, 1f, -1f), cut.map(-0.5625f, 1f, 0.5625f, -1f))
    }

    @Test
    fun zoomAndStraighten() = withClip { video ->
        val zoom = Zoom(ZoomPart.ALL, ZoomPart.middle(2.0), 1_000_000, 2_000_000)
        val zoomed = Segment(video, 0..149, Effects(zoom = zoom))
        assertNear("before it starts", floatArrayOf(-1f, 1f), placeOf(zoomed, 500_000, PictureSize(640, 360)).map(-1f, 1f))
        assertNear("halfway, 4/3 as large", floatArrayOf(-1f, 1f), placeOf(zoomed, 1_500_000, PictureSize(640, 360)).map(-0.75f, 0.75f))
        assertNear("at the end", floatArrayOf(-1f, 1f), placeOf(zoomed, 3_000_000, PictureSize(640, 360)).map(-0.5f, 0.5f))
        // 45 degrees clockwise: the middle stays, and a point right of it goes down.
        val tilted = placeOf(Segment(video, 0..9, Effects(tilt = 450)), 0, PictureSize(640, 360))
        val (x, y) = tilted.map(0.5f, 0f).let { it[0] to it[1] }
        assertNear("middle", floatArrayOf(0f, 0f), tilted.map(0f, 0f))
        // 160 pixels right of the middle become 113 to the right and 113 down.
        val side = 160 * kotlin.math.sqrt(0.5f)
        assertEquals("right", side / 320, x, 0.002f)
        assertEquals("down", -side / 180, y, 0.002f)
    }

    @Test
    fun fades() = withClip { video ->
        val segment = Segment(video, 0..149, Effects(fadeIn = Fade(0, 1_000_000), fadeOut = Fade(4_000_000, 5_000_000, Fade.WHITE)))
        fun colors(us: Long) = placeOf(segment, us, PictureSize(640, 360)).colors.let { listOf(it[0], it[5], it[10], it[12], it[13], it[14], it[15]) }
        assertEquals("half of the picture, the rest black", listOf(0.5f, 0.5f, 0.5f, 0f, 0f, 0f, 1f), colors(500_000))
        assertEquals("all of it", listOf(1f, 1f, 1f, 0f, 0f, 0f, 1f), colors(2_000_000))
        assertEquals("a quarter to white", listOf(0.75f, 0.75f, 0.75f, 0.25f, 0.25f, 0.25f, 1f), colors(4_250_000))
        assertEquals("all white", listOf(0f, 0f, 0f, 1f, 1f, 1f, 1f), colors(5_000_000))
    }

    /** The player counts from where playing started; each frame gets the effects of its own segment, at its time in the video. */
    @Test
    fun eachFrameGetsItsSegment() = withClip { video ->
        val first = Segment(video, 30..59, Effects(mirrored = true))
        val second = Segment(video, 120..149, Effects(fadeIn = Fade(4_800_000, 6_800_000)))
        val output = OutputPicture(video, PictureSize(640, 360))
        val effects = PlayingEffects(Timeline.of(listOf(first, second)), output)
        val visible = effects.list[0] as MatrixTransformation
        val colors = effects.list[3] as RgbMatrix
        effects.startUs = 500_000
        assertNear("in the first segment, mirrored", floatArrayOf(1f, 1f), visible.getMatrix(0).map(-1f, 1f))
        // At 25 frames a second, the first segment lasts 1.2 s. 1.4 s into the edit is frame 125 of the video, at 5 s.
        assertEquals("a tenth of the fade", 0.1f, colors.getMatrix(900_000, false)[0], 0.001f)
        assertNear("not mirrored", floatArrayOf(-1f, 1f), visible.getMatrix(900_000).map(-1f, 1f))
    }
}
