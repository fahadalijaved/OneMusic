package com.fahadali.onemusic.engine.sound

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Android's numbers for a Bluetooth codec, read back. */
class BluetoothCodecTest {

    @Test
    fun ldacSaysItsRateAndDepth() {
        assertEquals(BluetoothCodec("LDAC", 96_000, 24, 990), BluetoothCodec.of(4, "LDAC", rateBit = 1 shl 3, depthBit = 1 shl 1, specific = 1000))
        assertEquals("it follows the signal", 0, BluetoothCodec.of(4, null, 1 shl 3, 1 shl 1, 1003)?.ldacKbps)
    }

    @Test
    fun aCodecOfAMakersOwnKeepsItsNameAndNothingIsMadeUp() {
        assertEquals(BluetoothCodec("SSC", 48_000, 24), BluetoothCodec.of(12, "SSC", 1 shl 1, 1 shl 1, 0))
        assertEquals(BluetoothCodec("AAC", null, null), BluetoothCodec.of(1, null, 0, 0, 1000))
        assertNull(BluetoothCodec.of(99, null, 1, 1, 0))
        assertNull(BluetoothCodec.of(1_000_000, "INVALID CODEC", 1, 1, 0))
    }
}
