package com.fahadali.onemusic.screens

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Now Playing's Song / Video switch on a music video (PHONE). Pictures: app/build/screens. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class VideoPhoneScreensTest {
    @Test fun song() = VideoScreens.song()
    @Test fun waiting() = VideoScreens.waiting()
    @Test fun video() = VideoScreens.video()

    @Test
    @Config(qualifiers = "+land")
    fun fullWaiting() = VideoScreens.fullWaiting()
}
