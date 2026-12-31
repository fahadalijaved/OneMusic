package com.fahadali.onemusic.ui.player.now.video

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.TextureView
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.media3.common.Player
import androidx.media3.session.SessionResult
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.client.PlaybackClient
import com.fahadali.onemusic.engine.playback.client.SessionConnector
import com.fahadali.onemusic.engine.playback.client.SessionLink
import com.fahadali.onemusic.engine.playback.SessionCommands
import com.fahadali.onemusic.engine.playback.video.VideoMode
import com.fahadali.onemusic.engine.playback.video.VideoOffer
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.QueueScreens
import com.fahadali.onemusic.screens.Screens
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The music video over the whole screen: what it shows, which way it turns, and when it goes. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class FullVideoTest {

    private lateinit var service: SessionLink.Listener

    /** A phone playing its second song; the service answers through [service]. */
    private fun playing() {
        Screens.prepare()
        val player: Player = QueueScreens.LivePlayer(LibraryScreens.songs(), 1)
        Screens.app().graph.playbackClient = PlaybackClient(
            SessionConnector { listener ->
                service = listener
                Futures.immediateFuture(object : SessionLink {
                    override val player = player
                    override val sessionExtras: Bundle = Bundle()
                    override fun send(action: String, args: Bundle): ListenableFuture<SessionResult> =
                        Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    override fun release() = Unit
                })
            },
            kotlinx.coroutines.MainScope(),
        )
    }

    private fun offer(width: Int, height: Int, available: Boolean = true, drawn: Boolean = true) {
        val id = LibraryScreens.songs()[1].videoId
        service.onCommand(SessionCommands.VIDEO_OFFER, VideoOffer(id, available, if (available) VideoMode.VIDEO else VideoMode.SONG, drawn = drawn && available, width = width, height = height).toBundle())
        Screens.settle(300)
    }

    private fun open(check: (ActivityScenario<FullVideoActivity>, FullVideoActivity) -> Unit) {
        playing()
        ActivityScenario.launch<FullVideoActivity>(Intent(Screens.app(), FullVideoActivity::class.java)).use { scenario ->
            scenario.onActivity { a ->
                Screens.settleUntil { Screens.app().graph.playbackClient.snapshot.value.connected }
                Screens.settle(300)
                check(scenario, a)
            }
        }
    }

    @Test
    fun aWideVideoTurnsThePhoneAndTheControlsGoAway() = open { _, a ->
        offer(1920, 1080)
        assertEquals(LibraryScreens.songs()[1].title, a.findViewById<TextView>(R.id.full_video_title).text.toString())
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, a.requestedOrientation)
        assertTrue(a.controlsShown)
        val controls = a.findViewById<View>(R.id.full_video_controls)
        Screens.settleUntil(30_000) { controls.visibility == View.GONE }
        assertFalse("they go while it plays", a.controlsShown)
        assertEquals(View.GONE, controls.visibility)
        a.findViewById<View>(R.id.full_video_picture).performClick()
        assertTrue("a tap brings them back", a.controlsShown)
        assertFalse(a.isFinishing)
    }

    /** The song plays and its picture is late: said in words, and the button still pauses the song. */
    @Test
    fun aLatePictureIsSaidUnderThePlayButton() = open { _, a ->
        val loading = a.findViewById<View>(R.id.full_video_loading)
        offer(0, 0, drawn = false)
        Screens.settle(600)
        assertTrue(loading.isShown)
        assertFalse(a.findViewById<View>(R.id.full_video_spinner).isShown)
        assertEquals(255, a.findViewById<ImageButton>(R.id.full_video_play).imageAlpha)
        Screens.settle(5_000)
        assertTrue("the controls stay up meanwhile", a.controlsShown)
        offer(1920, 1080)
        assertFalse(loading.isShown)
    }

    @Test
    fun aTallVideoStaysUpright() = open { _, a ->
        offer(720, 1280)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, a.requestedOrientation)
    }

    @Test
    fun itClosesWhenThePictureIsGoneForGood() = open { _, a ->
        offer(1920, 1080)
        offer(0, 0, available = false)
        assertFalse("not at once: the next song's picture may be on its way", a.isFinishing)
        Screens.settleUntil(30_000) { a.isFinishing }
        assertTrue(a.isFinishing)
    }

    @Test
    fun theButtonLeaves() = open { _, a ->
        offer(1920, 1080)
        a.findViewById<ImageButton>(R.id.full_video_leave).performClick()
        assertTrue(a.isFinishing)
    }

    /** The page underneath stops after this one has started: it must not take the picture away from it. */
    @Test
    fun thePageUnderneathDoesNotTakeThePicture() {
        playing()
        val client = Screens.app().graph.playbackClient
        val under = TextureView(Screens.app())
        val full = TextureView(Screens.app())
        client.setVideoView(under)
        client.setVideoView(full)
        client.dropVideoView(under)
        assertTrue(client.showsOn(full))
        client.dropVideoView(full)
        assertFalse(client.showsOn(full))
    }

    @Test
    fun awayFromTheScreenItLetsThePictureGo() = open { scenario, a ->
        offer(1920, 1080)
        val client = Screens.app().graph.playbackClient
        val picture = a.findViewById<TextureView>(R.id.full_video_picture)
        assertTrue(client.showsOn(picture))
        scenario.moveToState(Lifecycle.State.CREATED)
        assertFalse(client.showsOn(picture))
    }

    @Test
    fun theFloatingWindowHasThePicturesShapeAsFarAsAndroidTakesIt() {
        assertEquals(1.777f, VideoWindow.ratio(16f / 9f).toFloat(), 0.01f)
        assertEquals(0.5625f, VideoWindow.ratio(9f / 16f).toFloat(), 0.01f)
        assertEquals("wider than Android's widest", 2.38f, VideoWindow.ratio(3.5f).toFloat(), 0.01f)
        assertEquals("not known", 1.777f, VideoWindow.ratio(0f).toFloat(), 0.01f)
    }
}
