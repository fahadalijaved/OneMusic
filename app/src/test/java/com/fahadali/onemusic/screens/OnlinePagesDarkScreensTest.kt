package com.fahadali.onemusic.screens

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The online album, artist and playlist pages and the pages of cards (phone, dark). Pictures: app/build/screens. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE_NIGHT)
class OnlinePagesDarkScreensTest {
    @Test fun albumOnline() = OnlinePageScreens.albumOnline()
    @Test fun albumCollapsed() = OnlinePageScreens.albumCollapsed()
    @Test fun artistOnline() = OnlinePageScreens.artistOnline()
    @Test fun playlistOnline() = OnlinePageScreens.playlistOnline()
    @Test fun playlistSavedHere() = OnlinePageScreens.playlistSavedHere()
    @Test fun playlistSavingHere() = OnlinePageScreens.playlistSavingHere()
    @Test fun playlistGone() = OnlinePageScreens.playlistGone()
    @Test fun playlistOwned() = OnlinePageScreens.playlistOwned()
    @Test fun loading() = OnlinePageScreens.loading()
    @Test fun offline() = OnlinePageScreens.offline()
    @Test fun error() = OnlinePageScreens.error()
    @Test fun explore() = OnlinePageScreens.explore()
    @Test fun charts() = OnlinePageScreens.charts()
    @Test fun chartsCountry() = OnlinePageScreens.chartsCountry()
    @Test fun moods() = OnlinePageScreens.moodsGrid()
    @Test fun moodPage() = OnlinePageScreens.moodPage()
    @Test fun relatedPage() = OnlinePageScreens.relatedPage()
    @Test fun newReleases() = OnlinePageScreens.newReleases()
    @Test fun mixes() = OnlinePageScreens.mixesPage()
    @Test fun settingsVersions() = OnlinePageScreens.settingsVersions()
}
