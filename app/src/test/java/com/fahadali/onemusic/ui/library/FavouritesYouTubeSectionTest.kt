package com.fahadali.onemusic.ui.library

import com.fahadali.onemusic.engine.library.Favourite
import com.fahadali.onemusic.engine.library.FavouriteSort
import com.fahadali.onemusic.engine.library.LibrarySort
import com.fahadali.onemusic.engine.library.PlainLetters
import com.fahadali.onemusic.engine.library.StoredSong
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.settings.FavouriteFilters
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.LibraryLists
import com.fahadali.onemusic.ui.library.list.PulledLibrary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.Locale

/**
 * The Favourites tab with the account's liked songs: shown with OneMusic's own favourites (never copied into them), once when both
 * have a song (the favourite wins), filtered and sorted with them (a like has no date of OneMusic's: by date added they come after,
 * in Liked Music's order, under their own heading), signed out none, and offline the ones that cannot play dimmed and not played.
 */
class FavouritesYouTubeSectionTest {

    private val lists = LibraryLists(LibraryListsTest.Words, PlainLetters, LibrarySort(Locale.ENGLISH))

    private fun millis(year: Int, month: Int) = YearMonth.of(year, month).atDay(10).atStartOfDay().toEpochSecond(ZoneOffset.UTC) * 1000

    private fun local(id: Int, title: String, artist: String) = Song(
        videoId = "content://media/external/audio/media/$id", title = title, artist = artist, thumbnailUrl = null,
        localUri = "content://media/external/audio/media/$id", localId = id.toLong(), durationText = "3:00",
    )

    private fun online(id: String, title: String, artist: String) =
        Song(videoId = id.padEnd(11, 'x'), title = title, artist = artist, thumbnailUrl = null, durationText = "4:00")

    private val phoneSong = local(1, "Harbour", "Lena Marsh")
    private val keptOnline = online("kept", "Lanterns", "Ada Ferreira")
    private val favourites = listOf(
        Favourite(millis(2026, 11), StoredSong.of(phoneSong)) to phoneSong,
        Favourite(millis(2026, 10), StoredSong.of(keptOnline)) to keptOnline,
    )
    private val likes = listOf(
        online("zulu", "Zebra Crossing", "Band"),
        online("kept", "Lanterns", "Ada Ferreira"),
        online("alpha", "Apple Tree", "Choir"),
    )

    private fun titles(items: List<LibraryItem>) = items.mapNotNull {
        when (it) {
            is LibraryItem.SongRow -> it.song.title
            is LibraryItem.Section -> "[${it.label}]"
            else -> null
        }
    }

    @Test
    fun likesFollowTheFavouritesOnceEachUnderTheirOwnHeading() {
        val model = lists.favourites(favourites, FavouriteSort.DATE_ADDED, FavouriteFilters.ALL, 1, likes)
        assertEquals(
            listOf("[NOVEMBER 2026]", "Harbour", "[OCTOBER 2026]", "Lanterns", "[Liked on YouTube Music]", "Zebra Crossing", "Apple Tree"),
            titles(model.items),
        )
        val rows = model.items.filterIsInstance<LibraryItem.SongRow>()
        assertEquals("the favourite wins: kept by OneMusic", listOf(false, false, true, true), rows.map { it.liked })
        assertTrue(rows.first { it.title() == "Lanterns" }.favouriteKeys.isNotEmpty())
        assertEquals(listOf("Harbour", "Lanterns", "Zebra Crossing", "Apple Tree"), model.songs.map { it.title })
        assertEquals("ids are unique", model.items.size, model.items.map { it.id }.toSet().size)
    }

    @Test
    fun theSortAndTheFilterTakeTheLikesToo() {
        val byName = lists.favourites(favourites, FavouriteSort.NAME, FavouriteFilters.ALL, 1, likes)
        assertEquals(listOf("Apple Tree", "Harbour", "Lanterns", "Zebra Crossing"), byName.songs.map { it.title })
        val byArtist = lists.favourites(favourites, FavouriteSort.ARTIST, FavouriteFilters.ALL, 1, likes)
        assertEquals(listOf("Ada Ferreira", "Band", "Choir", "Lena Marsh"), byArtist.songs.map { it.artist })
        val youTube = lists.favourites(favourites, FavouriteSort.DATE_ADDED, FavouriteFilters.YOUTUBE, 1, likes)
        assertEquals(listOf("Lanterns", "Zebra Crossing", "Apple Tree"), youTube.songs.map { it.title })
        val phone = lists.favourites(favourites, FavouriteSort.DATE_ADDED, FavouriteFilters.PHONE, 1, likes)
        assertEquals(listOf("Harbour"), phone.songs.map { it.title })
    }

    @Test
    fun offlineTheLikesThatCannotPlayAreDimmedAndNotPlayed() {
        val model = lists.favourites(
            favourites, FavouriteSort.DATE_ADDED, FavouriteFilters.ALL, 1, likes,
            unavailable = { it.videoId.startsWith("zulu") },
        )
        val zebra = model.items.filterIsInstance<LibraryItem.SongRow>().single { it.song.title == "Zebra Crossing" }
        assertTrue(zebra.unavailable)
        assertEquals(-1, zebra.index)
        assertFalse(model.songs.any { it.title == "Zebra Crossing" })
        val apple = model.items.filterIsInstance<LibraryItem.SongRow>().single { it.song.title == "Apple Tree" }
        assertEquals("the index counts only what plays", model.songs.indexOfFirst { it.title == "Apple Tree" }, apple.index)
    }

    @Test
    fun signedOutTheAccountAddsNothingAndALikeTakenOffGoesAtOnce() {
        assertEquals(PulledLibrary(connected = true), PulledLibrary.of(false, true, likes, emptyList(), false, emptySet()))
        val pulled = PulledLibrary.of(true, true, likes, emptyList(), false, unliked = setOf(likes[0].videoId))
        assertEquals(listOf("Lanterns", "Apple Tree"), pulled.likes.map { it.title })
        val model = lists.favourites(favourites, FavouriteSort.DATE_ADDED, FavouriteFilters.ALL, 1, PulledLibrary().likes)
        assertEquals(listOf("Harbour", "Lanterns"), model.songs.map { it.title })
    }

    private fun LibraryItem.SongRow.title() = song.title
}
