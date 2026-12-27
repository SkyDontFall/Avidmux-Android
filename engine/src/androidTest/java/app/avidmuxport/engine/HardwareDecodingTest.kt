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
        parts: List<Segment> = shuffled(video),
    ): LongArray {
        val edit = Edit(video, parts, ExportMode.Reencode, tracks = emptyList(), phoneDecoder = byPhone, video = settings)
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
                assumeTrue(software.contentEquals(settled(software) { packets(video, false, settings) }))
                assertTrue("$name, $side", software.contentEquals(settled(software) { packets(video, true, settings) }))
            }
        }
    }

    /**
     * One phone's encoder makes another file from the same bytes in about 1 of 250 runs: the first packet is the same, and all others differ. Only
     * then the export is made again, at most twice. A picture that is wrong each time stays wrong, and one that is wrong elsewhere looks different.
     */
    private fun settled(usual: LongArray, export: () -> LongArray): LongArray {
        fun isOtherRun(p: LongArray) = p.size == usual.size && p[0] == usual[0] && (1..<p.size).all { p[it] != usual[it] }
        var made = export()
        repeat(2) { if (isOtherRun(made)) made = export() }
        return made
    }

    /**
     * The same export makes the same file with the phone's H.264 and HEVC encoders. Encoders take blocks of 16 by 16, and FFmpeg gives them a
     * picture of that size. Below and right of a picture whose size is not a multiple of 16, the encoder once got what was in its buffer before
     * (bug 35 in BUGS_FIXED.md). Now the last row and column are repeated. 200 lines also give a width of 356.
     */
    @Test
    fun theSameExportMakesTheSameFile() = Clips.open("size_1920x1080.mp4").use { video ->
        for (encoder in listOf(VideoEncoder.PhoneH264, VideoEncoder.PhoneHevc)) for (side in listOf(0, 180, 200)) {
            val settings = VideoSettings(encoder, 6_000, side = side)
            val made = List(4) { packets(video, false, settings) }
            // The rare other file of the encoder (see settled) may be one of them.
            val usual = made.groupBy { it.toList() }.maxBy { it.value.size }.value.first()
            fun isOtherRun(p: LongArray) = p.size == usual.size && p[0] == usual[0] && (1..<p.size).all { p[it] != usual[it] }
            val wrong = made.count { !it.contentEquals(usual) && !isOtherRun(it) }
            assertEquals("$encoder, $side: exports unlike the others", 0, wrong)
            assertTrue("$encoder, $side: fewer than three alike", made.count { it.contentEquals(usual) } >= 3)
        }
    }

    /**
     * The same as thePhonesEncoderMakesTheSameFile, but with sizes that are multiples of 16, which bug 35 never touched.
     * The encoder can drop the change of a single sample. That each one is right is what everyKindGivesTheSamePictures shows.
     */
    @Test
    fun thePhonesEncoderGetsTheSamePictures() {
        var compared = 0
        for ((name, side) in listOf("size_1280x720.mp4" to 0, "size_1920x1080.mp4" to 720, "size_hlg_1920x1080.mp4" to 720, "vp9.mp4" to 144)) Clips.open(name).use { video ->
            if (phoneDecoder(video.info).problem != null) return@use
            val settings = VideoSettings(VideoEncoder.PhoneHevc, 6_000, side = side)
            var software = packets(video, false, settings)
            val second = settled(software) { packets(video, false, settings) }
            if (!software.contentEquals(second)) {
                // Perhaps the first one was the rare one.
                software = second
                assumeTrue(software.contentEquals(packets(video, false, settings)))
            }
            fun byPhone(parts: List<Segment> = shuffled(video)) = settled(software) { packets(video, true, settings, parts) }
            assertTrue("$name, $side", software.contentEquals(byPhone()))
            compared++
            // The change is only in the lowest bit of 10, which an encoder may leave out.
            if (video.info.bitDepth > 8) return@use
            // One wrong sample and two frames in the wrong order show in the file from there on.
            val place = video.index.count - 2 * (video.index.count / 3) + 5  // of frame 5, as the last part comes first
            fun firstWrong(other: LongArray) = software.indices.firstOrNull { software[it] != other.getOrNull(it) }
            breakPhoneDecoder(changeAt = 5)
            assertEquals("$name, $side: one sample", place, firstWrong(byPhone()))
            breakPhoneDecoder()
            val (last, first, middle) = shuffled(video)
            val swapped = listOf(0..4, 6..6, 5..5, 7..first.frames.last).map { Segment(video, it) }
            assertEquals("$name, $side: two frames", place, firstWrong(byPhone(listOf(last) + swapped + middle)))
            // From the second packet on, an error can look like the rare other file.
            val start = last.frames.first
            val early = listOf(start..start, start + 2..start + 2, start + 1..start + 1, start + 3..last.frames.last).map { Segment(video, it) }
            assertEquals("$name, $side: the second frame", 1, firstWrong(byPhone(early + first + middle)))
        }
        assertTrue("nothing was compared", compared > 0)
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
