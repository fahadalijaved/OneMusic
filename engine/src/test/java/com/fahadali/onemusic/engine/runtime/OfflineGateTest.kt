package com.fahadali.onemusic.engine.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What the app treats as offline: no network, a captive portal (a hotel Wi-Fi's sign-in page), or Offline mode. A network Android
 * has not validated yet stays online: validation lags a fresh connection by seconds, and some working networks never pass it.
 */
class OfflineGateTest {

    private val runtime = RuntimeState()
    private val gate = OfflineGate(runtime)

    @Test
    fun `no network is offline`() {
        gate.onNetwork(RawNetwork(NetworkState.OFFLINE, captive = false, validated = false))
        assertEquals(NetworkState.OFFLINE, runtime[NETWORK_STATE])
        assertEquals(OfflineReason.NO_NETWORK, runtime[OFFLINE_REASON])
    }

    @Test
    fun `a captive portal is offline, with no internet as the reason`() {
        gate.onNetwork(RawNetwork(NetworkState.UNMETERED, captive = true, validated = false))
        assertEquals(NetworkState.OFFLINE, runtime[NETWORK_STATE])
        assertEquals(OfflineReason.NO_INTERNET, runtime[OFFLINE_REASON])
    }

    @Test
    fun `a network not validated yet stays online`() {
        gate.onNetwork(RawNetwork(NetworkState.METERED, captive = false, validated = false))
        assertEquals(NetworkState.METERED, runtime[NETWORK_STATE])
        assertEquals(OfflineReason.NONE, runtime[OFFLINE_REASON])
    }

    @Test
    fun `offline mode is offline whatever the network, and lifting it restores the network`() {
        gate.onNetwork(RawNetwork(NetworkState.UNMETERED))
        gate.onOfflineMode(true)
        assertEquals(NetworkState.OFFLINE, runtime[NETWORK_STATE])
        assertEquals(OfflineReason.OFFLINE_MODE, runtime[OFFLINE_REASON])

        gate.onNetwork(RawNetwork(NetworkState.METERED))
        assertEquals(OfflineReason.OFFLINE_MODE, runtime[OFFLINE_REASON])

        gate.onOfflineMode(false)
        assertEquals(NetworkState.METERED, runtime[NETWORK_STATE])
        assertEquals(OfflineReason.NONE, runtime[OFFLINE_REASON])
    }

    @Test
    fun `the raw network is kept for the screens that explain why`() {
        val raw = RawNetwork(NetworkState.UNMETERED, captive = true, validated = false)
        gate.onNetwork(raw)
        assertEquals(raw, runtime[RAW_NETWORK])
    }

    @Test
    fun `news that changes nothing writes nothing`() {
        runtime[NETWORK_STATE] = NetworkState.OFFLINE
        gate.onOfflineMode(false)
        assertEquals("Offline mode was already off", NetworkState.OFFLINE, runtime[NETWORK_STATE])
        gate.onNetwork(RawNetwork(NetworkState.METERED))
        assertEquals(NetworkState.METERED, runtime[NETWORK_STATE])
        runtime[NETWORK_STATE] = NetworkState.OFFLINE
        gate.onNetwork(RawNetwork(NetworkState.METERED))
        assertEquals("the same network again", NetworkState.OFFLINE, runtime[NETWORK_STATE])
    }
}
