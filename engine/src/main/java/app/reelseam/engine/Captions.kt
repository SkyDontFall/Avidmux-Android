// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.engine

import kotlin.math.roundToLong

/** A word as it is heard, in microseconds of the edit. The [text] begins with a space if one belongs before it. */
data class SpokenWord(val fromUs: Long, val toUs: Long, val text: String)

/** A text that is shown for a while, in milliseconds. */
data class Caption(val fromMs: Long, val toMs: Long, val text: String) {
    init {
        require(fromMs in 0..<toMs && toMs <= LATEST_MS) { "bad times $fromMs to $toMs" }
    }

    companion object {
        /** What SRT files can write with two digits for the hours. */
        const val LATEST_MS = 99 * 3_600_000L
    }
}

/** A [caption] of [file] number [index] where the edit shows it, in microseconds of the edit. */
data class ShownCaption(val video: Footage?, val index: Int, val caption: Caption, val fromUs: Long, val toUs: Long)

// SRT files

private val TIMES = Regex("""^\s*(\d+):(\d+):(\d+)[,.](\d{1,3})\s*-->\s*(\d+):(\d+):(\d+)[,.](\d{1,3}).*$""")

/** The texts of an SRT file in order of time, or null if this is another kind of file. */
fun captionsIn(srt: String): List<Caption>? {
    val lines = srt.removePrefix("\uFEFF").lines()
    val starts = lines.indices.filter { TIMES.matches(lines[it]) }
    if (starts.isEmpty()) return if (srt.isBlank()) emptyList() else null
    return starts.mapIndexedNotNull { n, at ->
        val t = TIMES.matchEntire(lines[at])!!.groupValues.drop(1)
        // Damaged files can have numbers of any length. These are too late to be shown, and small enough to count with.
        fun number(i: Int) = (t[i].toIntOrNull() ?: Int.MAX_VALUE).toLong()
        fun time(i: Int) = ((number(i) * 60 + number(i + 1)) * 60 + number(i + 2)) * 1000 + t[i + 3].padEnd(3, '0').toLong()
        // Before the next times come an empty line and its number.
        var end = starts.getOrNull(n + 1) ?: lines.size
        if (end < lines.size && end - 1 > at && lines[end - 1].trim().toIntOrNull() != null) end--
        val text = lines.subList(at + 1, end).joinToString("\n") { it.trimEnd() }.trim('\n')
        if (text.isBlank() || time(4) <= time(0) || time(4) > Caption.LATEST_MS) null else Caption(time(0), time(4), text)
    }.sortedBy { it.fromMs }
}

fun List<Caption>.toSrt(): String = buildString {
    fun time(ms: Long) = "%02d:%02d:%02d,%03d".format(java.util.Locale.ROOT, ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)
    this@toSrt.forEachIndexed { i, c ->
        // An empty line would end the text.
        append(i + 1).append('\n').append(time(c.fromMs)).append(" --> ").append(time(c.toMs)).append('\n')
            .append(c.text.lines().filter(String::isNotBlank).joinToString("\n")).append("\n\n")
    }
}

// From words to captions

/** Two lines with the usual 42 letters. Letters of Chinese, Japanese and Korean are about twice as wide. */
private const val LINE = 42
private const val LONGEST_US = 6_000_000L
private const val SHORTEST_US = 1_000_000L
/** A pause that ends a caption, and one that does so after a sentence. */
private const val PAUSE_US = 800_000L
private const val SHORT_PAUSE_US = 200_000L

private fun Char.isWide() = this in '\u1100'..'\u11FF' || this in '\u2E80'..'\uD7A3' || this in '\uF900'..'\uFAFF' || this in '\uFE30'..'\uFE4F' || this in '\uFF00'..'\uFF60'
private val String.width get() = length + count { it.isWide() }

/** These words as captions of readable size, that change where a speaker pauses or a sentence ends. No caption goes on over one of the [breaks]. */
internal fun captionsOf(words: List<SpokenWord>, breaks: (SpokenWord, SpokenWord) -> Boolean = { _, _ -> false }): List<List<SpokenWord>> {
    val all = mutableListOf<MutableList<SpokenWord>>()
    for (word in words) {
        val now = all.lastOrNull()
        val last = now?.last()
        val ends = last == null || breaks(last, word) || word.fromUs - last.toUs >= PAUSE_US || word.toUs - now[0].fromUs > LONGEST_US ||
            now.sumOf { it.text.width } + word.text.width > 2 * LINE ||
            last.text.trimEnd().lastOrNull() in SENTENCE_ENDS && (word.fromUs - last.toUs >= SHORT_PAUSE_US || now.sumOf { it.text.width } > LINE)
        if (ends) all += mutableListOf(word) else now.add(word)
    }
    return all
}

private val SENTENCE_ENDS = setOf('.', '!', '?', '…', '。', '！', '？', '।', '؟')

/** One line, or two of about the same length. */
internal fun textOf(words: List<SpokenWord>): String {
    val text = words.joinToString("") { it.text }.trim()
    if (text.width <= LINE) return text
    var width = 0
    // After a word where the first line is nearly half of it, and not much longer than a line.
    val places = words.dropLast(1).map { width += it.text.width; width }
    val best = places.indices.minByOrNull { kotlin.math.abs(2 * places[it] - text.width) } ?: return text
    return words.take(best + 1).joinToString("") { it.text }.trim() + "\n" + words.drop(best + 1).joinToString("") { it.text }.trim()
}

/**
 * Captions for these [words] of the edit, that were heard in [track]: SRT texts for the videos that they belong to, so that they follow
 * their cuts. What is said in an added sound stays with the edit, as that sound does: its text is under null.
 */
fun Draft.captionsFor(words: List<SpokenWord>, track: SoundTrack): Map<Footage?, List<Caption>> {
    val length = timeline.durationUs
    val heard = words.filter { it.fromUs < length && it.toUs >= it.fromUs && it.text.isNotBlank() }.sortedBy { it.fromUs }
    if (heard.isEmpty()) return emptyMap()
    val inVideos = track.from is SoundFrom.Videos
    val places = if (inVideos) heard.associateWith { timeline.segmentAt(timeline.frameAt((it.fromUs + it.toUs) / 2)) } else emptyMap()
    val groups = captionsOf(heard) { a, b -> places[a] != places[b] }
    val all = LinkedHashMap<Footage?, MutableList<Caption>>()
    groups.forEachIndexed { n, group ->
        val segment = places[group[0]]
        val begin = if (segment == null) 0 else timeline.startUsOf(segment)
        val end = if (segment == null) length else begin + timeline.segments[segment].durationUs
        val next = groups.getOrNull(n + 1)?.get(0)?.fromUs ?: Long.MAX_VALUE
        // Long enough to be read, if nothing else is said.
        val from = group[0].fromUs.coerceIn(begin, end)
        val to = maxOf(group.last().toUs, minOf(from + SHORTEST_US, next)).coerceIn(from, end)
        val (video, times) = if (segment == null) null to (from to to) else timeline.segments[segment].run {
            // A frozen frame has no sound of its own.
            if (motion.holdUs > 0) return@forEachIndexed
            val a = placeAt((from - begin).toDouble()).roundToLong() + source.info.playerOffsetUs
            val b = placeAt((to - begin).toDouble()).roundToLong() + source.info.playerOffsetUs
            source to (minOf(a, b) to maxOf(a, b))
        }
        val fromMs = (times.first / 1000).coerceAtLeast(0)
        if (times.second / 1000 <= fromMs || times.second / 1000 > Caption.LATEST_MS) return@forEachIndexed
        val caption = Caption(fromMs, times.second / 1000, textOf(group))
        val kept = all.getOrPut(video) { mutableListOf() }
        // A part that the edit has twice is heard twice.
        if (kept.none { minOf(it.toMs, caption.toMs) - maxOf(it.fromMs, caption.fromMs) > (caption.toMs - caption.fromMs) / 2 }) kept += caption
    }
    return all.mapValues { (_, list) -> list.sortedBy { it.fromMs } }
}

/** Where these [captions] of a [video], or with null of the edit itself, are seen in this timeline. One that goes on over a cut is there once. */
fun Timeline.shown(video: Footage?, captions: List<Caption>): List<ShownCaption> {
    if (video == null) return captions.mapIndexedNotNull { i, c ->
        ShownCaption(null, i, c, c.fromMs * 1000, minOf(c.toMs * 1000, durationUs)).takeIf { it.fromUs < it.toUs }
    }
    val all = mutableListOf<ShownCaption>()
    segments.forEachIndexed { n, s ->
        if (s.source != video) return@forEachIndexed
        val index = video.index
        val first = index.startUs(s.frames.first)
        val last = index.endUs(s.frames.last)
        captions.forEachIndexed { i, c ->
            val a = (c.fromMs * 1000 - video.info.playerOffsetUs).coerceIn(first, last)
            val b = (c.toMs * 1000 - video.info.playerOffsetUs).coerceIn(first, last)
            if (a >= b) return@forEachIndexed
            val times = if (s.motion.holdUs > 0) {
                // Only what is seen with the frozen frame.
                if (a > first) return@forEachIndexed
                0L to s.durationUs
            } else listOf(s.timeAt(a.toDouble()), s.timeAt(b.toDouble())).map { it.roundToLong() }.sorted().let { it[0] to minOf(it[1], s.durationUs) }
            val one = ShownCaption(video, i, c, startUsOf(n) + times.first, startUsOf(n) + times.second)
            if (one.fromUs >= one.toUs) return@forEachIndexed
            val before = all.indexOfLast { it.index == i }
            if (before >= 0 && one.fromUs - all[before].toUs <= 1000) all[before] = all[before].copy(toUs = maxOf(all[before].toUs, one.toUs)) else all += one
        }
    }
    return all
}

// Changes by hand

/**
 * What a [video], or with null the edit itself, says from [fromUs] to [toUs] of the edit, with the times that its file counts. It ends with
 * the part of the edit where it begins, unless [toUs] is in the same video too. Null if it would not be seen.
 */
fun Timeline.captionAt(video: Footage?, fromUs: Long, toUs: Long, text: String): Caption? {
    val from = fromUs.coerceIn(0, durationUs)
    val to = toUs.coerceIn(0, durationUs)
    if (from >= to || text.isBlank()) return null
    fun caption(a: Long, b: Long): Caption? {
        val fromMs = (minOf(a, b).coerceAtLeast(0) + 500) / 1000
        val toMs = (maxOf(a, b) + 500) / 1000
        return if (fromMs < toMs && toMs <= Caption.LATEST_MS) Caption(fromMs, toMs, text) else null
    }
    if (video == null) return caption(from, to)
    val first = segmentAt(frameAt(from))
    val last = segmentAt(frameAt(to - 1))
    if (segments[first].source != video) return null
    fun place(segment: Int, us: Long): Long = segments[segment].run {
        val index = source.index
        placeAt((us - startUsOf(segment)).coerceIn(0, durationUs).toDouble()).roundToLong().coerceIn(index.startUs(frames.first), index.endUs(frames.last)) + source.info.playerOffsetUs
    }
    if (segments[first].motion.holdUs > 0) return segments[first].run { caption(source.index.startUs(frames.first) + source.info.playerOffsetUs, source.index.endUs(frames.last) + source.info.playerOffsetUs) }
    val end = if (segments[last].source == video && segments[last].motion.holdUs == 0L) place(last, to) else place(first, startUsOf(first) + segments[first].durationUs)
    return caption(place(first, from), end)
}

/** The texts of this [video], or with null of the edit, if this app can change them: those of SRT files. */
fun SubtitlesFrom.Added.captions(video: Footage?): List<Caption>? = files[video]?.let { captionsIn(it.text) }

/** With text number [index] of that file changed to [new] or, if that is null, taken away. Without an [index], [new] is added. */
fun SubtitlesFrom.Added.with(video: Footage?, index: Int?, new: Caption?): SubtitlesFrom.Added {
    val all = captions(video).orEmpty().toMutableList()
    if (index != null) all.removeAt(index)
    if (new != null) all += new
    return copy(files = files + (video to SubtitleFile(files.values.first().name, all.sortedBy { it.fromMs }.toSrt())))
}

/** All texts of the edit in order of time, or null if some of them are not of the kind that this app can change. */
fun Timeline.shown(from: SubtitlesFrom.Added): List<ShownCaption>? =
    from.files.keys.flatMap { video -> shown(video, from.captions(video) ?: return null) }.sortedBy { it.fromUs }

/** What an SRT file of the edit from [startUs] to [endUs] says. */
fun Timeline.srt(from: SubtitlesFrom.Added, startUs: Long, endUs: Long): String? = shown(from)?.mapNotNull {
    val a = (it.fromUs.coerceIn(startUs, endUs) - startUs) / 1000
    val b = (it.toUs.coerceIn(startUs, endUs) - startUs) / 1000
    if (a < b) Caption(a, b, it.caption.text) else null
}?.toSrt()

/** What is drawn into the picture of a segment, as [Burn] takes it: with the times of its own video. Null if it has none. */
fun Timeline.srtFor(segment: Int, from: SubtitlesFrom.Added): String? {
    val s = segments[segment]
    from.files[s.source]?.let { return it.text }
    val captions = from.captions(null) ?: return null
    val begin = startUsOf(segment)
    // shortcut: it stays with the segment when parts before it are added or removed, while the track stays with the added sound; draw again then.
    return shown(null, captions).filter { it.fromUs < begin + s.durationUs && it.toUs > begin }.mapNotNull {
        captionAt(s.source, maxOf(it.fromUs, begin), minOf(it.toUs, begin + s.durationUs), it.caption.text)
    }.ifEmpty { null }?.toSrt()
}

/** How the file is called that a segment draws, so that it is known again when the texts change. */
private val SubtitlesFrom.Added.drawnName get() = files.values.first().name.removeSuffix(".srt") + ", drawn.srt"

/** Whether the texts are drawn into the picture somewhere. */
fun Timeline.draws(from: SubtitlesFrom.Added) = segments.any { it.effects.subtitles?.file?.label == from.drawnName }

/** With these texts drawn into the picture or, if not [on], no longer. Where they are drawn already, they change. It writes files: not for the main thread. */
fun Timeline.drawing(from: SubtitlesFrom.Added, on: Boolean): Timeline {
    val kept = HashMap<String, EffectFile>()
    return with(segments.mapIndexed { i, s ->
        val now = s.effects.subtitles
        val ours = now?.file?.label == from.drawnName
        val srt = if (on) srtFor(i, from) else null
        when {
            srt != null -> s.copy(effects = s.effects.copy(subtitles = Burn(file = kept.getOrPut(srt) { EffectFile.store(srt.byteInputStream(), from.drawnName) }, size = now?.size ?: 100)))
            ours -> s.copy(effects = s.effects.copy(subtitles = null))
            else -> s
        }
    })
}
