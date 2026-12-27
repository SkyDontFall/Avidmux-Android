// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Text looks on the phone as on the desktop: the same font, drawn by the same libass (F5 in BUILD_PROMPT.md). */
class TextLookTest {
    private fun difference(a: Bitmap, b: Bitmap): Double {
        assertEquals("size", a.width to a.height, b.width to b.height)
        var sum = 0L
        var count = 0
        for (y in 1..<a.height step 3) for (x in 1..<a.width step 3) {
            val (one, two) = a.getPixel(x, y) to b.getPixel(x, y)
            sum += abs(Color.red(one) - Color.red(two)) + abs(Color.green(one) - Color.green(two)) + abs(Color.blue(one) - Color.blue(two))
            count += 3
        }
        return sum.toDouble() / count
    }

    /** text_look.png is what app/src/test's EffectsTest drew on the desktop. */
    @Test
    fun textLooksAsOnTheDesktop() {
        TextFont.from(InstrumentationRegistry.getInstrumentation().targetContext)
        val wanted = InstrumentationRegistry.getInstrumentation().context.assets.open("text_look.png").use { BitmapFactory.decodeStream(it) }
        Clips.open(TEXT_LOOK_CLIP).use { video ->
            val output = OutputPicture(video, video.info.seenSize)
            StillDecoder(video).use { decoder ->
                val made = decoder.render(TEXT_LOOK_FRAME, finish = Finish(TEXT_LOOK, output))
                val plain = decoder.render(TEXT_LOOK_FRAME, finish = Finish(Effects.NONE, output))
                assertTrue("the text changes enough of the picture", difference(plain, made) > 3)
                val off = difference(made, wanted)
                assertTrue("not as on the desktop: $off", off < 0.5)
            }
        }
    }
}
