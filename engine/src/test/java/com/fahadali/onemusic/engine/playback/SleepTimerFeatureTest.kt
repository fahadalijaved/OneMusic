package com.fahadali.onemusic.engine.playback

import android.content.Context
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.MemoryPrefs
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SleepTimerFeatureTest {

    private val log = mutableListOf<String>()
    private val volumes = mutableListOf<Float>()
    private val deck: ExoPlayer = RecordingPlayers.exoPlayer(
        log,
        "deck",
        mapOf("setVolume" to { args: Array<Any?> -> volumes += args[0] as Float; null }),
    )
    private val session: Player = RecordingPlayers.player(log, "session")
    private val settings = SettingsStore(MemoryPrefs())

    private class Host(
        override val scope: CoroutineScope,
        override val settings: SettingsStore,
        override val player: ExoPlayer,
        override val sessionPlayer: Player,
        override val events: SharedFlow<PlaybackEvent>,
    ) : ServiceHost {
        override val context: Context get() = error("not used")
        override val runtime = RuntimeState()
    }

    /** How long the phone has slept: its clock went on, the waits in the app did not. */
    private var slept = 0L

    private fun TestScope.attach(events: MutableSharedFlow<PlaybackEvent> = MutableSharedFlow()): Pair<SleepTimer, SleepTimerFeature> {
        val timer = SleepTimer { testScheduler.currentTime + slept }
        val feature = SleepTimerFeature(timer) { testScheduler.currentTime + slept }
        feature.onAttach(Host(backgroundScope, settings, deck, session, events))
        runCurrent()
        return timer to feature
    }

    @Test
    fun aTimedStopFadesOutThenPausesAndPutsTheVolumeBack() = runTest {
        settings[Keys.SLEEP_TIMER_FADE_OUT] = true
        val (timer, _) = attach()
        timer.start(15)
        runCurrent()

        advanceTimeBy(15 * 60_000L - SleepTimer.FADE_OUT_DURATION_MS - 1)
        assertTrue("no fade before the last half minute", volumes.isEmpty())
        assertFalse("session.pause()" in log)

        advanceTimeBy(SleepTimer.FADE_OUT_DURATION_MS / 2)
        assertTrue(volumes.isNotEmpty())
        assertTrue("the volume goes down", volumes.last() < 0.6f && volumes.last() > 0.4f)

        advanceTimeBy(SleepTimer.FADE_OUT_DURATION_MS)
        assertTrue(log.toString(), "session.pause()" in log)
        assertEquals("the volume is put back for the next play", 1f, volumes.last())
        assertFalse(timer.isRunning)
    }

    @Test
    fun withoutFadeItPausesAtTheDeadline() = runTest {
        settings[Keys.SLEEP_TIMER_FADE_OUT] = false
        val (timer, _) = attach()
        timer.start(5)
        runCurrent()
        advanceTimeBy(5 * 60_000L - 1)
        assertFalse("session.pause()" in log)
        advanceTimeBy(2)
        assertTrue("session.pause()" in log)
        assertTrue("no fade at all", volumes.isEmpty())
    }

    @Test
    fun cancellingDuringTheFadePutsTheVolumeBackWithoutPausing() = runTest {
        settings[Keys.SLEEP_TIMER_FADE_OUT] = true
        val (timer, _) = attach()
        timer.start(5)
        runCurrent()
        advanceTimeBy(5 * 60_000L - 10_000L)
        assertTrue(volumes.last() < 1f)
        timer.cancel()
        runCurrent()
        assertEquals(1f, volumes.last())
        assertFalse("session.pause()" in log)
    }

    @Test
    fun afterThisSongPausesWhenTheTrackEndsNotOnASkip() = runTest {
        val events = MutableSharedFlow<PlaybackEvent>()
        val (timer, _) = attach(events)
        timer.startAfterTrack()

        events.emit(PlaybackEvent.TrackChanged(null, previousEnded = false))
        runCurrent()
        assertFalse("a skip is not the song ending", "session.pause()" in log)
        assertTrue(timer.afterTrack.value)

        events.emit(PlaybackEvent.TrackChanged(null, previousEnded = true))
        runCurrent()
        assertTrue("session.pause()" in log)
        assertFalse(timer.isRunning)
    }

    @Test
    fun theQueueEndingSpendsTheTimer() = runTest {
        val events = MutableSharedFlow<PlaybackEvent>()
        val (timer, _) = attach(events)
        timer.start(30)
        events.emit(PlaybackEvent.QueueEnded)
        runCurrent()
        assertFalse(timer.isRunning)
    }

    @Test
    fun aTimerThatRanOutWhileThePhoneSleptStopsNothingLater() = runTest {
        for (fades in listOf(false, true)) {
            settings[Keys.SLEEP_TIMER_FADE_OUT] = fades
            val (timer, _) = attach()
            timer.start(15)
            runCurrent()
            slept += 60 * 60_000L
            advanceTimeBy(20 * 60_000L)
            assertFalse("fades $fades: $log", "session.pause()" in log)
            assertFalse(timer.isRunning)
        }
    }
}
