package com.fahadali.onemusic.ui.listening

import android.content.res.Resources
import androidx.core.text.BidiFormatter
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.stats.Heard
import com.fahadali.onemusic.engine.stats.ListeningBar
import com.fahadali.onemusic.engine.stats.ListeningPeriod
import com.fahadali.onemusic.engine.stats.ListeningSummary
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs

/** The words of the listening page and of the picture made from it. */
class ListeningText(private val res: Resources, private val locale: Locale = Locale.getDefault()) {

    /** "12 h 40 min", "2 h", "38 min". */
    fun length(ms: Long): String {
        val minutes = ((ms + 30_000) / 60_000).toInt()
        return when {
            minutes < 60 -> res.getString(R.string.length_minutes, minutes)
            minutes % 60 == 0 -> res.getString(R.string.listening_hours, minutes / 60)
            else -> res.getString(R.string.length_hours, minutes / 60, minutes % 60)
        }
    }

    fun period(period: ListeningPeriod): String = res.getString(
        when (period) {
            ListeningPeriod.WEEK -> R.string.listening_week
            ListeningPeriod.MONTH -> R.string.listening_month
            ListeningPeriod.YEAR -> R.string.listening_year
            ListeningPeriod.ALL -> R.string.listening_all
        },
    )

    /** What the picture is called: "This week", "December", "2026", "All time". */
    fun name(summary: ListeningSummary, today: LocalDate): String = when (summary.period) {
        ListeningPeriod.MONTH -> today.month.getDisplayName(TextStyle.FULL_STANDALONE, locale)
        ListeningPeriod.YEAR -> today.year.toString()
        else -> period(summary.period)
    }

    /** "You listened for 12 h 40 min this month." */
    fun headline(summary: ListeningSummary): String = res.getString(
        when (summary.period) {
            ListeningPeriod.WEEK -> R.string.listening_says_week
            ListeningPeriod.MONTH -> R.string.listening_says_month
            ListeningPeriod.YEAR -> R.string.listening_says_year
            ListeningPeriod.ALL -> R.string.listening_says_all
        },
        unbroken(length(summary.totalMs)),
    )

    /** "Your biggest day was Tue 22 Dec, with 1 h 12 min." */
    fun best(summary: ListeningSummary): String {
        val best = summary.bars.maxBy { it.ms }
        return res.getString(if (best.monthLong) R.string.listening_says_best_month else R.string.listening_says_best_day, unbroken(day(best)), unbroken(length(best.ms)))
    }

    fun topSong(song: Heard): String =
        if (song.line.isEmpty()) res.getString(R.string.listening_says_song, name(song.name)) else res.getString(R.string.listening_says_song_by, name(song.name), name(song.line))

    /** The same where there is little room: of three artists or more, the first. Two may be one name ("Earth, Wind & Fire"). */
    fun topSongShort(song: Heard): String {
        val artists = song.line.split(", ")
        val first = if (artists.getOrNull(1)?.startsWith("The ") == true) 2 else 1
        return topSong(if (artists.size < first + 2) song else song.copy(line = artists.take(first).joinToString(", ")))
    }

    fun topArtist(artist: Heard): String = res.getString(R.string.listening_says_artist, name(artist.name), unbroken(length(artist.ms)))

    fun topAlbum(album: Heard): String = res.getString(R.string.listening_says_album, name(album.name), unbroken(length(album.ms)))

    fun topHour(summary: ListeningSummary, twentyFour: Boolean): String =
        res.getString(R.string.listening_says_hour, hour(summary.hours.indices.maxBy { summary.hours[it] }, twentyFour))

    /** A name in a sentence, whichever way either is written. */
    private fun name(name: String): String = BidiFormatter.getInstance(locale).unicodeWrap(name)

    /** Kept on one line: no-break spaces. */
    private fun unbroken(words: String): String = words.replace(' ', '\u00A0')

    /** "2 h 10 min more than this time last month"; null with nothing to compare, or next to no difference. */
    fun compared(summary: ListeningSummary): String? {
        val before = summary.beforeMs ?: return null
        val by = summary.totalMs - before
        if (abs(by) < 5 * 60_000L) return null
        val then = when (summary.period) {
            ListeningPeriod.WEEK -> if (by > 0) R.string.listening_more_week else R.string.listening_less_week
            ListeningPeriod.MONTH -> if (by > 0) R.string.listening_more_month else R.string.listening_less_month
            else -> if (by > 0) R.string.listening_more_year else R.string.listening_less_year
        }
        return res.getString(then, length(abs(by)))
    }


    /** Under a bar: the day of the week, some of the days of a month, the month's first letter. */
    fun tick(bar: ListeningBar, period: ListeningPeriod, count: Int): String = when {
        bar.monthLong -> bar.from.month.getDisplayName(if (count > 12) TextStyle.NARROW_STANDALONE else TextStyle.SHORT_STANDALONE, locale)
        period == ListeningPeriod.WEEK -> bar.from.dayOfWeek.getDisplayName(TextStyle.SHORT_STANDALONE, locale)
        bar.from.dayOfMonth == 1 || bar.from.dayOfMonth % 5 == 0 -> bar.from.dayOfMonth.toString()
        else -> ""
    }

    /** What a tapped bar is: "Tue 22 Dec", "November 2026". */
    fun day(bar: ListeningBar): String {
        val skeleton = if (bar.monthLong) "MMMM yyyy" else "EEE d MMM"
        return DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(bar.from)
    }

    /** "1 Jan". */
    fun date(day: LocalDate): String =
        DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, "d MMM"), locale).format(day)

    /** "21:00" or "9 PM", as the phone writes hours. */
    fun hour(h: Int, twentyFour: Boolean): String =
        DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, if (twentyFour) "Hm" else "h"), locale).format(java.time.LocalTime.of(h % 24, 0))

    fun plays(count: Int): String = res.getQuantityString(R.plurals.listening_plays, count, count)
}
