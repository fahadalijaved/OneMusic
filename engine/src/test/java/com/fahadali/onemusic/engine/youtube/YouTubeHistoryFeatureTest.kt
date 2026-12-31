package com.fahadali.onemusic.engine.youtube

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.fahadali.onemusic.engine.account.ACCOUNT_STATE
import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.account.AccountSummary
import com.fahadali.onemusic.engine.account.YouTubeProfile
import com.fahadali.onemusic.engine.playback.PlaybackEvent
import com.fahadali.onemusic.engine.playback.ServiceHost
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.MemoryPrefs
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

@OptIn(ExperimentalCoroutinesApi::class)
class YouTubeHistoryFeatureTest {

    private val settings = SettingsStore(MemoryPrefs())
    private val runtime = RuntimeState()
    private val reports = mutableListOf<String>()
    private var item: MediaItem = MediaItem.Builder().setMediaId("dQw4w9WgXcQ").build()
    private var position = 0L
    private var playing = true

    private val reporter = object : PlayReporter {
        override fun onPlaying(videoId: String) { reports += "playing $videoId" }
        override fun onProgress(videoId: String, positionSeconds: Long) { reports += "progress $videoId $positionSeconds" }
        override fun onTrackChanged(positionSeconds: Long) { reports += "changed $positionSeconds" }
        override fun onPlaybackFinished(positionSeconds: Long) { reports += "finished $positionSeconds" }
    }

    private val deck: ExoPlayer = Proxy.newProxyInstance(ExoPlayer::class.java.classLoader, arrayOf(ExoPlayer::class.java)) { _, method, _ ->
        when (method.name) {
            "getCurrentMediaItem" -> item
            "getCurrentPosition" -> position
            "isPlaying" -> playing
            else -> if (method.returnType == java.lang.Boolean.TYPE) false else null
        }
    } as ExoPlayer

    private val events = MutableSharedFlow<PlaybackEvent>(extraBufferCapacity = 16)

    private inner class Host(override val scope: CoroutineScope) : ServiceHost {
        override val context: Context get() = error("not used")
        override val settings = this@YouTubeHistoryFeatureTest.settings
        override val runtime = this@YouTubeHistoryFeatureTest.runtime
        override val player = deck
        override val sessionPlayer: Player get() = error("not used")
        override val events: SharedFlow<PlaybackEvent> = this@YouTubeHistoryFeatureTest.events
    }

    private fun signIn() {
        runtime[ACCOUNT_STATE] = signedIn
    }

    private fun TestScope.emit(event: PlaybackEvent) {
        events.tryEmit(event)
        runCurrent()
    }

    private fun TestScope.attach() {
        YouTubeHistoryFeature(reporter).onAttach(Host(backgroundScope))
        runCurrent()
    }

    @Test
    fun signedInPlaysAreReported() = runTest {
        signIn()
        attach()
        emit(PlaybackEvent.PlayingChanged(true))
        position = 10_000
        emit(PlaybackEvent.Tick)
        emit(PlaybackEvent.QueueEnded)
        assertEquals(listOf("playing dQw4w9WgXcQ", "progress dQw4w9WgXcQ 10", "finished 10"), reports)
    }

    @Test
    fun anotherTrackClosesTheLastOne() = runTest {
        signIn()
        attach()
        emit(PlaybackEvent.PlayingChanged(true))
        position = 30_000
        emit(PlaybackEvent.Tick)
        item = MediaItem.Builder().setMediaId("aaaaaaaaaaa").build()
        position = 0
        emit(PlaybackEvent.TrackChanged(item, previousEnded = true))
        assertEquals(listOf("playing dQw4w9WgXcQ", "progress dQw4w9WgXcQ 30", "changed 30", "playing aaaaaaaaaaa"), reports)
    }

    @Test
    fun signedOutNothingIsSent() = runTest {
        runtime[ACCOUNT_STATE] = AccountState.SignedOut
        attach()
        emit(PlaybackEvent.PlayingChanged(true))
        emit(PlaybackEvent.Tick)
        assertTrue(reports.isEmpty())
    }

    @Test
    fun theSwitchesAreHonoured() = runTest {
        signIn()
        settings[Keys.SEND_PLAYS_TO_ACCOUNT] = false
        attach()
        emit(PlaybackEvent.PlayingChanged(true))
        assertTrue(reports.isEmpty())
        settings[Keys.SEND_PLAYS_TO_ACCOUNT] = true
        settings[Keys.HISTORY_PAUSED] = true
        emit(PlaybackEvent.Tick)
        assertTrue(reports.isEmpty())
    }

    @Test
    fun aFileIsNeverReported() = runTest {
        signIn()
        item = MediaItem.Builder().setMediaId("content://media/external/audio/media/1").build()
        attach()
        emit(PlaybackEvent.PlayingChanged(true))
        emit(PlaybackEvent.Tick)
        assertTrue(reports.isEmpty())
    }

    private companion object {
        val summary = AccountSummary(accountId = "test-account", name = "Test", email = "test@example.test", avatar = null)
        val profile = YouTubeProfile(profileId = "test-profile", name = "Test")
        val signedIn: AccountState = AccountState.SignedIn(summary, profile, listOf(profile), listOf(summary))
    }
}
