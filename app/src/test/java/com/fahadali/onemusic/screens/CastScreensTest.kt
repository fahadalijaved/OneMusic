package com.fahadali.onemusic.screens

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Playing on a TV: the output sheet with what is on the Wi-Fi, and the player meanwhile. Pictures: app/build/screens. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class CastScreensTest {
    @Test fun found() = NowPlayingScreens.outputFound()
    @Test fun searching() = NowPlayingScreens.outputSearching()
    @Test fun noneFound() = NowPlayingScreens.outputNoneFound()
    @Test fun connecting() = NowPlayingScreens.outputConnecting()
    @Test fun playing() = NowPlayingScreens.outputTv()
    @Test fun player() = NowPlayingScreens.onTv()
    @Test fun playerWaiting() = NowPlayingScreens.waitingForTv()
    @Test fun playerConnecting() = NowPlayingScreens.connectingToTv()

    @Test
    @Config(qualifiers = Screens.UNFOLDED)
    fun playerUnfolded() = NowPlayingScreens.onTv()

    @Test
    @Config(qualifiers = Screens.PHONE_NIGHT)
    fun playingDark() = NowPlayingScreens.outputTv()
}
