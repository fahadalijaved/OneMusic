package com.fahadali.onemusic.engine.cast

import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a TV or speaker says of itself on the network, as a device to choose. */
class CastDeviceTest {

    private val address = InetAddress.getLoopbackAddress()
    private val service = "Some-Model-0123456789abcdef"

    @Test
    fun `its own name and number`() {
        val tv = CastDevice.of(service, mapOf("id" to "0123", "fn" to "Living room TV", "md" to "Some Model", "ca" to "465413"), address, 8009)
        assertEquals(CastDevice("0123", "Living room TV", address, 8009, tv = true), tv)
    }

    @Test
    fun `a speaker has no picture, a group of them a port of its own`() {
        val group = CastDevice.of(service, mapOf("id" to "9", "fn" to "Downstairs", "ca" to "198692"), address, 32_187)
        assertFalse(group.tv)
        assertEquals(32_187, group.port)
    }

    @Test
    fun `one that says little`() {
        val device = CastDevice.of(service, mapOf("fn" to ""), address, 8009)
        assertEquals(service, device.id)
        assertEquals("Some", device.name)
        assertTrue(device.tv)
    }
}
