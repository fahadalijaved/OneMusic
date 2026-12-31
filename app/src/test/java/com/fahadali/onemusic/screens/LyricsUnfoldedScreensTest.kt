package com.fahadali.onemusic.screens

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The lyrics view on a large foldable's inner screen, unfolded (a wide pane: the line is held in the middle). Pictures: app/build/screens. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.UNFOLDED)
class LyricsUnfoldedScreensTest {
    @Test fun lyricsSynced() = LyricsScreens.synced()
    @Test fun lyricsWord() = LyricsScreens.word()
    @Test fun lyricsUnsynced() = LyricsScreens.unsynced()
    @Test fun lyricsTranslated() = LyricsScreens.translated()
    @Test fun lyricsPick() = LyricsScreens.pick()
    @Test fun lyricsShareSheet() = NowPlayingScreens.lyricsShareSheet()
    @Test fun nowPlayingLyricsPick() = NowPlayingScreens.lyricsPickInPage()
    @Test fun lyricsNotFound() = LyricsScreens.notFound()
    @Test fun nowPlayingLyrics() = NowPlayingScreens.lyricsSynced()
}
