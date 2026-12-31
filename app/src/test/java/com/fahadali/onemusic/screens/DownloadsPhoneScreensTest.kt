package com.fahadali.onemusic.screens

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Downloads page, Download on an album page, a playlist's menu, Favourites' badges and the settings rows (phone, light). Pictures: app/build/screens. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class DownloadsPhoneScreensTest {
    @Test fun downloadsEmpty() = DownloadsScreens.empty()
    @Test fun downloadsInProgress() = DownloadsScreens.inProgressPage()
    @Test fun downloadsDone() = DownloadsScreens.done()
    @Test fun downloadsSelection() = DownloadsScreens.selection()
    @Test fun downloadsStorageFull() = DownloadsScreens.storageFull()
    @Test fun albumPageDownloadOff() = OnlinePageScreens.albumDownload("off")
    @Test fun albumPageDownloadRunning() = OnlinePageScreens.albumDownload("running")
    @Test fun albumPageDownloadDone() = OnlinePageScreens.albumDownload("done")
    @Test fun playlistMenuDownload() = LibraryScreens.playlistMenuDownload()
    @Test fun favoritesBadges() = LibraryScreens.favouritesBadges()
    @Test fun settingsDownloads() = DownloadsScreens.settingsDownloads()
    @Test fun storageWithDownloads() = DownloadsScreens.storageWithDownloads()
    @Test fun audioQualityDownloads() = DownloadsScreens.audioQualityDownloads()
    @Test fun smartDownloadsSettings() = DownloadsScreens.smartDownloadsSettings()
    @Test fun downloadsEmptySmartOffer() = DownloadsScreens.emptySmartOffer()
    @Test fun downloadsRelinkAccess() = DownloadsScreens.relinkAccess()
    @Test fun queueMenuDownload() = QueueScreens.downloadMenu()
    @Test fun queueRowMenu() = QueueScreens.rowMenu()
    @Test fun queueOnlineRowMenu() = QueueScreens.onlineRowMenu()
}
