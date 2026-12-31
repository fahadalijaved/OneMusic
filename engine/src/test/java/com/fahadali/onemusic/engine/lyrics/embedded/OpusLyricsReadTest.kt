package com.fahadali.onemusic.engine.lyrics.embedded

import com.fahadali.onemusic.engine.lyrics.embedded.TagBytes.OPUS_HEAD
import com.fahadali.onemusic.engine.lyrics.embedded.TagBytes.ogg
import com.fahadali.onemusic.engine.lyrics.embedded.TagBytes.opus
import com.fahadali.onemusic.engine.lyrics.embedded.TagBytes.vorbisComments
import com.fahadali.onemusic.engine.lyrics.parse.WORD_LYRICS_FIELD
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Lyrics in an Ogg Opus file's `OpusTags` packet: what a downloaded Opus song carries. Placeholder words. */
class OpusLyricsReadTest {

    private val lrc = "[00:01.00]first line\n[00:05.00]second line"
    private val enhanced = "[00:01.00]<00:01.00>two <00:01.40>words"

    @Test
    fun `an opus file's lyrics comment is read`() {
        assertEquals(lrc, EmbeddedLyrics.fromBytes(opus("TITLE=t", "LYRICS=$lrc")))
    }

    @Test
    fun `the word-timed comment wins over the plain one`() {
        assertEquals(enhanced, EmbeddedLyrics.fromBytes(opus("LYRICS=$lrc", "$WORD_LYRICS_FIELD=$enhanced")))
    }

    @Test
    fun `a comment packet spread over several pages is put back together`() {
        val long = (1..400).joinToString("\n") { "[00:${(it % 60).toString().padStart(2, '0')}.00]a made-up line number $it" }
        assertEquals(long, EmbeddedLyrics.fromBytes(opus("LYRICS=$long", pageBytes = 255 * 8)))
    }

    @Test
    fun `a packet ending exactly on a page's last lace still ends`() {
        val tags = "OpusTags".toByteArray() + vorbisComments("LYRICS=x")
        val padding = "P".repeat(255 * 2 - tags.size - 4 - "PAD=".length) // the packet fills two pages exactly
        assertEquals("x", EmbeddedLyrics.fromBytes(opus("LYRICS=x", "PAD=$padding", pageBytes = 255 * 2)))
    }

    @Test
    fun `an opus file's isrc is read`() {
        assertEquals("ZZOM71029604", EmbeddedLyrics.isrcFromBytes(opus("ISRC=ZZOM71029604")))
    }

    @Test
    fun `an opus file with no lyrics, and a file cut short, read as nothing`() {
        assertNull(EmbeddedLyrics.fromBytes(opus("TITLE=t")))
        val whole = opus("LYRICS=$lrc")
        assertNull(EmbeddedLyrics.fromBytes(whole.copyOf(60)))
        assertNull(EmbeddedLyrics.fromBytes(whole.copyOf(whole.size - 60)))
    }

    @Test
    fun `an ogg vorbis file's comment packet is read the same way`() {
        val head = byteArrayOf(1) + "vorbis".toByteArray() + ByteArray(23)
        val comments = byteArrayOf(3) + "vorbis".toByteArray() + vorbisComments("LYRICS=$lrc") + byteArrayOf(1)
        assertEquals(lrc, EmbeddedLyrics.fromBytes(ogg(head, comments)))
    }

    @Test
    fun `the head page alone is not mistaken for tags`() {
        assertNull(EmbeddedLyrics.fromBytes(ogg(OPUS_HEAD, ByteArray(0))))
    }
}
