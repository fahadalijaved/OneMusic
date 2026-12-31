package com.fahadali.onemusic.cast

import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaLibraryInfo
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.OneMusicApp
import com.fahadali.onemusic.engine.cast.CastSession
import com.fahadali.onemusic.engine.cast.CastState
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.PlaybackService
import com.fahadali.onemusic.engine.playback.toMediaItem
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.playback.PacedAudioTrack
import java.io.File
import java.time.Duration
import kotlinx.coroutines.flow.flowOf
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

/** The playback service itself with a TV ([FakeTv]): what its controllers (the notification, the phone's volume keys, the screens) see. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], shadows = [PacedAudioTrack::class])
class CastServiceTest {

    private val app = ApplicationProvider.getApplicationContext<OneMusicApp>()
    private val tv = FakeTv(SystemClock::elapsedRealtime)
    private val cast = CastSession { flowOf(listOf(tv.device)) }
    private lateinit var session: MediaSession
    private lateinit var service: ServiceController<PlaybackService>
    private lateinit var controller: MediaController

    private fun until(what: String, condition: () -> Boolean) {
        val main = shadowOf(Looper.getMainLooper())
        val deadline = System.currentTimeMillis() + 60_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "never: $what; TV ${tv.state} ${tv.title}, asked ${tv.asked}; ${cast.state.value}; phone state ${controller.playbackState}, plays ${controller.playWhenReady}, ${controller.playbackSuppressionReason}, ${controller.mediaItemCount} songs, ${controller.playerError?.cause}" }
            main.idleFor(Duration.ofMillis(10))
            // The player's own thread now and then misses that the time was moved on; a message wakes it.
            Thread.getAllStackTraces().keys.filterIsInstance<HandlerThread>().filter { it.name == "ExoPlayer:Playback" }.forEach { it.looper?.let(::Handler)?.post {} }
            Thread.sleep(2)
        }
    }

    @Before
    fun setUp() {
        app.graph.settings[Keys.AUTOPLAY] = false
        app.graph.settings[Keys.PLAY_SPEED] = 1.5f
        app.graph.cast = cast
        service = Robolectric.buildService(PlaybackService::class.java).create()
        val info = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
            app.packageName, 0, 0, MediaLibraryInfo.VERSION_INT, MediaLibraryInfo.VERSION_INT, true, Bundle.EMPTY, true,
        )
        session = checkNotNull(service.get().onGetSession(info))
        val connecting = MediaController.Builder(app, session.token).buildAsync()
        while (!connecting.isDone) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
        controller = connecting.get()
        val dir = File(app.cacheDir, "songs").apply { mkdirs() }
        controller.setMediaItems(
            listOf("One", "Two").map { name ->
                val uri = android.net.Uri.fromFile(wav(dir, name, 60_000)).toString()
                Song(videoId = uri, title = name, artist = "Somebody", thumbnailUrl = null, localUri = uri).toMediaItem()
            },
        )
        controller.prepare()
        controller.play()
        until("the phone plays") { controller.isPlaying }
        cast.playOn(tv.device)
        until("the TV plays") { tv.state == "PLAYING" && controller.isPlaying && cast.volume.value != null }
    }

    @After
    fun tearDown() {
        controller.release()
        service.destroy()
        tv.close()
    }

    @Test
    fun `the phone's keys turn the TV up and down, and everything is the phone's again afterwards`() {
        assertEquals("One", tv.title)
        until("a volume of its own") { controller.deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE && controller.deviceVolume == 40 }
        // As the phone's volume keys do it.
        session.player.increaseDeviceVolume(0)
        until("louder") { tv.volume in 0.44..0.46 && controller.deviceVolume == 45 }
        session.player.setDeviceVolume(80, 0)
        until("as set") { tv.volume in 0.79..0.81 }
        assertEquals("the song's own speed on a TV", 1f, controller.playbackParameters.speed)

        cast.playHere()
        until("the phone's own") { controller.deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_LOCAL && !tv.running }
        until("and its speed") { controller.playbackParameters.speed == 1.5f && controller.isPlaying }
    }

    @Test
    fun `the notification's buttons reach the TV`() {
        controller.pause()
        until("paused") { tv.state == "PAUSED" }
        controller.play()
        until("playing") { tv.state == "PLAYING" }
        controller.seekToNextMediaItem()
        until("the next song") { tv.title == "Two" && tv.state == "PLAYING" }
        assertTrue(cast.away)
    }

    @Test
    fun `the service going away leaves the TV`() {
        service.get().onDestroy()
        until("left") { !tv.running }
        assertEquals(CastState.Phone, cast.state.value)
        service = Robolectric.buildService(PlaybackService::class.java).create()
    }
}
