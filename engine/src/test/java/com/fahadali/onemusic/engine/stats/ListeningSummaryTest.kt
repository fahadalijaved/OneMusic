package com.fahadali.onemusic.engine.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ListeningSummaryTest {

    private val minute = 60_000L
    private val today = LocalDate.of(2026, 12, 24) // a Thursday

    private fun track(id: String, artist: String, days: Map<String, Pair<Long, Int>>, album: String? = null) = TrackEntry(
        id = id, title = "Song $id", artist = artist, albumKey = album, ms = days.values.sumOf { it.first } * minute, plays = days.values.sumOf { it.second },
        days = days.mapValuesTo(LinkedHashMap()) { DayStats(it.value.first * minute, it.value.second) },
    )

    private fun name(key: String, name: String, days: Map<String, Long>) = NameEntry(
        key = key, name = name, ms = days.values.sum() * minute, plays = days.size, days = days.mapValuesTo(LinkedHashMap()) { DayStats(it.value * minute, 1) },
    )

    private val december = StoredBucket(
        month = "2026-12",
        tracks = listOf(
            track("a", "Ada", mapOf("2026-12-02" to (30L to 9), "2026-12-22" to (4L to 1))),
            track("b", "Bo & Ada", mapOf("2026-12-23" to (12L to 3), "2026-12-24" to (8L to 2)), album = "album:x"),
        ),
        artists = listOf(name("artist:ada", "Ada", mapOf("2026-12-02" to 30L, "2026-12-22" to 4L)), name("artist:bo", "Bo", mapOf("2026-12-23" to 12L, "2026-12-24" to 8L))),
        albums = listOf(name("album:x", "X", mapOf("2026-12-23" to 12L, "2026-12-24" to 8L))),
        hours = List(24) { if (it == 21) 54 * minute else 0L },
        days = mapOf(2 to 30 * minute, 22 to 4 * minute, 23 to 12 * minute, 24 to 8 * minute),
    )
    private val november = StoredBucket(month = "2026-11", days = mapOf(3 to 20 * minute, 29 to 500 * minute), hours = List(24) { 0L })

    @Test
    fun aWeekCountsItsOwnDaysOnly() {
        val s = ListeningSummary.of(listOf(november, december), ListeningPeriod.WEEK, today)
        assertEquals(LocalDate.of(2026, 12, 21), s.from)
        assertEquals(24 * minute, s.totalMs)
        assertEquals(listOf("Song b", "Song a"), s.songs.map { it.name })
        assertEquals(5, s.songs[0].plays)
        assertEquals(1, s.songs[1].plays)
        assertEquals(listOf(0L, 4L, 12L, 8L, 0L, 0L, 0L), s.bars.map { it.ms / minute })
        assertEquals(3, s.streak)
        assertNull("nothing the week before", s.beforeMs)
        assertTrue("kept by the month only", s.hours.isEmpty())
    }

    @Test
    fun aMonthIsComparedWithTheSameDaysOfTheOneBefore() {
        val s = ListeningSummary.of(listOf(december, november), ListeningPeriod.MONTH, today)
        assertEquals(54 * minute, s.totalMs)
        assertEquals("the 29th of November is not reached yet", 20 * minute, s.beforeMs)
        assertEquals(31, s.bars.size)
        assertEquals(4, s.daysListened)
        assertEquals(listOf("Ada", "Bo"), s.artists.map { it.name })
        assertEquals("a", s.artists[0].track?.id)
        assertEquals("b", s.albums.single().track?.id)
        assertEquals(54 * minute, s.hours[21])
    }

    @Test
    fun allTimeAddsTheMonthsUpAndDrawsAtLeastHalfAYear() {
        val s = ListeningSummary.of(listOf(december, november), ListeningPeriod.ALL, today)
        assertEquals(574 * minute, s.totalMs)
        assertNull(s.beforeMs)
        assertEquals(6, s.bars.size)
        assertEquals(LocalDate.of(2026, 12, 1), s.bars.last().from)
        assertEquals(520 * minute, s.bars[4].ms)
    }

    @Test
    fun aDayWithoutMusicEndsTheStreakButTodayIsNotOver() {
        val quiet = december.copy(days = mapOf(22 to 4 * minute, 23 to 12 * minute))
        assertEquals(2, ListeningSummary.of(listOf(quiet), ListeningPeriod.WEEK, today).streak)
        assertEquals(0, ListeningSummary.of(listOf(quiet), ListeningPeriod.WEEK, today.plusDays(1)).streak)
    }

    @Test
    fun nothingHeardIsEmpty() {
        val s = ListeningSummary.of(emptyList(), ListeningPeriod.YEAR, today)
        assertTrue(s.empty)
        assertEquals(12, s.bars.size)
        assertEquals(0, s.streak)
    }
}
