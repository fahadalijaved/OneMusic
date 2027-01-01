package com.fahadali.onemusic.ui.shell

import com.fahadali.onemusic.ui.shell.MainTab.COMPOSERS
import com.fahadali.onemusic.ui.shell.MainTab.ALBUMS
import com.fahadali.onemusic.ui.shell.MainTab.ARTISTS
import com.fahadali.onemusic.ui.shell.MainTab.DOWNLOADS
import com.fahadali.onemusic.ui.shell.MainTab.EXPLORE
import com.fahadali.onemusic.ui.shell.MainTab.FAVORITES
import com.fahadali.onemusic.ui.shell.MainTab.FOLDERS
import com.fahadali.onemusic.ui.shell.MainTab.GENRES
import com.fahadali.onemusic.ui.shell.MainTab.PLAYLISTS
import com.fahadali.onemusic.ui.shell.MainTab.TRACKS
import com.fahadali.onemusic.ui.shell.MainTab.YOUTUBE_MUSIC
import com.fahadali.onemusic.ui.shell.MainTab.SPOTIFY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TabArrangementTest {

    @Test
    fun nothingStoredIsTheDefaultOrderAllOnButExplore() {
        val a = TabArrangement.resolve(emptyList(), emptyList())
        assertEquals(MainTab.defaultOrder, a.order)
        assertEquals(MainTab.defaultOrder - EXPLORE - DOWNLOADS - GENRES - COMPOSERS, a.visible)
        assertEquals(listOf(YOUTUBE_MUSIC, SPOTIFY, FAVORITES, PLAYLISTS, TRACKS, ALBUMS, ARTISTS, FOLDERS, EXPLORE, DOWNLOADS, GENRES, COMPOSERS), a.order)
        assertFalse("Explore starts off on a new install", a.isOn(EXPLORE))
        assertFalse("Downloads starts off too", a.isOn(DOWNLOADS))
    }

    @Test
    fun exploreNewToAnInstallStaysOff() {
        // Stored by a version before Explore: it joins the order after the tabs before it, off; everything else stays as it was.
        val stored = listOf("tracks", "albums", "artists", "folders", "playlists", "favorites", "youtube_music")
        val a = TabArrangement.resolve(stored, listOf("folders"))
        assertEquals(listOf(TRACKS, ALBUMS, ARTISTS, FOLDERS, EXPLORE, DOWNLOADS, GENRES, COMPOSERS, PLAYLISTS, FAVORITES, YOUTUBE_MUSIC, SPOTIFY), a.order)
        assertEquals(listOf(TRACKS, ALBUMS, ARTISTS, PLAYLISTS, FAVORITES, YOUTUBE_MUSIC, SPOTIFY), a.visible)
        assertFalse(a.isOn(EXPLORE))
        // Saved and read again it stays off; turned on, it stays on.
        assertEquals(a, TabArrangement.resolve(a.storedOrder, a.storedHidden))
        val on = a.withTab(EXPLORE, true)
        assertTrue(TabArrangement.resolve(on.storedOrder, on.storedHidden).isOn(EXPLORE))
    }

    @Test
    fun storedOrderAndHiddenTabsAreKept() {
        val a = TabArrangement.resolve(
            listOf("tracks", "albums", "artists", "folders", "playlists", "favorites", "youtube_music"),
            listOf("folders", "youtube_music"),
        )
        assertEquals(listOf(TRACKS, ALBUMS, ARTISTS, FOLDERS, EXPLORE, DOWNLOADS, GENRES, COMPOSERS, PLAYLISTS, FAVORITES, YOUTUBE_MUSIC, SPOTIFY), a.order)
        assertEquals(listOf(TRACKS, ALBUMS, ARTISTS, PLAYLISTS, FAVORITES, SPOTIFY), a.visible)
        assertEquals(listOf("folders", "explore", "downloads", "genres", "composers", "youtube_music"), a.storedHidden)
        assertEquals(a, TabArrangement.resolve(a.storedOrder, a.storedHidden))
    }

    @Test
    fun unknownAndRepeatedIdsAreSkipped() {
        val a = TabArrangement.resolve(listOf("tracks", "radio", "tracks"), listOf("radio"))
        // Only Tracks is known; every other tab takes its default place around it.
        assertEquals(MainTab.defaultOrder, a.order)
        assertEquals("only the four off by default", setOf(EXPLORE, DOWNLOADS, GENRES, COMPOSERS), a.hidden)
    }

    @Test
    fun aTabMissingFromTheStoredOrderTakesItsDefaultPlace() {
        // Stored before Albums existed: Albums goes after Tracks, where it sits in the default order.
        val a = TabArrangement.resolve(listOf("folders", "tracks", "artists", "youtube_music", "favorites", "playlists"), emptyList())
        assertEquals(listOf(FOLDERS, EXPLORE, DOWNLOADS, GENRES, COMPOSERS, TRACKS, ALBUMS, ARTISTS, YOUTUBE_MUSIC, SPOTIFY, FAVORITES, PLAYLISTS), a.order)
        assertTrue(a.isOn(ALBUMS))
    }

    @Test
    fun atLeastOneTabIsAlwaysOn() {
        val all = MainTab.entries.map { it.id }
        val a = TabArrangement.resolve(listOf("artists") + all, all)
        assertEquals(listOf(ARTISTS), a.visible)
        assertTrue(a.isLastOn(ARTISTS))
        assertSame(a, a.withTab(ARTISTS, false))
        assertFalse(a.withTab(TRACKS, true).isLastOn(ARTISTS))
    }

    @Test
    fun turningTabsOnAndOff() {
        val a = TabArrangement.DEFAULT.withTab(FAVORITES, false).withTab(FOLDERS, false)
        assertEquals(listOf(YOUTUBE_MUSIC, SPOTIFY, PLAYLISTS, TRACKS, ALBUMS, ARTISTS), a.visible)
        assertEquals(listOf(YOUTUBE_MUSIC, SPOTIFY, FAVORITES, PLAYLISTS, TRACKS, ALBUMS, ARTISTS, FOLDERS), a.withTab(FAVORITES, true).withTab(FOLDERS, true).visible)
    }

    @Test
    fun movingATab() {
        val a = TabArrangement.DEFAULT.moved(4, 0)
        assertEquals(listOf(TRACKS, YOUTUBE_MUSIC, SPOTIFY, FAVORITES, PLAYLISTS, ALBUMS, ARTISTS, FOLDERS, EXPLORE, DOWNLOADS, GENRES, COMPOSERS), a.order)
        assertEquals(a, a.moved(2, 2))
        assertEquals(a, a.moved(-1, 99))
        assertEquals(TabArrangement.DEFAULT.order, a.moved(0, 4).order)
    }

    @Test
    fun everyTabHasItsOwnId() {
        assertEquals(MainTab.entries.size, MainTab.entries.map { it.id }.toSet().size)
        MainTab.entries.forEach { assertSame(it, MainTab.byId(it.id)) }
    }
}
