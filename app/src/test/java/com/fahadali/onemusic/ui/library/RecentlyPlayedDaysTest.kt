package com.fahadali.onemusic.ui.library

import com.fahadali.onemusic.engine.library.LibrarySort
import com.fahadali.onemusic.engine.library.PlainLetters
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.stats.StoredBucket
import com.fahadali.onemusic.engine.stats.TrackEntry
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.LibraryLists
import com.fahadali.onemusic.ui.library.list.SmartList
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

/** Recently played's rows under the days they were last played. */
class RecentlyPlayedDaysTest {

    @Test
    fun aSongsLastPlayCountsAcrossMonths() {
        val months = listOf(
            StoredBucket(month = "2026-12", tracks = listOf(TrackEntry("a", last = 90))),
            StoredBucket(month = "2026-11", tracks = listOf(TrackEntry("a", last = 20), TrackEntry("b", last = 30))),
        )
        assertEquals(mapOf("a" to 90L, "b" to 30L), SmartList.lastPlayed(months))
    }

    @Test
    fun eachDayHasOneHeadingOverItsSongs() {
        val songs = listOf("a", "b", "c").map { Song(it, "Song $it", "Artist", null) }
        val lists = LibraryLists(LibraryListsTest.Words, PlainLetters, LibrarySort(Locale.ENGLISH))
        val model = lists.smartPage(songs, 1) { if (it.videoId == "c") "Yesterday" else "Today" }
        val said = model.items.mapNotNull {
            when (it) {
                is LibraryItem.Section -> it.label
                is LibraryItem.SongRow -> it.song.videoId
                else -> null
            }
        }
        assertEquals(listOf("Today", "a", "b", "Yesterday", "c"), said)
        assertEquals("the headings don't count as songs", listOf(0, 1, 2), model.items.filterIsInstance<LibraryItem.SongRow>().map { it.index })
    }
}
