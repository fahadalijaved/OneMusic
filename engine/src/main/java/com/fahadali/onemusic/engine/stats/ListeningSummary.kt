package com.fahadali.onemusic.engine.stats

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

/** How far back a look at the listener's own listening goes. */
enum class ListeningPeriod { WEEK, MONTH, YEAR, ALL }

/** One bar of the picture of a period: a day of the week or month, or a month of the year. */
data class ListeningBar(val from: LocalDate, val ms: Long, val monthLong: Boolean)

/** A song, artist or album and how much it was heard; [track] is the song itself, or the most heard song of theirs. */
data class Heard(val name: String, val line: String, val art: String?, val ms: Long, val plays: Int, val track: TrackEntry?, val key: String)

/**
 * What a period of listening came to ([of]): how long, on how many days, what most. [beforeMs] is the same stretch of the period
 * before it (the first days of last month against the first days of this one), null where there is none to compare with.
 */
data class ListeningSummary(
    val period: ListeningPeriod,
    val from: LocalDate?,
    val totalMs: Long,
    val beforeMs: Long?,
    val bars: List<ListeningBar>,
    val daysListened: Int,
    /** Days in a row up to today (or yesterday: today is not over) with music. */
    val streak: Int,
    val songCount: Int,
    val artistCount: Int,
    val plays: Int,
    /** Milliseconds by hour of the day; empty where the period is shorter than what is kept by the hour (a month). */
    val hours: List<Long>,
    val songs: List<Heard>,
    val artists: List<Heard>,
    val albums: List<Heard>,
) {
    val empty: Boolean get() = totalMs < ENOUGH_MS

    companion object {
        /** Less than a minute is no listening to speak of. */
        const val ENOUGH_MS = 60_000L
        private const val TOP = 50

        /** [months] as they are kept, in any order; [today] in the listener's own time; weeks begin on [firstDay]. */
        fun of(months: List<StoredBucket>, period: ListeningPeriod, today: LocalDate, firstDay: DayOfWeek = DayOfWeek.MONDAY): ListeningSummary {
            val byMonth = months.mapNotNull { bucket -> runCatching { YearMonth.parse(bucket.month) }.getOrNull()?.let { it to bucket } }.sortedBy { it.first }
            val days = HashMap<LocalDate, Long>()
            for ((month, bucket) in byMonth) for ((day, ms) in bucket.days) if (day in 1..month.lengthOfMonth() && ms > 0) days[month.atDay(day)] = ms
            val from = when (period) {
                ListeningPeriod.WEEK -> today.with(TemporalAdjusters.previousOrSame(firstDay))
                ListeningPeriod.MONTH -> today.withDayOfMonth(1)
                ListeningPeriod.YEAR -> today.withDayOfYear(1)
                ListeningPeriod.ALL -> null
            }
            fun within(day: LocalDate) = (from == null || !day.isBefore(from)) && !day.isAfter(today)
            val inside = days.filterKeys(::within)
            val total = inside.values.sum()
            val before = from?.let { start ->
                val (then, until) = when (period) {
                    ListeningPeriod.WEEK -> start.minusWeeks(1) to today.minusWeeks(1)
                    ListeningPeriod.MONTH -> start.minusMonths(1) to today.minusMonths(1)
                    else -> start.minusYears(1) to today.minusYears(1)
                }
                days.filterKeys { !it.isBefore(then) && !it.isAfter(until) }.values.sum().takeIf { it >= ENOUGH_MS }
            }
            val used = byMonth.filter { (month, _) -> from == null || !month.isBefore(YearMonth.from(from)) }.map { it.second }
            val tracks = tracksOf(used, period, ::within)
            return ListeningSummary(
                period = period, from = from, totalMs = total, beforeMs = before,
                bars = bars(period, from, today, days, byMonth.firstOrNull()?.first),
                daysListened = inside.size, streak = streak(days, today),
                songCount = tracks.size, artistCount = named(used, period, ::within) { it.artists }.size,
                plays = tracks.sumOf { it.plays },
                hours = if (period == ListeningPeriod.WEEK || used.isEmpty()) emptyList() else List(24) { h -> used.sumOf { it.hours.getOrElse(h) { 0L } } },
                songs = tracks.sortedWith(compareByDescending(Tally<TrackEntry>::plays).thenByDescending { it.ms }).take(TOP)
                    .map { Heard(it.of.title, it.of.artist, it.of.art, it.ms, it.plays, it.of, it.of.id) },
                artists = names(named(used, period, ::within) { it.artists }) { entry -> tracks.filter { credits(it.of.artist, entry.name) } },
                albums = names(named(used, period, ::within) { it.albums }) { entry -> tracks.filter { it.of.albumKey == entry.key } },
            )
        }

        private class Tally<T>(val of: T, var ms: Long = 0, var plays: Int = 0)

        private fun credits(line: String, name: String) = line.contains(name, ignoreCase = true)

        private fun names(tallies: List<Tally<NameEntry>>, theirs: (NameEntry) -> List<Tally<TrackEntry>>): List<Heard> =
            tallies.sortedByDescending { it.ms }.take(TOP).map { tally ->
                val best = theirs(tally.of).maxByOrNull { it.ms }?.of
                Heard(tally.of.name, tally.of.sub.orEmpty(), best?.art ?: tally.of.art, tally.ms, tally.plays, best, tally.of.key)
            }

        private inline fun tracksOf(used: List<StoredBucket>, period: ListeningPeriod, within: (LocalDate) -> Boolean): List<Tally<TrackEntry>> {
            val all = LinkedHashMap<String, Tally<TrackEntry>>()
            for (bucket in used) for (track in bucket.tracks) {
                val (ms, plays) = heard(period, track.ms, track.plays, track.days, within)
                if (ms <= 0 && plays <= 0) continue
                all.getOrPut(track.id) { Tally(track) }.apply {
                    this.ms += ms
                    this.plays += plays
                }
            }
            return all.values.toList()
        }

        private inline fun named(
            used: List<StoredBucket>, period: ListeningPeriod, within: (LocalDate) -> Boolean, of: (StoredBucket) -> List<NameEntry>,
        ): List<Tally<NameEntry>> {
            val all = LinkedHashMap<String, Tally<NameEntry>>()
            for (bucket in used) for (entry in of(bucket)) {
                val (ms, plays) = heard(period, entry.ms, entry.plays, entry.days, within)
                if (ms <= 0) continue
                all.getOrPut(entry.key) { Tally(entry) }.apply {
                    this.ms += ms
                    this.plays += plays
                }
            }
            return all.values.toList()
        }

        /** A month's figures whole, or for a week the days of it that count. */
        private inline fun heard(period: ListeningPeriod, ms: Long, plays: Int, days: Map<String, DayStats>, within: (LocalDate) -> Boolean): Pair<Long, Int> {
            if (period != ListeningPeriod.WEEK) return ms to plays
            var m = 0L
            var p = 0
            for ((day, stats) in days) {
                val at = runCatching { LocalDate.parse(day) }.getOrNull() ?: continue
                if (!within(at)) continue
                m += stats.ms
                p += stats.plays
            }
            return m to p
        }

        private fun bars(period: ListeningPeriod, from: LocalDate?, today: LocalDate, days: Map<LocalDate, Long>, first: YearMonth?): List<ListeningBar> = when (period) {
            ListeningPeriod.WEEK -> (0L..6L).map { from!!.plusDays(it) }.map { ListeningBar(it, days[it] ?: 0L, false) }
            ListeningPeriod.MONTH -> (1..today.lengthOfMonth()).map { today.withDayOfMonth(it) }.map { ListeningBar(it, days[it] ?: 0L, false) }
            ListeningPeriod.YEAR -> months(YearMonth.of(today.year, 1), YearMonth.of(today.year, 12), days)
            // The last year and a bit at most: older months are in the figures, not in the picture.
            ListeningPeriod.ALL -> {
                val last = YearMonth.from(today)
                val start = maxOf(first ?: last, last.minusMonths(17))
                months(minOf(start, last.minusMonths(5)), last, days)
            }
        }

        private fun months(from: YearMonth, to: YearMonth, days: Map<LocalDate, Long>): List<ListeningBar> {
            val sums = days.entries.groupingBy { YearMonth.from(it.key) }.fold(0L) { sum, day -> sum + day.value }
            return generateSequence(from) { it.plusMonths(1).takeIf { next -> next <= to } }.map { ListeningBar(it.atDay(1), sums[it] ?: 0L, true) }.toList()
        }

        private fun streak(days: Map<LocalDate, Long>, today: LocalDate): Int {
            fun heard(day: LocalDate) = (days[day] ?: 0L) >= ENOUGH_MS
            var day = if (heard(today)) today else today.minusDays(1)
            var count = 0
            while (heard(day)) {
                count++
                day = day.minusDays(1)
            }
            return count
        }
    }
}
