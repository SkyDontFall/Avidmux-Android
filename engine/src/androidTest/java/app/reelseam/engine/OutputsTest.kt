// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.media.MediaMetadataRetriever.METADATA_KEY_LOCATION
import android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The file types that exports can have, as Android's own reader and decoders see them. */
class OutputsTest {
    private val problems = mutableListOf<String>()

    /** Notes what goes wrong, so that one run shows everything. */
    private fun attempt(name: String, run: () -> String) {
        val text = try { run() } catch (e: Throwable) { "FAILS: $e".also { problems += "$name: ${e.message}" } }
        println("$name: $text")
    }

    /** How Android names what FFmpeg calls [codec]. It tells MPEG-1 and MPEG-2 apart nowhere. */
    private fun mime(codec: String): String? = when {
        codec.startsWith("pcm_") -> "audio/raw"
        else -> mapOf(
            "h264" to "video/avc", "hevc" to "video/hevc", "vp8" to "video/x-vnd.on2.vp8", "vp9" to "video/x-vnd.on2.vp9", "av1" to "video/av01",
            "mpeg4" to "video/mp4v-es", "mpeg1video" to "video/mpeg2", "mpeg2video" to "video/mpeg2", "mjpeg" to "video/x-motion-jpeg",
            "aac" to "audio/mp4a-latm", "ac3" to "audio/ac3", "eac3" to "audio/eac3", "mp3" to "audio/mpeg", "mp2" to "audio/mpeg-L2",
            "opus" to "audio/opus", "vorbis" to "audio/vorbis", "flac" to "audio/flac", "alac" to "audio/alac",
        )[codec]
    }

    /** What the phone's decoder makes of the video track, or null if it has none for it or that fails. */
    private fun phoneCodes(file: File): List<Int>? = runCatching { mutableListOf<Int>().also { phoneDecodes(file, it) } }.getOrNull()

    /** Holds [Container.androidFinds] against this phone. What it decodes right in the clip has to come out right. */
    @Test
    fun picturesThatAndroidFinds() {
        val clips = listOf(
            "h264_bf.mp4", "h264_10.mp4", "hevc_bf.mp4", "hevc10.mov", "hdr10.mp4", "mpeg1.mpg", "mpeg2.mp4", "mpeg4.mp4", "mjpeg.mov", "vp8.mkv", "vp9.mp4",
            "vp9_10.mp4", "av1.mp4", "av1_10.mp4", "prores.mov", "dnxhr.mov", "wmv2.mkv", "msmpeg4v3.mkv",
        )
        val decoded = mutableSetOf<String>()
        for (name in clips) Clips.open(name).use { source ->
            val codec = source.info.codec
            val decodes = phoneCodes(Clips.file(name)) == source.codes(0..source.index.lastFrame)
            if (decodes) decoded += name
            val range = source.index.snapForCopy(source.index.count / 2..source.index.lastFrame)!!
            val want = source.codes(range)
            for (c in Container.entries) if (!c.isRaw && Exporter.pictureProblem(source, c) == null) attempt("$codec, ${source.info.bitDepth}-bit, in ${c.label}") {
                exported(Edit(source, listOf(Segment(source, range)), ExportMode.Copy, tracks = emptyList()), c) { _, file ->
                    val found = phoneTracks(file)
                    assertEquals("Android finds $found", c.androidFinds(codec), mime(codec) in found)
                    if (!decodes || !c.androidFinds(codec)) return@exported
                    // Android's reader leaves out the last frame of every TS file.
                    assertEquals("the phone's decoder", if (c == Container.Ts) want.dropLast(1) else want, phoneCodes(file))
                }
                (if (c.androidFinds(codec)) "found" else "not found") + if (decodes) "" else ". This phone does not decode the clip itself"
            }
        }
        assertEquals(emptyList<String>(), problems)
        // Every phone must decode these, or nothing would have been compared for them.
        assertEquals(emptySet<String>(), setOf("h264_bf.mp4", "hevc_bf.mp4", "vp8.mkv", "vp9.mp4") - decoded)
    }

    @Test
    fun soundThatAndroidFinds() {
        val files = listOf(
            "sounds/beep.m4a", "sounds/beep.ac3", "sounds/beep.eac3", "sounds/beep.flac", "sounds/beep.mp3", "sounds/beep.ogg", "sounds/beep.wav",
            "sounds/beep24.wav", "sounds/vorbis.ogg", "mpeg2.mpg", "mpeg2_dts.vob", "mpeg4.mov",
        )
        for (c in Container.entries.filter { !it.isRaw }) Clips.open(if (c == Container.Mpg) "mpeg2.mpg" else "h264_bf.mp4").use { source ->
            for (name in files) Clips.openSound(name).use { sound ->
                val codec = sound.tracks[0].codec
                val edit = Edit(source, listOf(Segment(source, 0..source.index.lastFrame)), ExportMode.Copy, tracks = listOf(SoundTrack(SoundFrom.Added(sound))))
                val plan = Exporter.planSound(edit, c).single()
                if (plan.format == null) attempt("$codec in ${c.label}") {
                    var text = "not found"
                    exported(edit, c) { _, file ->
                        val found = phoneTracks(file)
                        assertEquals("Android finds $found", c.androidFinds(codec), mime(codec) in found)
                        if (!c.androidFinds(codec)) return@exported
                        // The test phone's decoder for ALAC fails with the original too, and once took the whole process with it.
                        val phone = if (codec == "alac") null else phoneSound(file)
                        text = "found, " + if (phone?.samples == null) "but this phone does not decode it"
                        else "off by %.1f ms".format(checkBeeps(codec, edit.segments, phone.beepsAfter(phonePictureStart(file)), 0.05) * 1000)
                    }
                    text
                }
            }
        }
        assertEquals(emptyList<String>(), problems)
    }

    /** What the phone's own encoder makes, in each file type. A turned video has to stand upright, wherever that is stored. */
    @Test
    fun encodedForEveryFileType() {
        for (name in listOf("h264_bf.mp4", "rot90.mp4")) Clips.open(name).use { source ->
            val range = 31..75
            val segments = listOf(Segment(source, range))
            for (c in Container.entries) {
                if (Exporter.encodeProblem(c) != null) continue
                attempt("$name into ${c.label}") {
                    val edit = Edit(source, segments, ExportMode.Reencode)
                    val rotation = source.info.rotation
                    fun VideoSource.codesUpright(frames: IntRange) =
                        StillDecoder(this).use { d -> frames.map { d.render(it, 640).turnedBack(rotation).barcode() } }
                    val want = source.codesUpright(range)
                    if (c.isRaw) return@attempt raw(edit, c) { file ->
                        val codec = Exporter.newPicture(edit, c).codec
                        assertEquals("frames", want, phoneDecodesRaw(file, codec, rotation))
                        codec
                    }
                    var sync = 0.0
                    exported(edit, c) { out, file ->
                        assertEquals("rotation", if (c.storesLook) rotation else 0, out.info.rotation)
                        assertEquals("frames", want, out.codesUpright(0..out.index.lastFrame))
                        sync = checkBeeps(name, segments, beepsIn(out.sound(0), RATE), 0.005)
                        assertEquals("found", c.androidFinds(out.info.codec), mime(out.info.codec) in phoneTracks(file))
                    }
                    "${Exporter.newPicture(edit, c).codec}, sound off by %.1f ms".format(sync * 1000)
                }
            }
        }
        assertEquals(emptyList<String>(), problems)
    }

    /** Turning and reshaping leave the picture as it is, and Android sees that it is turned, except in MKV files. */
    @Test
    fun aNewLookWithoutEncoding() {
        for (name in listOf("h264_bf.mp4", "rot90.mp4")) Clips.open(name).use { source ->
            val whole = 0..source.index.lastFrame
            for (c in Container.entries.filter { it.storesLook }) for (look in listOf(Look(90), Look(180, 4, 3), Look(270, 1, 1), Look(0, 21, 9))) attempt("$name in ${c.label}, $look") {
                exported(Edit(source, listOf(Segment(source, whole)), ExportMode.Copy, look = look), c) { out, file ->
                    val total = (source.info.rotation + look.turn) % 360
                    assertEquals("rotation", total, out.info.rotation)
                    assertEquals("packets", Native.videoPacketHashes(source.handle, 0, whole.last).asList(), Native.videoPacketHashes(out.handle, 0, whole.last).asList())
                    MediaMetadataRetriever().use {
                        it.setDataSource(file.path)
                        assertEquals("rotation as Android sees it", if (c.androidTurns) "$total" else "0", it.extractMetadata(METADATA_KEY_VIDEO_ROTATION))
                    }
                }
                "right"
            }
        }
        assertEquals(emptyList<String>(), problems)
    }

    /** Subtitles, chapters and facts do not get in the way of Android's reader, and it finds a place only if the user wants that. */
    @Test
    fun whatFilesSayAboutThemselves() {
        for (name in listOf("described.mp4", "described.mov", "described.mkv")) Clips.open(name).use { source ->
            val segments = listOf(Segment(source, 60..119), Segment(source, 0..29))
            val want = source.codes(60..119) + source.codes(0..29)
            for (c in Container.entries.filter { it.storesLook }) for (mode in ExportMode.entries) for (told in listOf(false, true)) attempt("$name in ${c.label}, $mode, ${if (told) "with" else "without"} the place") {
                val extras = Extras(if (told) emptySet() else Extras.PRIVATE, listOf(Chapter(0, "One"), Chapter(2_400_000, "Two")))
                exported(Edit(source, segments, mode, extras = extras), c) { out, file ->
                    val found = phoneTracks(file)
                    assertTrue("Android finds $found", "video/avc" in found && "audio/mp4a-latm" in found)
                    assertEquals("the phone's decoder", want, phoneCodes(file))
                    assertEquals("subtitles", source.info.subtitles.size, out.info.subtitles.size)
                    assertEquals("chapters", listOf("One", "Two"), out.info.chapters.map { it.name })
                    // Only MKV files hold all that others say about it.
                    assertEquals("place", if (!told) 0 else if (c == Container.Mkv) source.info.tagsOf(Fact.Place).size else 1, out.info.tagsOf(Fact.Place).size)
                    MediaMetadataRetriever().use {
                        it.setDataSource(file.path)
                        // Android looks for a place in MP4 and MOV files only.
                        val place = it.extractMetadata(METADATA_KEY_LOCATION)
                        // MP4 files need a text of a certain length, so there can be zeros at its end.
                        assertEquals("place as Android sees it", if (told && c != Container.Mkv) "+12.9716+077.5946/" else null, place?.replace(Regex("0*/$"), "/"))
                    }
                }
                "right"
            }
        }
        assertEquals(emptyList<String>(), problems)
    }

    @Test
    fun whatFileTypesCannotHoldIsSaid() {
        Clips.open("rot90.mp4").use { assertTrue("on its side" in Exporter.pictureProblem(it, Container.Ts)!!) }
        Clips.open("h264_bf.mp4").use {
            assertNull(Exporter.pictureProblem(it, Container.Ts))
            assertTrue("cannot hold H.264" in Exporter.pictureProblem(it, Container.Mpg)!!)
        }
        assertTrue("MPEG-2" in Exporter.encodeProblem(Container.Mpg)!!)
    }

    /** Such files say no times, so this engine does not open them. */
    private fun <T> raw(edit: Edit, container: Container, use: (File) -> T): T {
        val file = File.createTempFile("out", "." + container.extension, InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
        try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE).use { Exporter.export(edit, container, it) }
            return use(file)
        } finally {
            file.delete()
        }
    }

    private fun Bitmap.turnedBack(turned: Int): Bitmap =
        if (turned == 0) this else Bitmap.createBitmap(this, 0, 0, width, height, Matrix().apply { postRotate(-turned.toFloat()) }, false)
}
