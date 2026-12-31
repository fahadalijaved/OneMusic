package com.fahadali.onemusic.lyrics

import com.fahadali.onemusic.engine.lyrics.LyricLine
import java.text.BreakIterator
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * A song's lyrics as they run through a place with room for a few words only (the Now Bar, the status bar): each line in pieces, each
 * shown when it is sung. Pure, so it runs in plain JVM tests.
 */
object LiveLyricsSteps {

    /**
     * From [atMs] on, [piece] is being sung, a part of the whole [line]; [REST] while the voice pauses, null before the first line and after
     * the last. [row]: the part of the [line] that stands on the card, with the piece in it, and [after]: the rows that follow, [UNDER] of
     * them. A song's rows are made once, so that each only moves up from below and none is broken anew when it is sung.
     */
    data class Step(val atMs: Long, val piece: String?, val line: String, val row: String, val after: List<String>)

    /** What stands there while the voice pauses between two lines. */
    const val REST = "♪"

    /** How wide a piece may be, in letters; one of the wide scripts' (Chinese, Japanese, Korean) counts for two. */
    const val ROOM = 14

    /** The same for a row on the card, where no [Ruler] knows better. */
    const val ROW = 32

    /** What stands on the card in a pause. */
    const val REST_ROW = "♪ ♪ ♪"

    /** How much of a row on the card some words take: 1 is all of it. */
    fun interface Ruler {
        fun measure(words: String): Float
    }

    /** How many rows stand under the one being sung. */
    const val UNDER = 2

    /** A piece stays for this long at least. The system drops what a program shows more often than five times a second. */
    const val LEAST_MS = 600L

    /** A pause in the singing is only shown when it is this long. */
    private const val PAUSE_MS = 4_000L

    /** The last line stays a little after it has been sung. */
    private const val OVER_MS = 3_000L

    /** How long a line without its own times is sung at most, for each letter. */
    private const val LETTER_MS = 260L

    /** [whole]: each line in one piece, for a place that lets long words scroll by. */
    fun of(lines: List<LyricLine>, whole: Boolean = false, ruler: Ruler = Ruler { width(it) / ROW.toFloat() }): List<Step> {
        val sung = lines.mapIndexedNotNull { at, line -> if (line.isSung) Sung(line, lines.getOrNull(at + 1), ruler) else null }
        if (sung.isEmpty()) return emptyList()
        val all = sung.flatMap { it.rows }.map { it.second }
        fun rows(from: Int) = all.drop(from).take(UNDER)
        val steps = ArrayList<Step>()
        if (sung.first().line.timeMs > 0) steps += Step(0L, null, "", "", rows(0))
        var above = 0
        sung.forEachIndexed { n, it ->
            for ((from, range) in if (whole) listOf(it.line.timeMs to it.words.indices) else pieces(it)) {
                val row = it.rows.indexOfLast { (row, _) -> row.first <= range.first }.coerceAtLeast(0)
                steps += Step(from, it.words.substring(range).trim(), it.words, it.rows[row].second, rows(above + row + 1))
            }
            above += it.rows.size
            // After the last of them nobody sings any more, whether the lyrics say so or not.
            if (it.follows == null) {
                val over = maxOf(it.end, it.line.sungUntilMs ?: 0L, it.line.words.lastOrNull()?.endMs ?: 0L)
                steps += Step(over + OVER_MS, null, "", "", emptyList())
            }
            val pause = it.follows?.takeIf { next -> !next.isSung } ?: return@forEachIndexed
            val on = sung.getOrNull(n + 1)?.line?.timeMs
            if (on == null) steps += Step(pause.timeMs, null, "", "", emptyList())
            else if (on - pause.timeMs >= PAUSE_MS) steps += Step(pause.timeMs, REST, REST, REST_ROW, rows(above))
        }
        return steps
    }

    /** A line that is sung, with the line that [follows] it, of any kind: an empty one marks where the singing stops. */
    private class Sung(val line: LyricLine, val follows: LyricLine?, ruler: Ruler) {
        val words = line.text.trim()
        val end = follows?.timeMs ?: (line.timeMs + max(words.length * LETTER_MS, LEAST_MS))

        /** In how many pieces there is time to show it. */
        val most = ((end - line.timeMs) / LEAST_MS).toInt().coerceAtLeast(1)

        /** Its rows on the card, each with what stands there. */
        val rows: List<Pair<IntRange, String>> = LyricRows.of(words, most, ruler).map { it to words.substring(it).trim() }
    }

    /** Many lyrics mark a pause with a line of its own, with nothing on it or a note. */
    private val LyricLine.isSung: Boolean get() = text.any(Char::isLetterOrDigit)

    /** The step at [positionMs]: the last one that has begun, or the first. */
    fun at(steps: List<Step>, positionMs: Long): Int {
        val after = steps.binarySearch { if (it.atMs <= positionMs) -1 else 1 }.let { if (it < 0) -it - 1 else it }
        return (after - 1).coerceAtLeast(0)
    }

    /** A line's pieces, each with the time it is sung from: its own words' where they have times, else by its share of the letters. */
    private fun pieces(sung: Sung): List<Pair<Long, IntRange>> {
        val line = sung.line
        val words = sung.words
        val found = parts(sung)
        if (found.size == 1) return listOf(line.timeMs to words.indices)
        val lead = line.text.length - line.text.trimStart().length
        val lasts = min(sung.end - line.timeMs, words.length * LETTER_MS)
        val out = ArrayList<Pair<Long, IntRange>>(found.size)
        for ((i, range) in found.withIndex()) {
            val own = if (i == 0) line.timeMs else timeOf(line, range.first + lead) ?: (line.timeMs + lasts * range.first / words.length)
            // In order, none too short, and none after the line has ended.
            val latest = sung.end - LEAST_MS * (found.size - i)
            val from = if (i == 0) own else own.coerceAtMost(latest).coerceAtLeast(out.last().first + LEAST_MS)
            out += from to range
        }
        return out
    }

    /** Where a line's pieces are: each inside one row, as many as there is time for, shared out by the rows' length. */
    private fun parts(sung: Sung): List<IntRange> {
        val whole = width(sung.words).coerceAtLeast(1)
        val shares = sung.rows.map { (_, row) -> max(1, sung.most * width(row) / whole) }
        val fits = shares.sum() <= sung.most
        return sung.rows.flatMapIndexed { n, (range, row) ->
            split(row, if (fits) shares[n] else 1).map { range.first + it.first..range.first + it.last }
        }
    }

    /** When the word at [index] of the line's text is sung; null in a line without times of its own. */
    private fun timeOf(line: LyricLine, index: Int): Long? {
        if (!line.isWordSynced) return null
        val word = line.wordSpans.indexOfFirst { index <= it.last }
        return line.words.getOrNull(word)?.startMs
    }

    /** [words] in at most [most] parts of about the same width, broken between words, inside one only where it is too long by itself. */
    internal fun split(words: String, most: Int, fits: Int = ROOM, parts: Int = min(ceil(width(words) / fits.toFloat()).toInt(), most)): List<IntRange> {
        val whole = width(words)
        if (parts <= 1) return listOf(words.indices)
        val aim = max(ceil(whole / parts.toFloat()).toInt(), 1)
        val room = max(aim, fits)
        val breaks = BreakIterator.getLineInstance().apply { setText(words) }
        val out = ArrayList<IntRange>()
        var start = 0
        var last = 0
        var end = breaks.next()
        while (end != BreakIterator.DONE) {
            val here = width(words.substring(start, end).trimEnd())
            val full = here > room || (last > start && width(words.substring(start, last).trimEnd()) >= aim)
            if (last > start && full && out.size < most - 1) {
                out += start until last
                start = last
            }
            last = end
            end = breaks.next()
        }
        if (start < words.length) out += start until words.length
        return out
    }

    internal fun width(words: String): Int = words.codePoints().map { if (wide(it)) 2 else 1 }.sum()

    private fun wide(c: Int): Boolean = when (Character.UnicodeScript.of(c)) {
        Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HANGUL -> true
        else -> false
    }
}
