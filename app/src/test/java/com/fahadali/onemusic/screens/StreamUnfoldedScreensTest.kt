package com.fahadali.onemusic.screens

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Now Playing's stream status and frosted page, and Stream details (UNFOLDED). Pictures: app/build/screens. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.UNFOLDED)
class StreamUnfoldedScreensTest {
    @Test fun finding() = StreamScreens.finding()
    @Test fun buffering() = StreamScreens.buffering()
    @Test fun streaming() = StreamScreens.streaming()
    @Test fun saved() = StreamScreens.saved()
    @Test fun fromCache() = StreamScreens.fromCache()
    @Test fun details() = StreamScreens.details()
    @Test fun miniBuffering() = StreamScreens.miniBuffering()
}
