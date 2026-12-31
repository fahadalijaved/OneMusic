package com.fahadali.onemusic.ui.listening

import android.content.Context
import com.fahadali.onemusic.engine.stats.ListeningPeriod
import com.fahadali.onemusic.engine.stats.ListeningSummary
import com.fahadali.onemusic.engine.stats.StoredBucket
import com.fahadali.onemusic.graph
import java.time.LocalDate
import java.time.temporal.WeekFields
import java.util.Locale

/**
 * Your listening in a line and a few bars, for where the page is only pointed at (the YouTube Music tab, the widget): this week's, or
 * while that has next to nothing in it the month's, then the year's, then all of it.
 */
data class ListeningBrief(
    val summary: ListeningSummary,
    /** "You listened for 3 h 20 min this week." */
    val line: String,
    /** A bar to each day (a month's weeks, a year's months): 0 to 1, 1 the highest. */
    val bars: List<Float>,
    /** Which of the bars is today's. */
    val now: Int,
) {
    companion object {
        /** Under this a period is passed over for the next longer one. */
        const val ENOUGH_MS = 10 * 60_000L

        /** Null: there is nothing to tell yet. */
        fun of(months: List<StoredBucket>, words: ListeningText, today: LocalDate, week: java.time.DayOfWeek): ListeningBrief? {
            val told = ListeningPeriod.entries.map { ListeningSummary.of(months, it, today, week) }
            val summary = told.firstOrNull { it.totalMs >= ENOUGH_MS } ?: told.lastOrNull { !it.empty } ?: return null
            // A month's days would be hairs at this size: its weeks. Of more months than a year the last twelve.
            val few = summary.bars.takeIf { it.size <= MOST_BARS } ?: if (summary.bars.first().monthLong) summary.bars.takeLast(MOST_BARS) else summary.bars.chunked(DAYS).map { days -> days.first().copy(ms = days.sumOf { it.ms }) }
            val most = few.maxOfOrNull { it.ms }?.coerceAtLeast(1L) ?: 1L
            return ListeningBrief(summary, together(words.headline(summary)), few.map { it.ms / most.toFloat() }, few.indexOfLast { it.from <= today })
        }

        /** The time and what follows it stay on one line: where the sentence needs two, it breaks before the time. */
        private fun together(line: String): String {
            val time = line.lastIndexOf('\u00A0')
            return if (time < 0) line else line.substring(0, time) + line.substring(time).replace(' ', '\u00A0')
        }

        private const val MOST_BARS = 12
        private const val DAYS = 7

        suspend fun now(context: Context): ListeningBrief? = of(
            context.graph.listening.exportAll(), ListeningText(context.resources), LocalDate.now(), WeekFields.of(Locale.getDefault()).firstDayOfWeek,
        )
    }
}
