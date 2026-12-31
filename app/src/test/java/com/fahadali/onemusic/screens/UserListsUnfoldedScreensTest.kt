package com.fahadali.onemusic.screens

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Favourites, Playlists, a playlist's page, the album page's bar, selection mode and Add to playlist (unfolded foldable, light). Pictures: app/build/screens. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.UNFOLDED)
class UserListsUnfoldedScreensTest {
    @Test fun favourites() = LibraryScreens.favourites()
    @Test fun favouritesEmpty() = LibraryScreens.favouritesEmpty()
    @Test fun playlists() = LibraryScreens.playlists()
    @Test fun playlistPage() = LibraryScreens.playlistPage()
    @Test fun playlistsSaved() = LibraryScreens.playlistsSaved()
    @Test fun playlistPageSaved() = LibraryScreens.playlistPageSaved()
    @Test fun playlistEditing() = LibraryScreens.playlistEditing()
    @Test fun albumPage() = LibraryScreens.albumPage()
    @Test fun albumCollapsed() = LibraryScreens.albumCollapsed()
    @Test fun artistPage() = LibraryScreens.artistPage()
    @Test fun artistScrolled() = LibraryScreens.artistScrolled()
    @Test fun artistAlbums() = LibraryScreens.artistAlbums()
    @Test fun mostPlayed() = LibraryScreens.mostPlayed()
    @Test fun tracksSelecting() = LibraryScreens.tracksSelecting()
    @Test fun tracksSelectingScrolled() = LibraryScreens.tracksSelectingScrolled()
    @Test fun addToPlaylist() = LibraryScreens.addToPlaylist()
}
