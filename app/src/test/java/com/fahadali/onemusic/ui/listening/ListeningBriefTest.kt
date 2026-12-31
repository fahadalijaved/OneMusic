package com.fahadali.onemusic.ui.listening

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.stats.ListeningPeriod
import com.fahadali.onemusic.engine.stats.StoredBucket
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Your listening in a line: the shortest time there is something to tell of, and a bar to each of its days. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ListeningBriefTest {

    private val words = ListeningText(ApplicationProvider.getApplicationContext<android.app.Application>().resources, Locale.UK)

    /** A Thursday. */
    private val today = LocalDate.of(2026, 12, 31)

    private fun brief(vararg days: Pair<Int, Long>, month: String = "2026-12") =
        ListeningBrief.of(listOf(StoredBucket(month = month, days = days.associate { (day, minutes) -> day to minutes * 60_000L })), words, today, DayOfWeek.MONDAY)

    @Test
    fun theWeekWhenThereIsMusicInIt() {
        val brief = brief(29 to 60, 31 to 120, 3 to 500)!!
        assertEquals(ListeningPeriod.WEEK, brief.summary.period)
        assertEquals("You listened for 3\u00A0h\u00A0this\u00A0week.", brief.line)
        assertEquals(7, brief.bars.size)
        assertEquals("Tuesday, half of the most", 0.5f, brief.bars[1])
        assertEquals("today, the most", 1f, brief.bars[3])
        assertEquals("Monday, none", 0f, brief.bars[0])
        assertEquals(3, brief.now)
    }

    @Test
    fun aWeekWithNextToNothingGivesWayToTheMonth() {
        val brief = brief(3 to 90, 31 to 2)!!
        assertEquals(ListeningPeriod.MONTH, brief.summary.period)
        assertTrue(brief.line, brief.line.endsWith("this\u00A0month."))
    }

    @Test
    fun aMonthIsShownByItsWeeks() {
        val brief = brief(3 to 90, 7 to 90, 8 to 45, 31 to 2)!!
        assertEquals(5, brief.bars.size)
        assertEquals("the first seven days", 1f, brief.bars[0])
        assertEquals("the next seven", 0.25f, brief.bars[1])
        assertEquals("the last days, today with them", 4, brief.now)
    }

    @Test
    fun allOfItWhenThisYearHasNothing() {
        assertEquals(ListeningPeriod.ALL, brief(3 to 90, month = "2025-11")!!.summary.period)
    }

    @Test
    fun aLittleIsToldWhereThereIsNoMore() {
        assertEquals("some minutes, and no more anywhere", 3 * 60_000L, brief(31 to 3)!!.summary.totalMs)
    }

    @Test
    fun nothingHeardNothingTold() {
        assertNull(brief())
        assertNull(ListeningBrief.of(emptyList(), words, today, DayOfWeek.MONDAY))
    }
}
