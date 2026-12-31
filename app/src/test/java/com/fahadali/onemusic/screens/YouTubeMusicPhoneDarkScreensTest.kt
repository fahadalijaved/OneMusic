package com.fahadali.onemusic.screens

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The YouTube Music tab's states, its card menu, Show all and the Explore tab (phone, dark). Pictures: app/build/screens. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE_NIGHT)
class YouTubeMusicPhoneDarkScreensTest {
    @Test fun signedIn() = YouTubeMusicScreens.signedIn()
    @Test fun shelves() = YouTubeMusicScreens.shelves()
    @Test fun mood() = YouTubeMusicScreens.mood()
    @Test fun signedOut() = YouTubeMusicScreens.signedOut()
    @Test fun loading() = YouTubeMusicScreens.loading()
    @Test fun loadingCache() = YouTubeMusicScreens.loadingCache()
    @Test fun offlineCache() = YouTubeMusicScreens.offlineCache()
    @Test fun offline() = YouTubeMusicScreens.offline()
    @Test fun error() = YouTubeMusicScreens.error()
    @Test fun empty() = YouTubeMusicScreens.empty()
    @Test fun expired() = YouTubeMusicScreens.expired()
    @Test fun cardMenu() = YouTubeMusicScreens.cardMenu()
    @Test fun showAll() = YouTubeMusicScreens.showAll()
    @Test fun exploreTab() = YouTubeMusicScreens.exploreTab()
}
