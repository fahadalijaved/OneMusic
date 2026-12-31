package com.fahadali.onemusic.engine.playback

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a play button counts as a device's own, and how One UI counts the repeat modes. */
class BluetoothStartTest {

    @Test
    fun aDeviceIsConnectingForAFewSecondsOnly() {
        var now = 1_000L
        val start = BluetoothStart { now }
        start.onStarted()
        assertFalse("nothing connected", start.connecting())
        now += 1_000
        start.onBluetooth()
        assertFalse("its press may be what started the service", start.connecting())
        now += 60_000
        start.onBluetooth()
        now += 5_000
        assertTrue(start.connecting())
        now += BluetoothStart.CONNECTING_MS
        assertFalse("a person's press by now", start.connecting())
    }

    @Test
    fun repeatGoesBothWays() {
        for (mode in listOf(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ONE, Player.REPEAT_MODE_ALL)) assertEquals(mode, CarModes.modeOf(CarModes.repeatOf(mode)))
        assertNull("a group of songs, which there is none of here", CarModes.modeOf(3))
    }
}
