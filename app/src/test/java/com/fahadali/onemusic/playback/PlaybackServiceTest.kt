package com.fahadali.onemusic.playback

import android.os.Bundle
import android.os.Looper
import androidx.media3.common.MediaLibraryInfo
import androidx.media3.common.Player
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.OneMusicApp
import com.fahadali.onemusic.engine.playback.PlaybackService
import com.fahadali.onemusic.engine.playback.SessionCommands
import com.fahadali.onemusic.engine.settings.Keys
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

/** The playback service starts with its session, keeps Previous and Next in place, stores repeat and offers Shuffle and Repeat. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class PlaybackServiceTest {

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun ownController(packageName: String) = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
        packageName,
        /* pid = */ 0,
        /* uid = */ 0,
        MediaLibraryInfo.VERSION_INT,
        MediaLibraryInfo.VERSION_INT,
        /* trusted = */ true,
        Bundle.EMPTY,
        /* isPackageNameVerified = */ true,
    )

    private lateinit var controller: ServiceController<PlaybackService>

    /** Failed or not: a session left open keeps every later test from opening its own. */
    @After
    fun tearDown() {
        controller.destroy()
        idle()
    }

    @Test
    fun theServiceOpensItsSessionAndStoresRepeat() {
        val app = ApplicationProvider.getApplicationContext<OneMusicApp>()
        app.graph.settings[Keys.REPEAT_MODE] = Player.REPEAT_MODE_ONE
        nothingPlayedYet(app)
        controller = Robolectric.buildService(PlaybackService::class.java).create()
        val service = controller.get()
        idle()

        val session = checkNotNull(service.onGetSession(ownController(app.packageName)))
        assertEquals(PlaybackService.SESSION_ID, session.id)
        assertTrue(session.sessionExtras.getBoolean(MediaConstants.EXTRAS_KEY_SLOT_RESERVATION_SEEK_TO_PREV))
        assertTrue(session.sessionExtras.getBoolean(MediaConstants.EXTRAS_KEY_SLOT_RESERVATION_SEEK_TO_NEXT))
        assertEquals("the stored repeat is back", Player.REPEAT_MODE_ONE, session.player.repeatMode)

        val buttons = session.mediaButtonPreferences
        assertEquals(
            listOf(SessionCommands.TOGGLE_SHUFFLE, SessionCommands.CYCLE_REPEAT),
            buttons.map { it.sessionCommand?.customAction },
        )

        session.player.repeatMode = Player.REPEAT_MODE_ALL
        idle()
        assertEquals(Player.REPEAT_MODE_ALL, app.graph.settings[Keys.REPEAT_MODE])
    }
}
