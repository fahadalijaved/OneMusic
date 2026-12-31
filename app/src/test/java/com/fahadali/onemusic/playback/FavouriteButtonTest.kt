package com.fahadali.onemusic.playback

import android.os.Bundle
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaLibraryInfo
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.OneMusicApp
import com.fahadali.onemusic.engine.library.storeKey
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.PlaybackService
import com.fahadali.onemusic.engine.playback.SessionCommands
import com.fahadali.onemusic.engine.playback.toMediaItem
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

/** The session's Favourite button: there for a song on the phone or a YouTube Music track, toggles the favourites, and shows the heart's state. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class FavouriteButtonTest {

    private val app = ApplicationProvider.getApplicationContext<OneMusicApp>()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Runs the main looper until [condition] holds (the stores read and write on background threads), for at most 30 s (a busy machine takes its time). */
    private fun idleUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 30_000
        while (true) {
            idle()
            if (condition()) return
            check(System.currentTimeMillis() < deadline) { "condition not met in time" }
            Thread.sleep(10)
        }
    }

    private fun controllerInfo() = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
        app.packageName, 0, 0, MediaLibraryInfo.VERSION_INT, MediaLibraryInfo.VERSION_INT, true, Bundle.EMPTY, true,
    )

    private val local = Song(
        videoId = "content://media/external/audio/media/42",
        title = "Song",
        artist = "Artist",
        thumbnailUrl = null,
        localUri = "content://media/external/audio/media/42",
    )

    private fun MediaSession.actions() = mediaButtonPreferences.map { it.sessionCommand?.customAction }
    private fun MediaSession.favouriteName() =
        mediaButtonPreferences.first { it.sessionCommand?.customAction == SessionCommands.TOGGLE_FAVORITE }.displayName.toString()

    private lateinit var controller: ServiceController<PlaybackService>
    private val service: PlaybackService get() = controller.get()

    @Before
    fun setUp() {
        nothingPlayedYet(app)
        controller = Robolectric.buildService(PlaybackService::class.java).create()
        idle()
    }

    /** Failed or not: a session left open keeps every later test from opening its own. */
    @After
    fun tearDown() {
        controller.destroy()
        idle()
    }

    @Test
    fun aSongOnThePhoneHasAHeartThatTogglesTheFavourites() {
        val session = checkNotNull(service.onGetSession(controllerInfo()))
        // Nothing playing: no heart.
        assertEquals(listOf(SessionCommands.TOGGLE_SHUFFLE, SessionCommands.CYCLE_REPEAT), session.actions())

        session.player.setMediaItem(local.toMediaItem())
        idleUntil { SessionCommands.TOGGLE_FAVORITE in session.actions() }
        assertEquals(
            listOf(SessionCommands.TOGGLE_FAVORITE, SessionCommands.TOGGLE_SHUFFLE, SessionCommands.CYCLE_REPEAT),
            session.actions(),
        )
        assertEquals("Add to favourites", session.favouriteName())

        service.toggleFavourite()
        idleUntil { session.favouriteName() == "Remove from favourites" }
        assertTrue(local.storeKey in app.graph.favourites.ids.value)

        // A change made in the app shows on the button too.
        runBlocking { app.graph.favourites.toggle(local) }
        idleUntil { session.favouriteName() == "Add to favourites" }
    }

    @Test
    fun aYouTubeMusicTrackHasTheHeartToo() {
        val session = checkNotNull(service.onGetSession(controllerInfo()))
        val track = Song(videoId = "dQw4w9WgXcQ", title = "Track", artist = "Band", thumbnailUrl = null)
        session.player.setMediaItem(track.toMediaItem())
        idle()
        assertEquals(listOf(SessionCommands.TOGGLE_FAVORITE, SessionCommands.TOGGLE_SHUFFLE, SessionCommands.CYCLE_REPEAT), session.actions())
        service.toggleFavourite()
        idleUntil { app.graph.favourites.isFavourite(track) }
        assertEquals("dQw4w9WgXcQ", runBlocking { app.graph.favourites.load() }.single().song.id)
    }

    @Test
    fun aSongThatIsNeitherAFileNorATrackHasNoHeart() {
        val session = checkNotNull(service.onGetSession(controllerInfo()))
        // A bare stream: no file on the phone, and no YouTube Music video id.
        val stream = MediaItem.Builder().setMediaId("stream-1").setUri("https://example.com/stream.m4a").build()
        session.player.setMediaItem(stream)
        idle()
        service.toggleFavourite()
        idle()
        assertEquals(listOf(SessionCommands.TOGGLE_SHUFFLE, SessionCommands.CYCLE_REPEAT), session.actions())
        assertTrue(runBlocking { app.graph.favourites.load() }.isEmpty())
    }
}
