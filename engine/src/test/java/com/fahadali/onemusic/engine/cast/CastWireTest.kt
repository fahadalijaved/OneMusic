package com.fahadali.onemusic.engine.cast

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class CastWireTest {

    private val ping = CastMessage("sender-0", "receiver-0", "urn:x-cast:com.google.cast.tp.heartbeat", """{"type":"PING"}""")

    private fun hex(text: String) = text.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun `a message byte for byte`() {
        val expected = hex("08 00 12 08") + "sender-0".toByteArray() + hex("1A 0A") + "receiver-0".toByteArray() +
            hex("22 27") + ping.subject.toByteArray() + hex("28 00 32 0F") + ping.text.toByteArray()
        assertArrayEquals(expected, CastWire.encode(ping))
        val out = ByteArrayOutputStream()
        CastWire.write(out, ping)
        assertArrayEquals(hex("00 00 00") + expected.size.toByte() + expected, out.toByteArray())
    }

    @Test
    fun `what is written can be read, one after the other`() {
        val long = ping.copy(text = "ü".repeat(20_000))
        val out = ByteArrayOutputStream()
        CastWire.write(out, long)
        CastWire.write(out, ping)
        val input = java.io.DataInputStream(ByteArrayInputStream(out.toByteArray()))
        assertEquals(long, CastWire.read(input))
        assertEquals(ping, CastWire.read(input))
        assertNull(CastWire.read(input))
    }

    @Test
    fun `unknown fields are passed over, and messages in bytes`() {
        // Field 8 (a number), field 9 (text), field 10 (four bytes), field 11 (eight bytes).
        val more = CastWire.encode(ping) + hex("40 96 01 4A 02 41 42 55 01 02 03 04 59 01 02 03 04 05 06 07 08")
        assertEquals(ping, CastWire.decode(more))
        assertNull(CastWire.decode(hex("08 00 12 01 61 1A 01 62 22 01 63 28 01 3A 02 00 01")))
    }

    @Test
    fun `nonsense is refused`() {
        assertThrows(IOException::class.java) { CastWire.decode(hex("12 7F 61")) }
        assertThrows(IOException::class.java) { CastWire.decode(hex("12")) }
        assertThrows(IOException::class.java) { CastWire.decode(hex("0B")) }
        assertThrows(IOException::class.java) { CastWire.read(ByteArrayInputStream(hex("7F FF FF FF 00"))) }
    }
}
