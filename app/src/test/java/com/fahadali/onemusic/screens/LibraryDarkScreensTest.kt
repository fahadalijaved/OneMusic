package com.fahadali.onemusic.screens

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The library tabs (Tracks, Albums, Artists, Folders) and the album, artist and folder pages (phone, dark). Pictures: app/build/screens. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE_NIGHT)
class LibraryDarkScreensTest {
    @Test fun tracksByName() = LibraryScreens.tracksByName()
    @Test fun tracksIndexHeld() = LibraryScreens.tracksIndexHeld()
    @Test fun tracksByDate() = LibraryScreens.tracksByDate()
    @Test fun albumsGrid() = LibraryScreens.albumsGrid()
    @Test fun albumsList() = LibraryScreens.albumsList()
    @Test fun artists() = LibraryScreens.artists()
    @Test fun artistsGrid() = LibraryScreens.artistsGrid()
    @Test fun folders() = LibraryScreens.folders()
    @Test fun genres() = LibraryScreens.genres()
    @Test fun genrePage() = LibraryScreens.genrePage()
    @Test fun composers() = LibraryScreens.composers()
    @Test fun folderTree() = LibraryScreens.folderTree()
    @Test fun albumPage() = LibraryScreens.albumPage()
    @Test fun folderPage() = LibraryScreens.folderPage()
    @Test fun tracksSortMenu() = LibraryScreens.tracksSortMenu()
    @Test fun tracksMore() = LibraryScreens.tracksMore()
    @Test fun artistPage() = LibraryScreens.artistPage()
    @Test fun gonePage() = LibraryScreens.gonePage()
    @Test fun searchRecents() = LibraryScreens.searchRecents()
    @Test fun searchResults() = LibraryScreens.searchResults()
    @Test fun searchFiltered() = LibraryScreens.searchFiltered()
    @Test fun searchNothing() = LibraryScreens.searchNothing()
    @Test fun searchOnline() = LibraryScreens.searchOnline()
    @Test fun searchOnlineLoading() = LibraryScreens.searchOnlineLoading()
    @Test fun searchOnlineError() = LibraryScreens.searchOnlineError()
    @Test fun searchOnlineOffline() = LibraryScreens.searchOnlineOffline()
}
