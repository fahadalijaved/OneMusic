package com.fahadali.onemusic.playback

import android.content.Context
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MediaSourceFactory
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.FakeMediaSource
import androidx.media3.test.utils.FakeTimeline
import androidx.media3.test.utils.TestExoPlayerBuilder
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.playback.Crossfade
import com.fahadali.onemusic.engine.playback.SessionPlayer
import com.fahadali.onemusic.engine.playback.SwappablePlayer
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A crossfade between two real ExoPlayers, on a clock the test moves: songs of ten seconds, a fade of three. What the simulated
 * players of [CrossfadeTest] can't show: that ExoPlayer goes on playing while the queue is put around its song, and that the session's
 * player reports the change as one player would.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class CrossfadePlayersTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val clock = FakeClock(0)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val settings = SettingsStore(context.getSharedPreferences("crossfade-players-test", Context.MODE_PRIVATE))
    private val attributes = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()
    private val players = mutableListOf<ExoPlayer>()
    private lateinit var current: ExoPlayer
    private lateinit var facade: SwappablePlayer
    private lateinit var fade: Crossfade

    /** What a controller hears of the change of song. */
    private val heard = mutableListOf<String>()

    private val follow = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (player === current) fade.onDeckEvents(current, events)
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) fade.onSeek()
        }
    }

    @Suppress("DEPRECATION")
    private object Songs : MediaSourceFactory {
        private val sound = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).setChannelCount(2).setSampleRate(44_100).build()

        override fun createMediaSource(mediaItem: MediaItem): MediaSource = FakeMediaSource(
            FakeTimeline(
                FakeTimeline.TimelineWindowDefinition.Builder()
                    .setUid(mediaItem.mediaId)
                    .setMediaItem(mediaItem)
                    .setDurationUs(10 * C.MICROS_PER_SECOND)
                    .setDefaultPositionUs(0)
                    .setWindowPositionInFirstPeriodUs(0)
                    .build(),
            ),
            sound,
        )

        override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider) = this
        override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy) = this
        override fun getSupportedTypes() = intArrayOf(C.CONTENT_TYPE_OTHER)
    }

    private fun build(): ExoPlayer =
        TestExoPlayerBuilder(context).setClock(clock).setMediaSourceFactory(Songs).build().also { players += it }

    /** [ms] of time, a frame at a time, for the players and the app alike. */
    private fun run(ms: Long) {
        val main = shadowOf(Looper.getMainLooper())
        repeat((ms / STEP).toInt()) {
            clock.advanceTime(STEP)
            main.idleFor(Duration.ofMillis(STEP))
            // The players' own threads: let them take what is due before more time passes.
            repeat(3) { Thread.sleep(1); main.idle() }
        }
    }

    /** Runs until the session is [positionMs] into its song [id] (songs load on threads of their own, in their own time). */
    private fun runTo(id: String, positionMs: Long) {
        repeat(3_000) {
            if (facade.currentMediaItem?.mediaId == id && current.currentPosition >= positionMs) return
            run(STEP)
        }
        error("never got $positionMs into $id")
    }

    private fun MutableList<String>.note(what: String) { if (lastOrNull() != what) add(what) }

    @Before
    fun setUp() {
        settings[Keys.CROSSFADE_SECONDS] = 3
        current = build()
        current.addListener(follow)
        facade = SwappablePlayer(SessionPlayer(current))
        facade.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = heard.note("song ${mediaItem?.mediaId}")
            override fun onIsPlayingChanged(isPlaying: Boolean) = heard.note("playing $isPlaying")
        })
        fade = Crossfade(
            scope = scope,
            settings = settings,
            sleepTimer = null,
            deck = { current },
            buildSpare = ::build,
            blends = { true },
            handOver = { out, into ->
                facade.adopt(
                    out, into, attributes,
                    moveListeners = {
                        out.removeListener(follow)
                        into.addListener(follow)
                        current = into
                    },
                    wrap = { SessionPlayer(it) },
                )
            },
            clock = clock::elapsedRealtime,
        )
        fade.start()
        facade.setMediaItems(listOf("a", "b", "c").map { MediaItem.Builder().setMediaId(it).setUri("https://example.com/$it").build() })
        facade.prepare()
        facade.play()
    }

    @After
    fun tearDown() {
        scope.cancel()
        players.forEach(ExoPlayer::release)
    }

    @Test
    fun threeSongsBlendOneIntoTheNext() {
        runTo("a", 6_500)
        val first = players[0]
        assertEquals("a", facade.currentMediaItem?.mediaId)
        assertEquals("the second player waits with the next song", listOf("b", false), listOf(players[1].currentMediaItem?.mediaId, players[1].isPlaying))

        runTo("b", 1_000)
        val second = players[1]
        assertEquals("b", facade.currentMediaItem?.mediaId)
        assertEquals("the queue is all there", listOf("a", "b", "c"), (0 until facade.mediaItemCount).map { facade.getMediaItemAt(it).mediaId })
        assertEquals(1, facade.currentMediaItemIndex)
        assertTrue("both sound at once", first.isPlaying && second.isPlaying)
        assertTrue("a goes on where it was: ${first.currentPosition}", first.currentPosition in 7_950..8_150)
        assertTrue("a is on its way out: ${first.volume}", first.volume in 0.3f..0.95f)

        run(2_500)
        assertEquals("a is over, and its player waits with c", listOf("c", false), listOf(first.currentMediaItem?.mediaId, first.isPlaying))
        assertEquals(1f, second.volume)
        assertTrue(second.isPlaying)
        assertNull(first.playerError)

        runTo("c", 500)
        assertEquals("c", facade.currentMediaItem?.mediaId)
        assertEquals("the first player brings c", 2, players.size)
        assertTrue(first.isPlaying)
        assertEquals(2, facade.currentMediaItemIndex)

        assertEquals(listOf("song a", "playing true", "song b", "song c"), heard)
    }

    @Test
    fun aSkipInTheFadeLeavesOneSongPlaying() {
        runTo("b", 1_000)
        facade.seekToNextMediaItem()
        run(400)
        assertEquals("c", facade.currentMediaItem?.mediaId)
        assertEquals(1, players.count { it.isPlaying })
        assertEquals(1f, current.volume)
    }

    @Test
    fun aPauseInTheFadeStopsBoth() {
        runTo("b", 1_000)
        facade.pause()
        run(100)
        assertEquals(0, players.count { it.isPlaying })
        facade.play()
        run(200)
        assertEquals(listOf(current), players.filter { it.isPlaying })
        assertEquals(1f, current.volume)
        assertEquals("b", facade.currentMediaItem?.mediaId)
    }

    private companion object {
        const val STEP = 20L
    }
}
