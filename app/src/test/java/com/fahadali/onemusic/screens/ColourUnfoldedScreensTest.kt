package com.fahadali.onemusic.screens

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The song's colour: the mini player on two covers, and Now Playing's moving background at two moments (unfolded, light). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.UNFOLDED)
class ColourUnfoldedScreensTest {
    @Test fun barTintedOne() = NowPlayingScreens.barTinted(1)
    @Test fun barTintedThree() = NowPlayingScreens.barTinted(3)
    @Test fun livingStart() = NowPlayingScreens.living(0)
    @Test fun livingLater() = NowPlayingScreens.living(14)
}
