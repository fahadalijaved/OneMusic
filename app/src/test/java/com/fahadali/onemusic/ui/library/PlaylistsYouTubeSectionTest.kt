package com.fahadali.onemusic.ui.library

import com.fahadali.onemusic.engine.library.LibrarySort
import com.fahadali.onemusic.engine.library.PlainLetters
import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.engine.library.PlaylistSort
import com.fahadali.onemusic.engine.youtube.model.UserPlaylist
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.LibraryLists
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * The Playlists tab with the account's playlists: listed under Your playlists with OneMusic's own (by name among them, else after
 * them), each with a text source line ("YouTube Music · 34 songs", no logo), opening its YouTube Music page, not selectable or
 * dragged with OneMusic's, and offline still listed, dimmed.
 */
class PlaylistsYouTubeSectionTest {

    private val lists = LibraryLists(LibraryListsTest.Words, PlainLetters, LibrarySort(Locale.ENGLISH))

    private val mine = listOf(
        Playlist(id = "p1", title = "Road trip", created = 1, modified = 3, entries = emptyList()),
        Playlist(id = "p2", title = "Evening", created = 1, modified = 2, entries = emptyList()),
    )
    private val account = listOf(
        UserPlaylist("PLaaa", "Bedroom pop", "Playlist • You • 34 songs", "https://lh3.example/a=w120-h120"),
        UserPlaylist("PLbbb", "Workout", "Playlist • You", null),
        UserPlaylist("PLaaa", "Bedroom pop", "Playlist • You • 34 songs", null),
    )

    private fun rows(order: PlaylistSort, offline: Boolean = false) =
        lists.playlists(mine, order, emptyList(), { emptyList() }, 1, account, offline).items.filterIsInstance<LibraryItem.PlaylistRow>()

    @Test
    fun theAccountsPlaylistsComeAfterOneMusicsOnceEachWithASourceLine() {
        val rows = rows(PlaylistSort.MODIFIED)
        assertEquals(listOf("Road trip", "Evening", "Bedroom pop", "Workout"), rows.map { it.title })
        val bedroom = rows[2]
        assertEquals("YouTube Music · 34 songs", bedroom.subtitle)
        assertEquals("its one line says how many at the end", "34 songs", bedroom.count)
        assertEquals("VLPLaaa", bedroom.online)
        assertNull("not one of OneMusic's: never selected, renamed or dragged with them", bedroom.playlistId)
        assertEquals("YouTube Music", rows[3].subtitle)
        assertEquals("not known: nothing at the end", "", rows[3].count)
        assertTrue(rows[3].arts.isEmpty())
        assertTrue(rows.none { it.unavailable })
    }

    @Test
    fun byNameTheyAreAmongOneMusicsAndOfflineTheyAreDimmed() {
        assertEquals(listOf("Bedroom pop", "Evening", "Road trip", "Workout"), rows(PlaylistSort.NAME).map { it.title })
        val offline = rows(PlaylistSort.CUSTOM, offline = true)
        assertEquals(listOf(false, false, true, true), offline.map { it.unavailable })
        val items = lists.playlists(emptyList(), PlaylistSort.MODIFIED, emptyList(), { emptyList() }, 1, account, false).items
        assertTrue("no headings, and with the account's alone the tab is not said to be empty", items.none { it is LibraryItem.Section || it is LibraryItem.Nothing })
        assertEquals("ids are unique", items.size, items.map { it.id }.toSet().size)
    }
}
