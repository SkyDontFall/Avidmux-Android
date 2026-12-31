// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import androidx.annotation.OptIn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** How large the picture is: paused, with the default settings and no message, between the same system bars, without a cutout. */
@OptIn(UnstableApi::class)
class PictureSizeTest : ScreenTest() {
    /** Without decoders, the app says that it cannot play the video, and that takes room. */
    @get:Rule(order = 0) val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    @Before
    fun forgetDecoders() = MediaCodecUtil.clearDecoderInfoCache()

    /** The size of the picture in version 0.3.0, in dp, measured with this test. The thin frame around the picture came later. */
    private class Case(val clip: String, val screen: String, val width: Float, val height: Float)

    private val before = listOf(
        Case("size_1920x1080.mp4", PORTRAIT, 341.5f, 192f),
        Case("size_1080x1920.mp4", PORTRAIT, 108f, 192f),
        Case("size_1920x1080.mp4", LANDSCAPE, 436.5f, 245.5f),
        Case("size_1080x1920.mp4", LANDSCAPE, 175.5f, 312f),
    )

    private fun showSystemBars() {
        val px = (BAR * screen.activity.resources.displayMetrics.density).toInt()
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, px, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, px)).build()
        screen.runOnUiThread { ViewCompat.dispatchApplyWindowInsets(screen.activity.window.decorView, insets) }
        screen.waitForIdle()
    }

    @Test
    fun largerThanBeforeOrAsLargeAsTheScreen() {
        val now = before.map { case ->
            turn(case.screen)
            open(case.clip)
            waitFor("picture") { state.picture != null }
            showSystemBars()
            assertEquals("no message", listOf(null, null, null), listOf(state.message, state.playbackProblem, state.soundProblem))
            val picture = screen.onNodeWithContentDescription("Current frame").getUnclippedBoundsInRoot()
            picture("size_${case.clip.substringBefore('.')}_${case.screen.take(5)}")
            picture.width.value to picture.height.value
        }
        val list = before.zip(now) { case, (w, h) -> "${case.clip} on ${case.screen}: $w x $h dp, before ${case.width} x ${case.height}" }
        for ((case, size) in before zip now) {
            val (width, height) = Regex("w(\\d+)dp-h(\\d+)dp").find(case.screen)!!.destructured
            val fills = size.first >= width.toFloat() - FRAME - 1 || size.second >= height.toFloat() - 2 * BAR - FRAME - 1
            assertTrue(list.toString(), size.first >= case.width - FRAME && size.second >= case.height - FRAME && (fills || size.first > case.width))
        }
        System.getenv("SCREENSHOTS")?.let { File(it, "sizes.txt").writeText(list.joinToString("\n")) }
    }

    private companion object {
        const val PORTRAIT = "w360dp-h800dp-port-xhdpi"
        const val LANDSCAPE = "w800dp-h360dp-land-xhdpi"
        const val BAR = 24
        const val FRAME = 2
    }
}
