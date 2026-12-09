package com.nimaa.hidara.data.lyrics

/*
 * LRC parsing and word timing, the same rules as the desktop app
 * (src/shared/lyrics.ts): real word tags when the file has them, otherwise
 * words are spread across the line weighted by a syllable estimate.
 * Times are in milliseconds.
 */

data class LyricWord(val text: String, val start: Long, val end: Long)

data class LyricLine(val start: Long, val end: Long, val words: List<LyricWord>) {
    val text: String get() = words.joinToString(" ") { it.text }
}

sealed interface Lyrics {
    val source: String

    /** [raw] is the LRC text the lines came from, kept for the offline cache. */
    data class Synced(val lines: List<LyricLine>, val wordLevel: Boolean, override val source: String, val raw: String) : Lyrics
    data class Plain(val text: String, override val source: String) : Lyrics
    data class None(override val source: String = "none") : Lyrics
}

object Lrc {
    private val TIME = Regex("""\[(\d{1,3}):(\d{1,2}(?:[.:]\d{1,3})?)]""")
    private val WORD_TIME = Regex("""<(\d{1,3}):(\d{1,2}(?:[.:]\d{1,3})?)>""")
    private val OFFSET_TAG = Regex("""^\[offset:\s*([+-]?\d+)\s*]""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
    private val CJK = Regex("[぀-ヿ㐀-鿿가-힯]")
    private val VOWELS = Regex("[aeiouyàáâäãåèéêëìíîïòóôöõùúûüýÿæœ]+")
    private const val CYRILLIC_VOWELS = "аеёиоуыэюяіїєў"

    /** The slowest a line-timed word is swept, per syllable: a slow ballad's pace. */
    private const val SLOW_SYLLABLE_MS = 500.0

    /** Left at the end of a line before the next: the breath between them. */
    private const val TAIL_MS = 250.0

    private fun toMs(min: String, sec: String): Long =
        (min.toLong() * 60_000 + sec.replace(':', '.').toDouble() * 1000).toLong()

    /** Rough syllable count; good enough to weight word durations. */
    fun syllables(word: String): Int {
        val clean = word.lowercase().filter { it.isLetterOrDigit() }
        if (clean.isEmpty()) return 0
        if (CJK.containsMatchIn(clean)) return clean.length
        val groups = VOWELS.findAll(clean).count()
        if (groups == 0 && clean.any { it.code > 0x24F }) return otherScript(word)
        val silentE = if (clean.length > 2 && clean.endsWith('e') && !Regex("[aeiouy]e$").containsMatchIn(clean)) 1 else 0
        return maxOf(1, groups - silentE)
    }

    /**
     * Scripts without Latin vowels (Sinhala, Tamil, Devanagari, Thai, Cyrillic, Arabic...): each
     * base letter starts roughly a syllable, and the vowel signs and viramas that hang off it
     * (combining marks) don't. Counted as one, a long Sinhala word would be swept in a blink.
     */
    private fun otherScript(word: String): Int {
        var count = 0
        for (c in word) {
            if (!c.isLetter()) continue
            val type = Character.getType(c)
            if (type == Character.NON_SPACING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt()) continue
            if (c.code in 0x400..0x4FF && c.lowercaseChar() !in CYRILLIC_VOWELS) continue
            count++
        }
        return maxOf(1, count)
    }

    /**
     * Words for a line that's only timed as a whole, spread over the time it has. Singers stretch
     * a line to fill its bar, so when the next line follows close behind the words fill almost all
     * of the gap; only when a long gap follows (a solo, a break) do they go at a slow sung pace and
     * then wait, rather than crawl across the instrumental.
     */
    fun interpolate(text: String, start: Long, end: Long): List<LyricWord> {
        val tokens = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return emptyList()
        val weights = tokens.map { syllables(it) + 0.35 }
        val total = weights.sum()
        val available = (end - start).toDouble()
        val slowest = maxOf(1100.0, total * SLOW_SYLLABLE_MS)
        val span = maxOf(200.0, if (available <= slowest + TAIL_MS) available - minOf(TAIL_MS, available * 0.1) else slowest)
        var cursor = start.toDouble()
        return tokens.mapIndexed { i, token ->
            val duration = span * weights[i] / total
            LyricWord(token, cursor.toLong(), (cursor + duration).toLong()).also { cursor += duration }
        }
    }

    private fun wordTags(body: String, lineStart: Long): Pair<String, List<LyricWord>?> {
        val marks = WORD_TIME.findAll(body).toList()
        if (marks.isEmpty()) return body.trim() to null
        val words = mutableListOf<LyricWord>()
        val lead = body.substring(0, marks.first().range.first).trim()
        if (lead.isNotEmpty()) words += LyricWord(lead, lineStart, lineStart)
        marks.forEachIndexed { i, mark ->
            val from = mark.range.last + 1
            val to = marks.getOrNull(i + 1)?.range?.first ?: body.length
            val start = toMs(mark.groupValues[1], mark.groupValues[2])
            body.substring(from, to).split(Regex("\\s+")).filter { it.isNotBlank() }.forEach { words += LyricWord(it, start, start) }
        }
        val closed = words.mapIndexed { i, w ->
            val next = words.getOrNull(i + 1)
            w.copy(end = if (next != null) maxOf(w.start, next.start) else w.start + 600)
        }
        return closed.joinToString(" ") { it.text } to closed
    }

    fun parse(source: String, durationMs: Long?): Pair<List<LyricLine>, Boolean> {
        val offset = OFFSET_TAG.find(source)?.groupValues?.get(1)?.toLongOrNull() ?: 0
        data class Raw(val start: Long, val text: String, val words: List<LyricWord>?)
        val raw = mutableListOf<Raw>()
        var wordLevel = false
        for (line in source.lines()) {
            val stamps = TIME.findAll(line).toList()
            if (stamps.isEmpty()) continue
            val body = line.substring(stamps.last().range.last + 1)
            for (stamp in stamps) {
                // A positive LRC offset means lyrics should appear earlier
                val start = maxOf(0, toMs(stamp.groupValues[1], stamp.groupValues[2]) - offset)
                val (text, words) = wordTags(body, start)
                if (words != null) wordLevel = true
                raw += Raw(start, text, words)
            }
        }
        raw.sortBy { it.start }
        val lines = raw.mapIndexed { i, line ->
            val next = raw.getOrNull(i + 1)
            val end = next?.start ?: maxOf(line.start + 4000, durationMs ?: (line.start + 6000))
            val words = line.words?.map { it.copy(end = minOf(it.end, end)) } ?: interpolate(line.text, line.start, end)
            LyricLine(line.start, end, words)
        }
        return lines to wordLevel
    }

    /** The line playing at [timeMs]: the last one that has started. -1 before the first. */
    fun activeLine(lines: List<LyricLine>, timeMs: Long): Int {
        var lo = 0
        var hi = lines.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (lines[mid].start <= timeMs) {
                found = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return found
    }

    /** Strip decorations that never appear in LRCLIB's track names. */
    fun cleanTitle(title: String): String = title
        .replace(Regex("""\s*[(\[]\s*(feat\.?|ft\.?|with)\s[^)\]]*[)\]]""", RegexOption.IGNORE_CASE), "")
        .replace(
            Regex("""\s*[(\[][^)\]]*(official|video|audio|lyrics?|visualizer|remaster(ed)?|mono|stereo)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE),
            "",
        )
        .replace(Regex("""\s+-\s+(\d{4}\s+)?remaster(ed)?.*$""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""\s+-\s+(single|radio) (version|edit)$""", RegexOption.IGNORE_CASE), "")
        .trim()
}
