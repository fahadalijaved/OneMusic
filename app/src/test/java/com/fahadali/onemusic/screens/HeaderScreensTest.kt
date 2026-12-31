package com.fahadali.onemusic.screens

import android.media.AudioManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.ui.shell.MainTab
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The main screen's fixed header ("OneMusic", Search and the menu, the tab row pinned under it) on two tabs, scrolled, in dark and
 * unfolded with the side menu; the YouTube Music home with short song shelves; Now Playing with its volume bar, light and dark.
 * Pictures: app/build/screens.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class HeaderScreensTest {
    @Test fun youtubeMusic() = ShellScreens.main("header-youtube-music", MainTab.YOUTUBE_MUSIC)
    @Test fun tracks() = ShellScreens.main("header-tracks", MainTab.TRACKS, { LibraryScreens.seedSongs(nowPlaying = 1, many = true) })
    @Test fun tracksScrolled() =
        ShellScreens.scrolled("header-tracks-scrolled", MainTab.TRACKS, { LibraryScreens.seedSongs(nowPlaying = 1, many = true) })
    @Test fun youtubeMusicScrolled() = ShellScreens.scrolled("header-youtube-music-scrolled", MainTab.YOUTUBE_MUSIC)

    @Test @Config(qualifiers = Screens.PHONE_NIGHT)
    fun tracksDark() = ShellScreens.main("header-tracks", MainTab.TRACKS, { LibraryScreens.seedSongs(nowPlaying = 1, many = true) })

    @Test @Config(qualifiers = Screens.PHONE_NIGHT)
    fun tracksScrolledDark() =
        ShellScreens.scrolled("header-tracks-scrolled", MainTab.TRACKS, { LibraryScreens.seedSongs(nowPlaying = 1, many = true) })

    @Test @Config(qualifiers = Screens.UNFOLDED)
    fun tracksUnfolded() = ShellScreens.main("header-tracks", MainTab.TRACKS, { LibraryScreens.seedSongs(nowPlaying = 1, many = true) })

    @Test @Config(qualifiers = Screens.UNFOLDED)
    fun youtubeMusicUnfolded() = ShellScreens.main("header-youtube-music", MainTab.YOUTUBE_MUSIC)

    @Test fun shortShelves() = YouTubeMusicScreens.shortShelves()

    @Test fun nowPlaying() = atTwoThirdsVolume { NowPlayingScreens.playing() }

    @Test @Config(qualifiers = Screens.PHONE_NIGHT)
    fun nowPlayingDark() = atTwoThirdsVolume { NowPlayingScreens.playing() }

    @Test @Config(qualifiers = Screens.UNFOLDED)
    fun nowPlayingUnfolded() = atTwoThirdsVolume { NowPlayingScreens.playing() }

    /** The media stream about two thirds up, so the volume bar shows a level (Robolectric's starts it at 0, muted). */
    private fun atTwoThirdsVolume(shoot: () -> Unit) {
        val audio = Screens.app().getSystemService(AudioManager::class.java)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * 2 / 3, 0)
        shoot()
    }
}
