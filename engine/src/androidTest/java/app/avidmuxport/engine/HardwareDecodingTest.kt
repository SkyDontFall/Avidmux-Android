// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import java.util.concurrent.ConcurrentSkipListMap
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** The phone's decoder has to give the same pictures as software. */
class HardwareDecodingTest {
    @After
    fun repair() = breakPhoneDecoder()

    private fun all(video: VideoSource) = listOf(Segment(video, 0..video.index.lastFrame))

    /** All of it in three parts, the last one first, so that the decoder has to jump back and into the middle of a group of frames. */
    private fun shuffled(video: VideoSource): List<Segment> {
        val third = video.index.count / 3
        return listOf(2 * third..video.index.lastFrame, 0..<third, third..<2 * third).filterNot { it.isEmpty() }.map { Segment(video, it) }
    }

    /**
     * SVT-AV1 makes the same packets from the same pictures, so these show whether every frame is the same and in its place.
     * What x264 makes depends on how many processor cores Android gives the app at that moment.
     */
    private fun packets(
        video: VideoSource, byPhone: Boolean, settings: VideoSettings = VideoSettings(VideoEncoder.SvtAv1, quality = Quality.Highest, effort = Effort.Fast),
    ): LongArray {
        val edit = Edit(video, shuffled(video), ExportMode.Reencode, tracks = emptyList(), phoneDecoder = byPhone, video = settings)
        return Clips.export(edit, Container.Mp4).use { Native.videoPacketHashes(it.handle, 0, it.index.lastFrame) }
    }

    @Test
    fun everyKindGivesTheSamePictures() {
        val kinds = ConcurrentSkipListMap<String, Int>()
        val problems = CopyOnWriteArrayList<String>()
        Clips.all().parallelStream().forEach { file ->
            try {
                Clips.open(file).use { video ->
                    val decoder = phoneDecoder(video.info)
                    kinds.merge("${decoder.codec} ${decoder.bitDepth}-bit: ${decoder.problem ?: "compared"}", 1, Int::plus)
                    if (decoder.problem != null) return@use
                    phoneDecoderDifference(all(video))?.let { problems += "${file.name}: $it" }
                    if (!packets(video, true).contentEquals(packets(video, false))) problems += "${file.name}: the exports differ"
                }
            } catch (e: Exception) {
                problems += "${file.name}: $e"
            }
        }
        kinds.forEach { (kind, count) -> println("$kind, $count clips") }
        assertEquals(emptyList<String>(), problems.sorted())
        assertTrue("nothing was compared", kinds.keys.any { "compared" in it })
    }

    /** The phone's encoder gets the pictures of the phone's decoder without any change, if they keep their size. */
    @Test
    fun thePhonesEncoderMakesTheSameFile() {
        for (name in listOf("size_1920x1080.mp4", "size_hlg_1920x1080.mp4", "vp9.mp4")) Clips.open(name).use { video ->
            if (phoneDecoder(video.info).problem != null) return@use
            for (side in listOf(0, 180)) {
                val settings = VideoSettings(VideoEncoder.PhoneHevc, 6_000, side = side)
                val software = packets(video, false, settings)
                // Not every phone's encoder needs to make the same file twice.
                assumeTrue(software.contentEquals(packets(video, false, settings)))
                assertTrue("$name, $side", software.contentEquals(packets(video, true, settings)))
            }
        }
    }

    @Test
    fun whatGoesWrongIsNoticed() = Clips.open("h264_bf.mp4").use { video ->
        assumeTrue(phoneDecoder(video.info).problem == null)
        assertNull(phoneDecoderDifference(all(video)))
        breakPhoneDecoder(changeAt = 5)
        assertEquals("The phone's H.264 decoder shows frame 5 differently than it should be.", phoneDecoderDifference(all(video)))
        breakPhoneDecoder(failAt = 100)
        val failure = assertThrows(PhoneDecoderException::class.java) { packets(video, true) }
        assertEquals("The phone's H.264 decoder stopped at frame 100.", failure.message)
    }
}
