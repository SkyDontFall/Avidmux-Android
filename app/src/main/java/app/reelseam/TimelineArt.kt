// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Process
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.reelseam.engine.EngineException
import app.reelseam.engine.Footage
import app.reelseam.engine.FrameIndex
import app.reelseam.engine.LoudnessReader
import app.reelseam.engine.Mixing
import app.reelseam.engine.SoundPiece
import app.reelseam.engine.SoundTrack
import app.reelseam.engine.SourceFrame
import app.reelseam.engine.StillDecoder
import app.reelseam.engine.Timeline
import app.reelseam.engine.VideoSource
import app.reelseam.engine.pieces
import app.reelseam.engine.sourceTrack
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

/** The sound of a track of this edit, in [count] columns of [columnUs] each, from column number [first] on. */
data class WaveWindow(val timeline: Timeline, val main: VideoSource, val track: SoundTrack, val columnUs: Long, val first: Long, val count: Int)

/** How loud each column of [window] is, as exports have it, 1 being full scale. NaN is not known yet. */
class Wave(val window: WaveWindow, val peaks: FloatArray)

/** A small picture on the timeline, from [startUs] to [endUs] of the edited video. */
data class Slot(val startUs: Long, val endUs: Long, val picture: SourceFrame)

/**
 * The small pictures for this part of a timeline. [usPerHeight] says how much time is as wide as the pictures are high.
 * They stay at their place when the view moves, and in their segment when others change. Each shows a keyframe near its
 * place. With only a few frames in each, these are shown exactly, and a picture begins and ends with its frames.
 */
fun slots(timeline: Timeline, fromUs: Double, toUs: Double, usPerHeight: Double): List<Slot> = buildList {
    val last = timeline.segmentAt(timeline.frameAt(toUs.toLong()))
    for (i in timeline.segmentAt(timeline.frameAt(fromUs.toLong()))..last) {
        val segment = timeline.segments[i]
        val frames = segment.frames
        val index = segment.source.index
        val begin = timeline.startUsOf(i)
        val wide = segment.source.info.displayAspect.coerceIn(0.5, 2.4) * usPerHeight
        fun stepFor(us: Double) = SMALLEST_SLOT_US shl log2(us / SMALLEST_SLOT_US).roundToInt().coerceIn(0, 40)
        fun steps(from: Long, until: Long, step: Long) = (from / step..(until - 1) / step).map { maxOf(from, it * step) to minOf(until, (it + 1) * step) }
        val fromHere = (fromUs.toLong() - begin).coerceIn(0, segment.durationUs - 1)
        val toHere = (toUs.toLong() - begin).coerceIn(fromHere, segment.durationUs - 1)
        if (segment.motion.still != null || segment.motion.holdUs > 0) {
            val same = SourceFrame(segment.source, segment.shownAt(0))
            val step = stepFor(wide)
            for ((a, b) in steps(fromHere / step * step, minOf(segment.durationUs, (toHere / step + 1) * step), step)) add(Slot(begin + a, begin + b, same))
            continue
        }
        if (segment.motion.isForward && segment.motion.speed.isNormal) {
            val step = SMALLEST_SLOT_US shl log2(wide / SMALLEST_SLOT_US).roundToInt().coerceIn(0, 40)
            val start = index.startUs(frames.first)
            val end = index.endUs(frames.last)
            // From the source's clock to that of the edited video.
            val shift = begin - start
            val seen = maxOf(start, fromUs.toLong() - shift)..minOf(end - 1, toUs.toLong() - shift)
            if (seen.isEmpty()) continue
            val frameUs = (end - start).toDouble() / frames.count()
            if (step >= FEW_FRAMES * frameUs && index.hasKeyframeIn(frames)) {
                for (n in seen.first / step..seen.last / step) {
                    val from = maxOf(start, n * step)
                    val to = minOf(end, (n + 1) * step)
                    add(Slot(from + shift, to + shift, SourceFrame(segment.source, index.keyframeNear((from + to) / 2, frames))))
                }
                continue
            }
            val few = 1 shl log2(wide / frameUs).roundToInt().coerceIn(0, 30)
            for (n in index.frameAt(seen.first) / few..index.frameAt(seen.last) / few) {
                val first = maxOf(frames.first, n * few)
                val to = minOf(frames.last, n * few + few - 1)
                val picture = SourceFrame(segment.source, (first + to) / 2)
                val from = index.startUs(first)
                val length = index.endUs(to) - from
                // A frame that is shown for long has its picture several times.
                val times = (length / wide).roundToLong().coerceAtLeast(1)
                for (k in (seen.first - from).coerceAtLeast(0) * times / length..(seen.last - from).coerceAtMost(length - 1) * times / length)
                    add(Slot(from + length * k / times + shift, from + length * (k + 1) / times + shift, picture))
            }
            continue
        }
        val start = index.startUs(segment.frames.first)
        val end = index.endUs(segment.frames.last)
        // As much of the source as is that wide.
        val step = stepFor(wide * (end - start) / segment.durationUs)
        val places = listOf(fromHere, toHere).map { segment.placeAt(it.toDouble()).toLong().coerceIn(start, end - 1) }.sorted()
        val shown = steps(places[0] / step * step, places[1] / step * step + step, step).map { (a, b) -> maxOf(start, a) to minOf(end, b) }
        for ((a, b) in if (segment.motion.reversed) shown.asReversed() else shown) {
            val (x, y) = listOf(a, b).map { begin + segment.timeAt(it.toDouble()).roundToLong() }.sorted()
            add(Slot(x, y, SourceFrame(segment.source, index.keyframeNear((a + b) / 2, frames))))
        }
    }
}

private const val SMALLEST_SLOT_US = 1000L

/** With at least this many frames in a small picture, a keyframe near them will do. Any other frame takes longer to decode. */
private const val FEW_FRAMES = 8

private fun FrameIndex.hasKeyframeIn(frames: IntRange) = isKeyframe(frames.first) || keyframeAfter(frames.first).let { it != null && it <= frames.last }

/** Only one of these [frames], as others are not in the edit. */
private fun FrameIndex.keyframeNear(us: Long, frames: IntRange): Int {
    val frame = frameAt(us).coerceIn(frames)
    if (isKeyframe(frame)) return frame
    return listOfNotNull(keyframeBefore(frame), keyframeAfter(frame)).filter { it in frames }.minByOrNull { abs(startUs(it) - us) } ?: frame
}

/**
 * One thread that ends by itself when it has had no work for a while. Nobody shuts it down, as a file that was being opened when
 * the screen ended is closed on it later.
 */
fun idleEndingThread(factory: ThreadFactory = Executors.defaultThreadFactory()): ExecutorService =
    ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, LinkedBlockingQueue(), factory).apply { allowCoreThreadTimeOut(true) }

/**
 * Makes the small pictures and the waveform of the timeline, for the part on screen only and on a thread of its own, and
 * keeps them in [openCache]. [keyOf] says what tells a file from all others, or null if it is not open anymore.
 */
class TimelineArt(openCache: () -> ArtCache, private val keyOf: (AutoCloseable) -> String?, private val onProblem: (Exception) -> Unit) {
    private val executor = idleEndingThread { work ->
        Thread({
            // Decoders for playing and stepping go first.
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            work.run()
        }, "timeline art")
    }
    private val thread = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + thread)
    private val cache by lazy(openCache)

    private val wantedWave = MutableStateFlow<WaveWindow?>(null)
    private val wantedPictures = MutableStateFlow<List<SourceFrame>>(emptyList())
    private val _wave = MutableStateFlow<Wave?>(null)
    private val _pictures = MutableStateFlow<Map<SourceFrame, ImageBitmap>>(emptyMap())
    val wave: StateFlow<Wave?> = _wave.asStateFlow()
    val pictures: StateFlow<Map<SourceFrame, ImageBitmap>> = _pictures.asStateFlow()

    // All of this is used on the one thread only.
    private val closed: MutableSet<AutoCloseable> = Collections.newSetFromMap(WeakHashMap())
    /** For keyframes, or for any frame. */
    private val decoders = LinkedHashMap<Pair<VideoSource, Boolean>, StillDecoder>(4, 0.75f, true)
    private val readers = LinkedHashMap<Heard, LoudnessReader>(4, 0.75f, true)
    private val shown = LinkedHashMap<SourceFrame, ImageBitmap>(64, 0.75f, true)
    private val blocks = LinkedHashMap<String, ShortArray>(64, 0.75f, true)
    /** What could not be decoded, so that nobody tries again and again. */
    private val failed: MutableSet<Any> = mutableSetOf()

    /** A track of a file, mixed in this way. */
    private data class Heard(val file: AutoCloseable, val track: Int, val mixing: Mixing)

    init {
        // Both take turns, as each gives way after every picture or block.
        scope.launch {
            wantedWave.collectLatest { window ->
                if (window != null) makeWave(window)
                delay(IDLE_MS)
                closeReaders { true }
            }
        }
        scope.launch {
            wantedPictures.collectLatest { frames ->
                makePictures(frames)
                delay(IDLE_MS)
                closeDecoders { true }
            }
        }
    }

    /** What to show from now on. Null means no waveform. */
    fun want(window: WaveWindow?) {
        wantedWave.value = window
    }

    fun want(pictures: List<SourceFrame>) {
        wantedPictures.value = pictures
    }

    /** Runs [then] once this file is no longer in use here. */
    fun release(file: AutoCloseable, then: () -> Unit) = executor.execute {
        closed += file
        closeDecoders { it == file }
        closeReaders { it.file == file }
        shown.keys.removeAll { it.source == file }
        failed.removeAll { it is SourceFrame && it.source == file || it is Heard && it.file == file }
        then()
    }

    /** Stops everything, then runs [then]. */
    fun close(then: () -> Unit) {
        scope.cancel()
        executor.execute {
            closeDecoders { true }
            closeReaders { true }
            then()
        }
    }

    private fun closeDecoders(which: (VideoSource) -> Boolean) = decoders.entries.removeAll { (use, d) -> which(use.first).also { if (it) d.close() } }
    private fun closeReaders(which: (Heard) -> Boolean) = readers.entries.removeAll { (heard, r) -> which(heard).also { if (it) r.close() } }

    /** Runs [work], and does not try it for [what] again if that cannot be decoded. */
    private inline fun <T> trying(what: Any, work: () -> T): T? = if (what in failed) null else try {
        work()
    } catch (e: EngineException) {
        onProblem(e)
        failed += what
        null
    }

    // Small pictures

    private suspend fun makePictures(wanted: List<SourceFrame>) {
        for (frame in wanted) {
            if (shown[frame] != null) continue
            yield()
            val source = frame.source as VideoSource
            if (source in closed) continue
            shown[frame] = trying(frame) { smallPicture(source, frame.frame) } ?: continue
            for (old in shown.keys.toList()) {
                if (shown.size <= MAX_PICTURES) break
                if (old !in wanted) shown -= old
            }
            _pictures.value = shown.toMap()
        }
    }

    private fun smallPicture(source: VideoSource, frame: Int): ImageBitmap? {
        val name = ArtCache.nameFor("picture $frame of ${keyOf(source) ?: return null}")
        val kept = cache.read(name)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        val picture = kept ?: run {
            val rough = source.index.isKeyframe(frame)
            val use = source to rough
            if (use !in decoders && decoders.size >= MAX_OPEN) decoders.remove(decoders.keys.first())!!.close()
            val made = decoders.getOrPut(use) { StillDecoder(source, rough) }.render(frame, PICTURE_SIDE)
            cache.write(name, ByteArrayOutputStream().also { made.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray())
            made
        }
        picture.prepareToDraw()
        return picture.asImageBitmap()
    }

    // The waveform

    private suspend fun makeWave(window: WaveWindow) {
        if (window.main in closed || window.timeline.segments.any { it.source as VideoSource in closed }) return
        val pieces = trying(window.track.from) { window.track.pieces(window.main, window.timeline.segments) } ?: return
        val mixing = Mixing.of(window.track, window.track.sourceTrack(window.main, window.timeline.segments))
        val columns = Columns(window)
        val missing = mutableListOf<Pair<SoundPiece, Long>>()
        var looked = 0
        for (piece in pieces) {
            val part = columns.partOf(piece) ?: continue
            val file = piece.file
            if (file == null) columns.addSilence(piece)
            else for (block in Math.floorDiv(part.first, BLOCK_NS)..Math.floorDiv(part.last, BLOCK_NS)) {
                if (++looked % 16 == 0) yield()
                val known = keptBlock(Heard(file, piece.track, mixing), block)
                if (known != null) columns.add(piece, block, known) else missing += piece to block
            }
        }
        _wave.value = columns.toWave()
        for ((piece, block) in missing) {
            yield()
            val heard = Heard(piece.file!!, piece.track, mixing)
            columns.add(piece, block, keptBlock(heard, block) ?: madeBlock(heard, block) ?: continue)
            _wave.value = columns.toWave()
        }
    }

    /** The number in brackets goes up when older versions of the app may have kept a wrong waveform. */
    private fun nameOf(heard: Heard, block: Long): String? =
        keyOf(heard.file)?.let { ArtCache.nameFor("sound (2) $block of track ${heard.track} as ${heard.mixing} of $it") }

    private fun keptBlock(heard: Heard, block: Long): ShortArray? {
        val name = nameOf(heard, block) ?: return null
        blocks[name]?.let { return it }
        val kept = cache.read(name)?.takeIf { it.size == 2 * BLOCK } ?: return null
        return remember(name, ShortArray(BLOCK).also { ByteBuffer.wrap(kept).asShortBuffer().get(it) })
    }

    private fun madeBlock(heard: Heard, block: Long): ShortArray? {
        if (heard.file in closed) return null
        val name = nameOf(heard, block) ?: return null
        val made = trying(heard) {
            if (heard !in readers && readers.size >= MAX_OPEN) readers.remove(readers.keys.first())!!.close()
            readers.getOrPut(heard) { LoudnessReader(heard.file, heard.track, heard.mixing) }.read(block * BLOCK, BLOCK)
        } ?: return null
        cache.write(name, ByteArray(2 * BLOCK).also { ByteBuffer.wrap(it).asShortBuffer().put(made) })
        return remember(name, made)
    }

    private fun remember(name: String, block: ShortArray): ShortArray {
        blocks[name] = block
        if (blocks.size > MAX_BLOCKS) blocks.remove(blocks.keys.first())
        return block
    }

    /** Collects how loud each column of [window] is. */
    private class Columns(private val window: WaveWindow) {
        private val peaks = FloatArray(window.count) { Float.NaN }
        private val width = window.columnUs * 1000
        private val from = window.first * width
        private val until = from + window.count * width
        private val gain = 10.0.pow(window.track.level.gainDb / 20).toFloat() / LoudnessReader.FULL

        /** What of this piece is in the window, in nanoseconds on the clock of its file. */
        fun partOf(piece: SoundPiece): LongRange? {
            val start = maxOf(from, piece.out)
            val end = minOf(until, piece.out + piece.length)
            if (start >= end) return null
            val (a, b) = piece.inFile(start) to piece.inFile(end)
            return minOf(a, b)..<maxOf(a, b)
        }

        fun addSilence(piece: SoundPiece) = raise(maxOf(from, piece.out), minOf(until, piece.out + piece.length), 0f)

        /** Block number [block] of the file, as far as it belongs to [piece]. */
        fun add(piece: SoundPiece, block: Long, loudness: ShortArray) {
            val part = partOf(piece) ?: return
            fun loud(i: Int) = loudness[i.coerceIn(0, BLOCK - 1)].toInt() and 0xffff
            for (i in 0..<BLOCK) {
                val stretch = (block * BLOCK + i) * LoudnessReader.STRETCH
                val start = maxOf(stretch, part.first)
                val end = minOf(stretch + LoudnessReader.STRETCH, part.last + 1)
                if (start >= end) continue
                // At a cut, what is loud may be in the part of this stretch that was cut away. The next one inside tells.
                val inside = if (start > stretch) loud(i + 1) else if (end < stretch + LoudnessReader.STRETCH) loud(i - 1) else loud(i)
                // Louder than full scale is cut off, as in exports.
                val (a, b) = piece.inEdit(start) to piece.inEdit(end)
                raise(maxOf(from, minOf(a, b)), minOf(until, maxOf(a, b)), minOf(1f, minOf(loud(i), inside) * gain))
            }
        }

        private fun raise(start: Long, end: Long, peak: Float) {
            if (start >= end) return
            for (c in ((start - from) / width).toInt()..((end - 1 - from) / width).toInt()) if (!(peaks[c] >= peak)) peaks[c] = peak
        }

        fun toWave() = Wave(window, peaks.copyOf())
    }

    companion object {
        /** How many stretches of the sound are made and kept together: about 20 seconds. */
        const val BLOCK = 4096
        private const val BLOCK_NS = BLOCK * LoudnessReader.STRETCH
        /** The longer side of the small pictures, in pixels. */
        private const val PICTURE_SIDE = 192
        private const val MAX_PICTURES = 96
        private const val MAX_BLOCKS = 64
        /** Each open file takes memory, so few stay open, and those only for a while. */
        private const val MAX_OPEN = 2
        private const val IDLE_MS = 3_000L
    }
}
