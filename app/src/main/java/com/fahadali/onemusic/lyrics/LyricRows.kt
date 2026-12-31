package com.fahadali.onemusic.lyrics

import com.fahadali.onemusic.lyrics.LiveLyricsSteps.Ruler
import java.text.BreakIterator
import kotlin.math.ceil

/**
 * A line of lyrics in rows that each fit the live lyrics' card: as few as it takes, about equally long, meeting where the singer takes a
 * breath if there is such a place, and without a small word ("and", "the") left at a row's end. Pure, so it runs in plain JVM tests.
 */
internal object LyricRows {

    /** [words] in [most] rows at most: a line that is over too soon for more of them has longer ones, which the system then cuts. */
    fun of(words: String, most: Int, ruler: Ruler): List<IntRange> {
        val whole = ruler.measure(words)
        if (whole <= 1f || most <= 1) return listOf(words.indices)
        val least = ceil(whole).toInt()
        for (rows in least..minOf(least + 2, most)) best(words, rows, whole / rows, ruler)?.let { return it }
        return LiveLyricsSteps.split(words, most, LiveLyricsSteps.ROW, minOf(least, most))
    }

    /** The best way to have [words] in just so many [rows] of about [aim]; null where one of them wouldn't fit. */
    private fun best(words: String, rows: Int, aim: Float, ruler: Ruler): List<IntRange>? {
        val breaks = BreakIterator.getLineInstance().apply { setText(words) }
        val at = generateSequence(0) { breaks.next().takeIf { it != BreakIterator.DONE } }.toList()
        if (at.size <= rows) return null
        // from[i]: the cheapest way for the words from at[i] on in as many rows as have been looked at, and where its first row ends.
        var cost = FloatArray(at.size) { if (it == at.lastIndex) 0f else NEVER }
        val ends = ArrayList<IntArray>(rows)
        repeat(rows) {
            val before = cost
            val end = IntArray(at.size)
            cost = FloatArray(at.size) { i ->
                var least = NEVER
                for (j in i + 1..at.lastIndex) {
                    if (before[j] == NEVER) continue
                    val row = words.substring(at[i], at[j]).trim()
                    val takes = ruler.measure(row)
                    if (takes > 1f) break
                    val off = takes - aim
                    val sum = before[j] + off * off + (if (takes < SHORT) LEFT_OVER else 0f) + if (j == at.lastIndex) 0f else end(row)
                    if (sum < least) {
                        least = sum
                        end[i] = j
                    }
                }
                least
            }
            ends += end
        }
        if (cost[0] == NEVER) return null
        var i = 0
        return ends.asReversed().map { end -> (at[i] until at[end[i]]).also { _ -> i = end[i] } }
    }

    /** How bad it is that a [row] ends there although the line goes on. */
    private fun end(row: String): Float = when {
        row.last() in BREATHS -> 0f
        row.takeLastWhile { it != ' ' }.length <= SMALL && ' ' in row -> NO_BREATH + SMALL_WORD
        else -> NO_BREATH
    }

    /** What a breath is written as; Arabic's and Urdu's marks among them. */
    private const val BREATHS = ",;:.!?…،؛؟–—)"

    /** A word of this many letters mostly belongs to the next one. */
    private const val SMALL = 4

    /** A row that takes less than this looks left over. */
    private const val SHORT = 0.25f

    private const val NO_BREATH = 0.12f
    private const val SMALL_WORD = 0.06f
    private const val LEFT_OVER = 0.3f
    private const val NEVER = Float.MAX_VALUE
}
