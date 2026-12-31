package com.fahadali.onemusic.engine.playback.cache

import com.fahadali.onemusic.engine.runtime.NetworkState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadAheadPolicyTest {

    @Test
    fun wifiAlwaysReadsAhead() {
        assertTrue(ReadAheadFeature.mayReadAhead(NetworkState.UNMETERED, onMobile = false))
        assertTrue(ReadAheadFeature.mayReadAhead(NetworkState.UNMETERED, onMobile = true))
    }

    @Test
    fun mobileDataFollowsTheSetting() {
        assertTrue(ReadAheadFeature.mayReadAhead(NetworkState.METERED, onMobile = true))
        assertFalse(ReadAheadFeature.mayReadAhead(NetworkState.METERED, onMobile = false))
    }

    @Test
    fun offlineNeverReadsAhead() {
        assertFalse(ReadAheadFeature.mayReadAhead(NetworkState.OFFLINE, onMobile = true))
    }
}
