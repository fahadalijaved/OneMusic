package com.fahadali.onemusic.screens

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The full online search, and the account's library in Favourites, Playlists and Add to playlist (phone, dark). Pictures: app/build/screens. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE_NIGHT)
class SearchSyncDarkScreensTest {
    @Test fun searchBrowse() = LibraryScreens.searchBrowse()
    @Test fun searchSuggestions() = LibraryScreens.searchSuggestions()
    @Test fun searchAll() = LibraryScreens.searchAll()
    @Test fun searchVideos() = LibraryScreens.searchVideos()
    @Test fun searchArtists() = LibraryScreens.searchArtists()
    @Test fun searchLibrary() = LibraryScreens.searchLibrary()
    @Test fun searchOfflineFilters() = LibraryScreens.searchOfflineFilters()
    @Test fun favouritesYouTube() = LibraryScreens.favouritesYouTube()
    @Test fun playlistsYouTube() = LibraryScreens.playlistsYouTube()
    @Test fun addToYouTubePlaylist() = LibraryScreens.addToYouTubePlaylist()
}
