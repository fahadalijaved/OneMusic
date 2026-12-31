package com.fahadali.onemusic.engine.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CastFormatsTest {

    private fun head(vararg parts: Any): ByteArray =
        parts.fold(ByteArray(0)) { all, part -> all + if (part is String) part.toByteArray() else byteArrayOf((part as Int).toByte()) }.copyOf(12)

    private val webm = head(0x1A, 0x45, 0xDF, 0xA3)
    private val mp4 = head(0, 0, 0, 0x20, "ftypM4A ")

    @Test
    fun `what TVs play`() {
        assertEquals("audio/webm", CastFormats.typeOf(webm))
        assertEquals("audio/mp4", CastFormats.typeOf(mp4))
        assertEquals("audio/mp4", CastFormats.typeOf(mp4, "audio/mp4a-latm", 44_100))
        assertEquals("audio/flac", CastFormats.typeOf(head("fLaC"), "audio/flac", 96_000))
        assertEquals("audio/ogg", CastFormats.typeOf(head("OggS")))
        assertEquals("audio/wav", CastFormats.typeOf(head("RIFF", 1, 2, 3, 4, "WAVE"), "audio/raw", 44_100))
        assertEquals("audio/mpeg", CastFormats.typeOf(head("ID3", 3)))
        assertEquals("audio/flac", CastFormats.typeOf(head("ID3", 3), "audio/flac"))
        assertEquals("audio/mpeg", CastFormats.typeOf(head(0xFF, 0xFB, 0x90)))
        assertEquals("audio/aac", CastFormats.typeOf(head(0xFF, 0xF1, 0x50)))
    }

    @Test
    fun `what they do not`() {
        assertNull("Apple Lossless", CastFormats.typeOf(mp4, "audio/alac", 44_100))
        assertNull("Dolby", CastFormats.typeOf(mp4, "audio/eac3", 48_000))
        assertNull("too fine", CastFormats.typeOf(head("fLaC"), "audio/flac", 192_000))
        assertNull("DTS in a WAV file", CastFormats.typeOf(head("RIFF", 1, 2, 3, 4, "WAVE"), "audio/vnd.dts", 44_100))
        assertNull("DSD", CastFormats.typeOf(head("DSD ")))
        assertNull("AIFF", CastFormats.typeOf(head("FORM", 0, 0, 0, 0, "AIFF")))
        assertNull("next to nothing", CastFormats.typeOf(ByteArray(3)))
    }
}
