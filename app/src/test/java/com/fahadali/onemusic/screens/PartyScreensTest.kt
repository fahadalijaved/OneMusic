package com.fahadali.onemusic.screens

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The player while listening together, on the phone and unfolded. Pictures: app/build/screens. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class PartyScreensTest {
    @Test fun player() = NowPlayingScreens.together()
    @Test fun menu() = NowPlayingScreens.togetherMenu()
    @Test fun scan() = SettingsScreens.togetherScan()
    @Test fun invited() = SettingsScreens.togetherInvited()

    @Test
    @Config(qualifiers = Screens.UNFOLDED)
    fun playerUnfolded() = NowPlayingScreens.together()
}
