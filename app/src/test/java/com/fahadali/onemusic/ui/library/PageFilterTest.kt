package com.fahadali.onemusic.ui.library

import com.fahadali.onemusic.engine.library.LibrarySort
import com.fahadali.onemusic.engine.library.PlainLetters
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.LibraryLists
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A page's songs found by title or artist ([com.fahadali.onemusic.ui.library.list.ListModel.matching]). */
class PageFilterTest {

    private val lists = LibraryLists(LibraryListsTest.Words, PlainLetters, LibrarySort(Locale.ENGLISH))
    private val songs = listOf(
        Song("a", "Low Tide", "Marlow Fen", null),
        Song("b", "Glasshouse", "Ada Mire", null),
        Song("c", "High Tide", "Ada Mire", null),
    )
    private val nothing = LibraryItem.Caption("No songs match", 9)
    private fun found(words: String) = lists.smartPage(songs, 1, unavailable = { it.videoId == "a" }).matching(words, 1, nothing)
    private fun com.fahadali.onemusic.ui.library.list.ListModel.rows() = items.filterIsInstance<LibraryItem.SongRow>()

    @Test
    fun titlesAndArtistsMatchWhateverTheCase() {
        assertEquals(listOf("a", "c"), found("tide").rows().map { it.song.videoId })
        assertEquals(listOf("b", "c"), found(" ADA ").rows().map { it.song.videoId })
    }

    @Test
    fun playTakesTheSongsFoundAndEachRowKnowsItsPlaceAmongThem() {
        val model = found("tide")
        // The first is dimmed offline: listed, but not played.
        assertEquals(listOf("c"), model.songs.map { it.videoId })
        assertEquals(listOf(-1, 0), model.rows().map { it.index })
        assertEquals(1, (model.items.first() as LibraryItem.Header).songCount)
        assertEquals(LibraryItem.End, model.items.last())
    }

    @Test
    fun songsKeptOfflineUnderTheDownloadsKeepTheirOwnPlaces() {
        // The Downloaded list: one download, and two songs of the other list under it.
        val rows = listOf(
            LibraryItem.SongRow(songs[1], "", 0, 1),
            LibraryItem.SongRow(songs[0], "", 0, 2, online = true),
            LibraryItem.SongRow(songs[2], "", 1, 3, online = true),
        )
        val model = com.fahadali.onemusic.ui.library.list.ListModel(1, rows, listOf(songs[1]), onlineSongs = listOf(songs[0], songs[2])).matching("high", 1, nothing)
        assertEquals(listOf("c"), model.onlineSongs.map { it.videoId })
        assertEquals(0, model.rows().single().index)
        assertTrue("the downloads have no match", model.songs.isEmpty())
    }

    @Test
    fun nothingFoundIsSaid() {
        val model = found("zebra")
        assertTrue(model.rows().isEmpty())
        assertTrue(nothing in model.items)
        assertTrue(model.songs.isEmpty())
    }
}
