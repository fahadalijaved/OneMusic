package com.fahadali.onemusic.engine.playback.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CachedContainerTest {

    private fun bytes(vararg values: Int) = ByteArray(CONTAINER_MAGIC_BYTES).also { out -> values.forEachIndexed { i, v -> out[i] = v.toByte() } }

    private fun ascii(at: Int, text: String) = ByteArray(CONTAINER_MAGIC_BYTES).also { out -> text.forEachIndexed { i, c -> out[at + i] = c.code.toByte() } }

    @Test
    fun webmIsKnownByItsEbmlHeader() {
        assertEquals("webm" to "audio/webm", cachedContainerOf(bytes(0x1A, 0x45, 0xDF, 0xA3, 0x9F)))
    }

    @Test
    fun mp4IsKnownByItsFtypBox() {
        assertEquals("m4a" to "audio/mp4", cachedContainerOf(ascii(4, "ftypdash")))
    }

    @Test
    fun flacIsKnownByItsMarker() {
        assertEquals("flac" to "audio/flac", cachedContainerOf(ascii(0, "fLaC")))
    }

    @Test
    fun anythingElseIsRefusedNotMisnamed() {
        assertNull(cachedContainerOf(ascii(0, "<?xml versi")))
        assertNull(cachedContainerOf(ByteArray(CONTAINER_MAGIC_BYTES)))
        assertNull("too short to tell", cachedContainerOf(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte())))
    }
}
