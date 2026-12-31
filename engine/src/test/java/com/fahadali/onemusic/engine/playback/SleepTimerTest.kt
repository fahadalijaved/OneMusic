package com.fahadali.onemusic.engine.playback

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertSame
import org.junit.Test
import java.lang.reflect.Proxy

class SleepTimerTest {

    private var now = 1_000_000L
    private val timer = SleepTimer { now }

    @Test
    fun aTimedStopCountsDownOnTheInjectedClock() {
        timer.start(15)
        assertEquals(15, timer.minutes.value)
        assertEquals(1_000_000L + 15 * 60_000L, timer.deadline.value)
        assertEquals(15 * 60_000L, timer.remainingMs())
        now += 60_000L
        assertEquals(14 * 60_000L, timer.remainingMs())
        now += 60 * 60_000L
        assertEquals("never below zero", 0L, timer.remainingMs())
        assertTrue(timer.isRunning)
    }

    @Test
    fun afterTrackAndATimedStopReplaceEachOther() {
        timer.start(30)
        timer.startAfterTrack()
        assertTrue(timer.afterTrack.value)
        assertNull(timer.deadline.value)
        assertNull(timer.minutes.value)
        assertNull(timer.remainingMs())
        timer.start(45)
        assertFalse(timer.afterTrack.value)
        assertEquals(45, timer.minutes.value)
    }

    @Test
    fun afterTheQueueReplacesTheOthersAndIsReplacedByThem() {
        timer.start(30)
        timer.startAfterQueue()
        assertTrue(timer.afterQueue.value && timer.isRunning)
        assertNull(timer.deadline.value)
        timer.startAfterTrack(2)
        assertFalse(timer.afterQueue.value)
        timer.startAfterQueue()
        assertNull(timer.tracksLeft.value)
        timer.start(15)
        assertFalse(timer.afterQueue.value)
        timer.extend(SleepTimer.EXTEND_MINUTES)
        assertEquals("what was chosen stays ticked", 15, timer.minutes.value)
        assertEquals(20 * 60_000L, timer.remainingMs())
        timer.startAfterQueue()
        timer.cancel()
        assertFalse(timer.isRunning)
    }

    @Test
    fun cancelDisarmsEverything() {
        timer.start(60)
        timer.cancel()
        assertFalse(timer.isRunning)
        assertNull(timer.deadline.value)
        timer.startAfterTrack()
        timer.cancel()
        assertFalse(timer.isRunning)
    }

    @Test
    fun presetsAreTheOnesThePickerOffers() {
        assertEquals(listOf(15, 30, 45, 60), SleepTimer.PRESETS)
    }

    @Test
    fun customSliderSpansOneStepToTwelveHours() {
        assertEquals(SleepTimer.STEP_MINUTES, SleepTimer.minutesAt(0f))
        assertEquals(SleepTimer.MAX_MINUTES, SleepTimer.minutesAt(1f))
        // Dragged past either end, it stays inside the range.
        assertEquals(SleepTimer.STEP_MINUTES, SleepTimer.minutesAt(-0.5f))
        assertEquals(SleepTimer.MAX_MINUTES, SleepTimer.minutesAt(1.5f))
    }

    @Test
    fun customSliderLandsOnWholeSteps() {
        for (i in 0..100) {
            assertEquals(0, SleepTimer.minutesAt(i / 100f) % SleepTimer.STEP_MINUTES)
        }
    }

    @Test
    fun fractionOfIsTheInverseOfMinutesAt() {
        for (minutes in SleepTimer.STEP_MINUTES..SleepTimer.MAX_MINUTES step SleepTimer.STEP_MINUTES) {
            assertEquals(minutes, SleepTimer.minutesAt(SleepTimer.fractionOf(minutes)))
        }
    }

    @Test
    fun calculateFadeVolumeKeepsFullVolumeWhenDisabledOrOutsideWindow() {
        assertEquals(1.0f, SleepTimer.calculateFadeVolume(45_000L, fadeOutEnabled = true), 0.001f)
        assertEquals(1.0f, SleepTimer.calculateFadeVolume(30_000L, fadeOutEnabled = true), 0.001f)
        assertEquals(1.0f, SleepTimer.calculateFadeVolume(15_000L, fadeOutEnabled = false), 0.001f)
    }

    @Test
    fun calculateFadeVolumeFadesLinearlyDuringLastThirtySeconds() {
        assertEquals(0.5f, SleepTimer.calculateFadeVolume(15_000L, fadeOutEnabled = true), 0.001f)
        assertEquals(0.25f, SleepTimer.calculateFadeVolume(7_500L, fadeOutEnabled = true), 0.001f)
        assertEquals(0.0f, SleepTimer.calculateFadeVolume(0L, fadeOutEnabled = true), 0.001f)
        assertEquals(0.0f, SleepTimer.calculateFadeVolume(-100L, fadeOutEnabled = true), 0.001f)
    }

    private fun fakePlayer(): Player = Proxy.newProxyInstance(
        Player::class.java.classLoader,
        arrayOf(Player::class.java),
    ) { _, _, _ -> null } as Player

    @Test
    fun `sleep pause uses the session wrapper when one exists`() {
        val session = fakePlayer()
        val local = fakePlayer()
        assertSame(session, sleepPauseTarget(session, local))
    }

    @Test
    fun `sleep pause falls back to the local player without a session`() {
        val local = fakePlayer()
        assertSame(local, sleepPauseTarget(null, local))
    }

    @Test
    fun `sleep pause tolerates a torn-down service`() {
        assertEquals(null, sleepPauseTarget(null, null))
    }
}
