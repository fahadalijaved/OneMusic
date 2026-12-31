package com.fahadali.onemusic.screens

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Offline: the YouTube Music tab, Favourites, search, the queue, the Downloads tab and "Also ready offline" (unfolded, w841). Pictures: app/build/screens. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.UNFOLDED)
class OfflineUnfoldedScreensTest {
    @Test fun ytmOfflineReady() = YouTubeMusicScreens.offlineReady()
    @Test fun ytmOfflineEmpty() = YouTubeMusicScreens.offlineEmpty()
    @Test fun ytmOfflineMode() = YouTubeMusicScreens.offlineMode()
    @Test fun favoritesOffline() = LibraryScreens.favouritesOffline()
    @Test fun searchOffline() = LibraryScreens.searchOffline()
    @Test fun queueOffline() = QueueScreens.offline()
    @Test fun downloadsTab() = YouTubeMusicScreens.downloadsTab()
    @Test fun playlistsSmartDownloaded() = LibraryScreens.smartDownloaded()
    @Test fun manageTabsDownloads() = YouTubeMusicScreens.manageTabsDownloads()
    @Test fun downloadsAlsoReady() = DownloadsScreens.alsoReady()
}
