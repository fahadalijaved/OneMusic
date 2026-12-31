package com.fahadali.onemusic.engine.playback.stream

import com.fahadali.onemusic.engine.runtime.NETWORK_STATE
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.MemoryPrefs
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StreamSettingsTest {

    @Test
    fun eachLevelHasItsCeiling() {
        assertEquals(64, StreamQuality.maxKbps(StreamQuality.LOW))
        assertEquals(130, StreamQuality.maxKbps(StreamQuality.NORMAL))
        assertEquals(Int.MAX_VALUE, StreamQuality.maxKbps(StreamQuality.HIGH))
        assertEquals("an unknown level is the best", Int.MAX_VALUE, StreamQuality.maxKbps("ultra"))
    }

    @Test
    fun theConnectionPicksTheSetting() {
        assertEquals(Int.MAX_VALUE, StreamSettings.maxKbpsFor(StreamQuality.HIGH, StreamQuality.LOW, NetworkState.UNMETERED))
        assertEquals(64, StreamSettings.maxKbpsFor(StreamQuality.HIGH, StreamQuality.LOW, NetworkState.METERED))
        assertEquals("offline, the lower of the two", 130, StreamSettings.maxKbpsFor(StreamQuality.NORMAL, StreamQuality.HIGH, NetworkState.OFFLINE))
    }

    @Test
    fun theCeilingFollowsTheSettingsAndTheConnection() = runTest {
        val settings = SettingsStore(MemoryPrefs())
        val runtime = RuntimeState()
        val stream = StreamSettings(settings, runtime, backgroundScope)
        assertEquals("High on both by default", Int.MAX_VALUE, stream.currentMaxKbps())

        settings[Keys.STREAM_QUALITY_MOBILE] = StreamQuality.LOW
        runtime[NETWORK_STATE] = NetworkState.METERED
        runCurrent()
        assertEquals(64, stream.currentMaxKbps())
        assertEquals(64, stream.maxKbps.value)

        runtime[NETWORK_STATE] = NetworkState.UNMETERED
        runCurrent()
        assertEquals(Int.MAX_VALUE, stream.maxKbps.value)
    }

    @Test
    fun premiumFollowsItsSetting() = runTest {
        val settings = SettingsStore(MemoryPrefs())
        val stream = StreamSettings(settings, RuntimeState(), backgroundScope)
        assertFalse(stream.currentPremium())
        settings[Keys.PREMIUM_AUDIO] = true
        runCurrent()
        assertTrue(stream.currentPremium())
        assertTrue(stream.premium.value)
    }
}
