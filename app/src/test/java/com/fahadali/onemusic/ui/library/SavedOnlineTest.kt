package com.fahadali.onemusic.ui.library

import com.fahadali.onemusic.engine.library.AlbumSort
import com.fahadali.onemusic.engine.library.GroupKind
import com.fahadali.onemusic.engine.library.LibraryGroup
import com.fahadali.onemusic.engine.library.LibrarySort
import com.fahadali.onemusic.engine.library.PlainLetters
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.LibraryLists
import com.fahadali.onemusic.ui.library.list.PulledLibrary
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The albums and artists saved on the YouTube Music account, listed among the phone's own. */
class SavedOnlineTest {

    private fun card(title: String, line: String, browseId: String?, videoId: String? = null) = ShelfItem(title, line, "https://$title", videoId, browseId)

    private val shelves = listOf(
        HomeShelf("Playlists", listOf(card("Mix", "Playlist • You", "VLPLabc"))),
        HomeShelf("Albums", listOf(card("Blue", "Album • Joni Mitchell • 1971", "MPREb_blue"), card("Demo", "Single • Nobody", "MPREb_demo"))),
        HomeShelf("Artists", listOf(card("Joni Mitchell", "12 songs", "MPLAUCjoni"))),
        HomeShelf("Subscriptions", listOf(card("Joni Mitchell", "900K subscribers", "UCjoni"), card("MGMT", "2M subscribers", "UCmgmt"))),
        HomeShelf("Podcasts", listOf(card("Talk", "Podcast", "MPSPtalk"))),
    )

    @Test
    fun albumsSayTheirArtistAndYear() {
        val albums = PulledLibrary.albumsOf(shelves)
        assertEquals(listOf("Blue", "Demo"), albums.map { it.title })
        assertEquals(listOf("Joni Mitchell", "Nobody"), albums.map { it.subtitle })
        assertEquals(listOf(1971, null), albums.map { it.year })
        assertEquals("MPREb_blue", albums[0].online)
        assertEquals(0, albums[0].songCount)
    }

    @Test
    fun anArtistOfTheSongsAndOfTheSubscriptionsIsOne() {
        val artists = PulledLibrary.artistsOf(shelves)
        assertEquals(listOf("UCjoni", "UCmgmt"), artists.map { it.online })
        assertNull(artists[0].subtitle)
    }

    @Test
    fun theyAreListedInTheTabsOrderAndAreNotSelected() {
        val here = LibraryGroup("lib:album:a:b", GroupKind.ALBUM, "Come In", "Nobody", null, listOf("content://1"))
        val lists = LibraryLists(LibraryListsTest.Words, PlainLetters, LibrarySort(Locale.ENGLISH))
        val model = lists.albums(listOf(here) + PulledLibrary.albumsOf(shelves), AlbumSort.NAME, reversed = false, grid = false, { emptyList() }, 1)
        val rows = model.items.filterIsInstance<LibraryItem.GroupRow>()
        assertEquals(listOf("Blue", "Come In", "Demo"), rows.map { it.group.title })
        assertTrue(rows[0].subtitle.contains("Joni Mitchell") && rows[0].subtitle.contains("YouTube Music"))
        assertEquals(listOf(false, true, false), rows.map(LibraryItem::selectable))
        assertFalse("no letter headings", model.items.any { it is LibraryItem.Section })
    }

    @Test
    fun signedOutThereAreNone() {
        val pulled = PulledLibrary.of(false, true, emptyList(), emptyList(), false, emptySet(), shelves)
        assertTrue(pulled.albums.isEmpty() && pulled.artists.isEmpty())
    }
}
