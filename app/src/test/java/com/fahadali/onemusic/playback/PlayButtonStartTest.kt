package com.fahadali.onemusic.playback

import android.app.AlarmManager
import android.app.Service
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.OneMusicApp
import com.fahadali.onemusic.cast.wav
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.PlaybackService
import com.fahadali.onemusic.engine.playback.toMediaItem
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.AudioDeviceInfoBuilder

/**
 * A headset's play button starts the service in the foreground, and Android ends an app whose service then shows no notification within
 * ten seconds, whether or not there is anything to play.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], shadows = [PacedAudioTrack::class])
class PlayButtonStartTest {

    private val app = ApplicationProvider.getApplicationContext<OneMusicApp>()
    private lateinit var controller: ServiceController<PlaybackService>
    private val service: PlaybackService get() = controller.get()

    private fun run(ms: Long) = repeat((ms / 20).toInt()) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
        Thread.sleep(2)
    }

    private fun press(key: Int) {
        val intent = Intent(Intent.ACTION_MEDIA_BUTTON).setClass(app, PlaybackService::class.java)
            .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, key))
        service.onStartCommand(intent, 0, 1)
    }

    /** The notification the service was last in the foreground with; 0, it never was. */
    private val shown: Int get() = shadowOf(service as Service).lastForegroundNotificationId

    @Before
    fun setUp() {
        app.graph.settings[Keys.AUTOPLAY] = false
        nothingPlayedYet(app)
        controller = Robolectric.buildService(PlaybackService::class.java).create()
        val uri = Uri.fromFile(wav(app.cacheDir, "One", 40_000)).toString()
        service.player.setMediaItem(Song(videoId = uri, title = "One", artist = "Somebody", thumbnailUrl = null, localUri = uri).toMediaItem())
        run(200)
    }

    @After
    fun tearDown() {
        controller.destroy()
    }

    @Test
    fun `the button plays, and the player's own notification stays`() {
        press(KeyEvent.KEYCODE_MEDIA_PLAY)
        run(9_000)
        assertTrue(service.player.playWhenReady)
        assertEquals("the player's own", 1001, shown)
        assertFalse(shadowOf(service as Service).isForegroundStopped)
    }

    @Test
    fun `paused, it rests after ten minutes, the phone's sleep counted`() {
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
        fun ours() = alarms.scheduledAlarms.filter { it.onAlarmListener != null && it.tag == "onemusic:paused" }
        press(KeyEvent.KEYCODE_MEDIA_PLAY)
        run(2_000)
        assertTrue("nothing to wait for while it plays", ours().isEmpty())
        press(KeyEvent.KEYCODE_MEDIA_PAUSE)
        run(500)
        val alarm = ours().single()
        assertEquals("a clock that goes on in the phone's sleep", AlarmManager.ELAPSED_REALTIME_WAKEUP, alarm.type)
        assertEquals(10 * 60_000.0, (alarm.triggerAtMs - SystemClock.elapsedRealtime()).toDouble(), 2_000.0)
        assertFalse("ready to go on until then", shadowOf(service as Service).isForegroundStopped)
        alarm.onAlarmListener!!.onAlarm()
        assertTrue("no active app any more", shadowOf(service as Service).isForegroundStopped)
        assertFalse("its notification stays", shadowOf(service as Service).notificationShouldRemoved)
        press(KeyEvent.KEYCODE_MEDIA_PLAY)
        run(2_000)
        assertTrue("it plays again", service.player.playWhenReady)
        assertTrue("and the alarm is off", ours().isEmpty())
    }

    @Test
    fun `a car that presses play as it connects, with that turned off`() {
        app.graph.settings[Keys.BLUETOOTH_STARTS_MUSIC] = false
        run(11_000)
        val car = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP).build()
        shadowOf(app.getSystemService(AudioManager::class.java)).addOutputDevice(car, /* notifyAudioDeviceCallbacks = */ true)
        press(KeyEvent.KEYCODE_MEDIA_PLAY)
        run(9_000)
        assertFalse(service.player.playWhenReady)
        assertKeptAndGone()
    }

    @Test
    fun `a button that pauses`() {
        press(KeyEvent.KEYCODE_MEDIA_PAUSE)
        run(9_000)
        assertKeptAndGone()
    }

    @Test
    fun `nothing to play`() {
        service.player.clearMediaItems()
        run(200)
        press(KeyEvent.KEYCODE_MEDIA_PLAY)
        run(9_000)
        assertKeptAndGone()
    }

    @Test
    fun `the app swiped away right after the press`() {
        press(KeyEvent.KEYCODE_MEDIA_PAUSE)
        service.onTaskRemoved(Intent(Intent.ACTION_MAIN))
        assertKeptAndGone()
    }

    private fun assertKeptAndGone() {
        assertEquals("a notification in time", 1002, shown)
        assertTrue("and gone again", shadowOf(service as Service).isForegroundStopped)
    }
}
