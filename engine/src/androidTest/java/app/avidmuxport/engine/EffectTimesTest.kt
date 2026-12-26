// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How long each effect takes for a 1080p frame on this phone (A2 and G3 in BUILD_PROMPT.md), and the stabilizer's examination (G2), and that each one of Part F works here
 * and gives the same picture when stepping back. The times go to the log with the tag EffectTimes and to files/results/effect_times.txt.
 */
class EffectTimesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun files(): Pair<EffectFile, EffectFile> {
        EffectFile.folder = File(context.cacheDir, "effects")
        val cube = buildString {
            append("LUT_3D_SIZE 17\n")
            for (b in 0..16) for (g in 0..16) for (r in 0..16) append("${0.1 + 0.8 * r / 16} ${g / 16.0} ${(b / 16.0) * (b / 16.0)}\n")
        }
        val lut = EffectFile.store(cube.byteInputStream(), "test.cube")
        val logo = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.argb(160, 255, 200, 0)) }
        val png = File(context.cacheDir, "logo.png").apply { outputStream().use { logo.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        return lut to png.inputStream().use { EffectFile.store(it, "logo.png") }
    }

    private fun sameBitmap(a: Bitmap, b: Bitmap) = a.width == b.width && a.height == b.height && IntArray(a.width * a.height).let { pa ->
        val pb = IntArray(pa.size)
        a.getPixels(pa, 0, a.width, 0, 0, a.width, a.height)
        b.getPixels(pb, 0, b.width, 0, 0, b.width, b.height)
        pa.contentEquals(pb)
    }

    @Test
    fun timeOfEachEffect() {
        val (lut, logo) = files()
        TextFont.from(context)
        val lines = mutableListOf<String>()
        for (name in listOf("size_1920x1080.mp4", "size_hlg_1920x1080.mp4")) Clips.open(name).use { video ->
            val size = video.info.seenSize
            val output = OutputPicture(video, size)
            // G2: how long vid.stab takes to examine a frame, and moves that surely change the picture, to time the stabilized frames.
            val examined = System.nanoTime()
            video.examineShake(0..29)
            lines += "$name, examining the shake: %.1f ms for each frame".format((System.nanoTime() - examined) / 1e6 / 30)
            val moves = EffectFile.store((0 until video.index.count).joinToString("") { "${video.index.startUs(it)} 0.01 -0.005 0.002 3\n" }.byteInputStream(), "moves.stab")
            val cases = linkedMapOf(
                "nothing" to Effects.NONE,
                "crop, turn, resize, fade (the usual ones)" to Effects(turn = 180, crop = Crop(0, 0, size.width - 240, size.height - 136), fadeIn = Fade(0, 10_000_000)),
                "colors" to Effects(grade = Grade(10, 20, -30, 40)),
                "LUT" to Effects(grade = Grade(lut = lut)),
                "sharpen" to Effects(sharpen = 50),
                "denoise" to Effects(denoise = 50),
                "hidden area, blur" to Effects(hidden = listOf(Area(0.3, 0.3, 0.4, 0.4, Hiding.Blur))),
                "hidden area, squares" to Effects(hidden = listOf(Area(0.3, 0.3, 0.4, 0.4, Hiding.Pixelate))),
                "hidden area, filled" to Effects(hidden = listOf(Area(0.3, 0.3, 0.4, 0.4, Hiding.Fill))),
                "picture on top" to Effects(pictures = listOf(Overlay(logo, 16.0 / 9, 0.6, 0.1, 0.3))),
                "drawings" to Effects(drawings = listOf(Drawing(Figure.Arrow, listOf(Point(0.1, 0.1), Point(0.6, 0.5)), thickness = 16), Drawing(Figure.Oval, listOf(Point(0.2, 0.2), Point(0.8, 0.9))))),
                "text" to TEXT_LOOK,
                "stabilizer" to Effects(steady = moves),
            )
            val first = 20
            val frames = first until first + 15
            var base = 0.0
            StillDecoder(video).use { decoder ->
                val plain = decoder.render(first, finish = Finish(Effects.NONE, output))
                for ((what, effects) in cases) {
                    val finish = Finish(effects, output)
                    val start = decoder.render(first, finish = finish)
                    if (effects != Effects.NONE && effects.turn == 0) assertTrue("$name: $what changes nothing", !sameBitmap(start, plain))
                    val t = System.nanoTime()
                    for (k in frames) decoder.render(k, finish = finish)
                    val ms = (System.nanoTime() - t) / 1e6 / frames.count()
                    if (what == "nothing") base = ms
                    // Stepping back gives the same picture, also for effects that look at the frames around.
                    assertTrue("$name: $what after stepping back", sameBitmap(decoder.render(first, finish = finish), start))
                    lines += "$name, $what: %.1f ms for each frame, %.1f ms more than nothing".format(ms, ms - base)
                }
            }
        }
        lines.forEach { Log.i("EffectTimes", it) }
        File(context.filesDir, "results").apply { mkdirs() }.resolve("effect_times.txt").writeText(lines.joinToString("\n", postfix = "\n"))
        assertNotEquals(0, lines.size)
        assertEquals(28, lines.size)
    }
}
