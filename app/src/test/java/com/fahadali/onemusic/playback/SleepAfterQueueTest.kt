package com.fahadali.onemusic.playback

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MediaSourceFactory
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.FakeMediaSource
import androidx.media3.test.utils.FakeTimeline
import androidx.media3.test.utils.TestExoPlayerBuilder
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.PlaybackEvent
import com.fahadali.onemusic.engine.playback.ServiceHost
import com.fahadali.onemusic.engine.playback.SleepTimer
import com.fahadali.onemusic.engine.playback.SleepTimerFeature
import com.fahadali.onemusic.engine.playback.toMediaItem
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.SettingsStore
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The sleep timer that waits for the end of the queue, on a real ExoPlayer with songs of two seconds and a clock the test moves. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SleepAfterQueueTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val clock = FakeClock(0)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val timer = SleepTimer(clock::elapsedRealtime)
    private val events = MutableSharedFlow<PlaybackEvent>(extraBufferCapacity = 64)
    private lateinit var player: ExoPlayer

    @Suppress("DEPRECATION")
    private object Songs : MediaSourceFactory {
        private val sound = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).setChannelCount(2).setSampleRate(44_100).build()

        override fun createMediaSource(mediaItem: MediaItem): MediaSource = FakeMediaSource(
            FakeTimeline(
                FakeTimeline.TimelineWindowDefinition.Builder()
                    .setUid(mediaItem.mediaId).setMediaItem(mediaItem).setDurationUs(2 * C.MICROS_PER_SECOND)
                    .setDefaultPositionUs(0).setWindowPositionInFirstPeriodUs(0).build(),
            ),
            sound,
        )

        override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider) = this
        override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy) = this
        override fun getSupportedTypes() = intArrayOf(C.CONTENT_TYPE_OTHER)
    }

    private inner class Host : ServiceHost {
        override val context get() = this@SleepAfterQueueTest.context
        override val settings = SettingsStore(context.getSharedPreferences("sleep-after-queue-test", Context.MODE_PRIVATE))
        override val runtime = RuntimeState()
        override val scope get() = this@SleepAfterQueueTest.scope
        override val player get() = this@SleepAfterQueueTest.player
        override val sessionPlayer: Player get() = player
        override val events get() = this@SleepAfterQueueTest.events
    }

    private fun song(name: String, tier: QueueTier = QueueTier.CONTEXT) =
        Song(videoId = name.padEnd(11, 'x'), title = name, artist = "Artist", thumbnailUrl = null, queueTier = tier).toMediaItem()

    private val playing: String get() = player.currentMediaItem?.mediaId.orEmpty().trimEnd('x')

    /** Moves the clock on. After each step the player's own thread is waited for: on a busy computer it falls behind the clock otherwise. */
    private fun run(ms: Long) {
        val main = shadowOf(Looper.getMainLooper())
        repeat((ms / STEP).toInt()) {
            clock.advanceTime(STEP)
            main.idleFor(Duration.ofMillis(STEP))
            repeat(3) {
                val caughtUp = CountDownLatch(1)
                Handler(player.playbackLooper).post(caughtUp::countDown)
                caughtUp.await(10, TimeUnit.SECONDS)
                main.idle()
            }
        }
    }

    /** Runs until the music stops by itself, at most [songs] songs. */
    private fun runUntilItStops(songs: Int = 8) {
        repeat((songs * 2_500 / STEP).toInt()) {
            run(STEP)
            if (!player.playWhenReady || player.playbackState == Player.STATE_ENDED) return
        }
        error("still playing $playing")
    }

    @Before
    fun setUp() {
        player = TestExoPlayerBuilder(context).setClock(clock).setMediaSourceFactory(Songs).build()
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) events.tryEmit(PlaybackEvent.QueueEnded)
            }
        })
        SleepTimerFeature(timer, clock::elapsedRealtime).onAttach(Host())
    }

    @After
    fun tearDown() {
        scope.cancel()
        player.release()
    }

    private fun play(vararg items: MediaItem, from: Int = 0) {
        player.setMediaItems(items.toList(), from, 0)
        player.prepare()
        player.play()
        timer.startAfterQueue()
    }

    @Test
    fun itStopsAfterTheListenersLastSongThoughAutoPlaysFollow() {
        play(song("a"), song("b"), song("auto", QueueTier.AUTOPLAY))
        runUntilItStops()
        assertEquals("the next one waits at its start", "auto", playing)
        assertTrue(player.currentPosition < 200)
        assertFalse(timer.isRunning)
    }

    @Test
    fun songsAddedMeanwhileArePlayedToo() {
        play(song("a"), song("auto", QueueTier.AUTOPLAY))
        run(1_000)
        player.addMediaItem(1, song("b", QueueTier.USER_QUEUE))
        run(2_000)
        assertEquals("b", playing)
        assertTrue(timer.afterQueue.value)
        runUntilItStops()
        assertEquals("auto", playing)
        assertFalse(timer.isRunning)
    }

    @Test
    fun repeatAllEndsWithTheRound() {
        player.repeatMode = Player.REPEAT_MODE_ALL
        play(song("a"), song("b"), song("c"), from = 1)
        runUntilItStops()
        assertEquals("back at the first, and stopped", "a", playing)
        assertFalse(timer.isRunning)
    }

    @Test
    fun repeatOneEndsWithTheSong() {
        player.repeatMode = Player.REPEAT_MODE_ONE
        play(song("a"), song("b"))
        runUntilItStops()
        assertEquals("a", playing)
        assertFalse(player.playWhenReady)
        assertFalse(timer.isRunning)
    }

    @Test
    fun aQueueWithNothingAfterItRunsOut() {
        play(song("a"), song("b"))
        runUntilItStops()
        assertEquals(Player.STATE_ENDED, player.playbackState)
        assertFalse(timer.isRunning)
    }

    @Test
    fun aSkipPastTheLastSongPlaysTheNextOneOnly() {
        play(song("a"), song("auto1", QueueTier.AUTOPLAY), song("auto2", QueueTier.AUTOPLAY))
        run(500)
        player.seekToNext()
        run(500)
        assertEquals("auto1", playing)
        assertTrue("it goes on: the listener asked for this one", player.playWhenReady && timer.afterQueue.value)
        runUntilItStops()
        assertEquals("AutoPlay's others are not theirs", "auto2", playing)
        assertFalse(timer.isRunning)
    }

    @Test
    fun turnedOffTheMusicGoesOn() {
        play(song("a"), song("auto", QueueTier.AUTOPLAY))
        run(500)
        timer.cancel()
        run(2_500)
        assertEquals("auto", playing)
        assertTrue(player.isPlaying)
    }

    private companion object {
        const val STEP = 50L
    }
}
