package com.fahadali.onemusic.engine.lyrics.parse

import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.TimedRun
import com.fahadali.onemusic.engine.lyrics.withInstrumentalGaps
import com.fahadali.onemusic.engine.lyrics.wordsFromRuns

/** NetEase YRC. Both the line and each vocal run carry an absolute start and a duration, in milliseconds. */
internal object Yrc {
    private val line = Regex("""^\[(\d{1,9}),(\d{1,9})]""")
    private val stamp = Regex("""\((\d{1,9}),(\d{1,9}),\d+\)""")

    fun parse(text: String): List<LyricLine> = text.lineSequence().mapNotNull { row ->
        val header = line.find(row) ?: return@mapNotNull null // Skip the JSON credit records.
        val start = header.groupValues[1].toLong()
        val tags = stamp.findAll(row, header.range.last + 1).toList()
        if (tags.isEmpty() || tags.first().range.first != header.range.last + 1) return@mapNotNull null
        val runs = tags.mapIndexed { i, tag ->
            val at = tag.groupValues[1].toLong()
            val end = at + tag.groupValues[2].toLong()
            val raw = row.substring(tag.range.last + 1, tags.getOrNull(i + 1)?.range?.first ?: row.length)
            TimedRun(at, end, raw)
        }
        if (runs.zipWithNext().any { (a, b) -> b.startMs < a.startMs }) return@mapNotNull null
        val words = wordsFromRuns(runs)
        if (words.isEmpty() || words.none { it.endMs > it.startMs }) return@mapNotNull null
        LyricLine(
            timeMs = minOf(start, words.first().startMs),
            text = runs.joinToString("") { it.raw }.trim(),
            words = words,
            sungUntilMs = maxOf(start + header.groupValues[2].toLong(), words.last().endMs),
        )
    }.sortedBy { it.timeMs }.toList().withInstrumentalGaps()
}
