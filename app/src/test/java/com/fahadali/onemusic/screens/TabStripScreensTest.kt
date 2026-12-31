package com.fahadali.onemusic.screens

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.ui.shell.MainTab
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The main screen's tab row (TabPillStrip): at rest on the first tab and on one in the middle, held half way through a swipe, in dark,
 * right to left, at a large font scale and on the unfolded screen (where the side menu takes the row's place). Pictures: app/build/screens.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class TabStripScreensTest {
    @Test fun first() = ShellScreens.main("tabs-youtube-music", MainTab.YOUTUBE_MUSIC)
    @Test fun middle() = ShellScreens.main("tabs-albums", MainTab.ALBUMS)
    @Test fun halfWay() = ShellScreens.midSwipe("tabs-half-way", MainTab.PLAYLISTS)

    @Test @Config(qualifiers = Screens.PHONE_NIGHT)
    fun middleDark() = ShellScreens.main("tabs-albums", MainTab.ALBUMS)

    @Test @Config(qualifiers = Screens.PHONE_NIGHT)
    fun halfWayDark() = ShellScreens.midSwipe("tabs-half-way", MainTab.PLAYLISTS)

    @Test fun rightToLeft() = ShellScreens.midSwipe("tabs-half-way-rtl", MainTab.PLAYLISTS, rtl = true)

    @Test @Config(fontScale = 1.3f)
    fun largeFont() = ShellScreens.main("tabs-albums-font-1.3", MainTab.ALBUMS)

    @Test @Config(qualifiers = Screens.UNFOLDED)
    fun unfolded() = ShellScreens.main("tabs-albums", MainTab.ALBUMS)
}
