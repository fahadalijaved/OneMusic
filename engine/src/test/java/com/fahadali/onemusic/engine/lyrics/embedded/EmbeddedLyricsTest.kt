package com.fahadali.onemusic.engine.lyrics.embedded

import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricWord
import com.fahadali.onemusic.engine.lyrics.embedded.TagBytes.cover
import com.fahadali.onemusic.engine.lyrics.embedded.TagBytes.flac
import com.fahadali.onemusic.engine.lyrics.embedded.TagBytes.freeform
import com.fahadali.onemusic.engine.lyrics.embedded.TagBytes.id3
import com.fahadali.onemusic.engine.lyrics.embedded.TagBytes.lyr
import com.fahadali.onemusic.engine.lyrics.embedded.TagBytes.matroska
import com.fahadali.onemusic.engine.lyrics.embedded.TagBytes.mp4
import com.fahadali.onemusic.engine.lyrics.embedded.TagBytes.simpleTag
import com.fahadali.onemusic.engine.lyrics.parse.Lrc
import com.fahadali.onemusic.engine.lyrics.parse.WORD_LYRICS_FIELD
import com.fahadali.onemusic.engine.lyrics.parse.toEnhancedLrc
import com.fahadali.onemusic.engine.lyrics.parse.toLrc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

/**
 * Lyrics read out of a song's own tags, in every container OneMusic plays from the phone or downloads. The containers are built by
 * hand here; the taggers that write lyrics into downloads get their round trips when they learn to. Placeholder words throughout.
 */
class EmbeddedLyricsTest {

    private val lrc = "[00:01.00]first line\n[00:05.00]second line"

    private val wordTimed = listOf(
        LyricLine(
            timeMs = 1_000L,
            text = "two words",
            words = listOf(LyricWord(1_000L, 1_400L, "two"), LyricWord(1_400L, 2_000L, "words")),
        ),
    )

    // ---- MP3 ----

    @Test
    fun `an mp3's USLT lyrics are read, in every ID3 version and encoding`() {
        assertEquals(lrc, EmbeddedLyrics.fromBytes(id3(major = 3, encoding = 0, lyrics = lrc)))
        assertEquals(lrc, EmbeddedLyrics.fromBytes(id3(major = 4, encoding = 3, lyrics = lrc, description = "desc")))
        assertEquals("слова песни", EmbeddedLyrics.fromBytes(id3(major = 3, encoding = 1, lyrics = "слова песни")))
    }

    @Test
    fun `an mp3 without lyrics has none`() {
        val empty = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0, 0, 0, 0, 16) + ByteArray(16)
        assertNull(EmbeddedLyrics.fromBytes(empty))
    }

    @Test
    fun `an mp3's isrc is read beside its lyrics`() {
        assertEquals("ZZOM71029604", EmbeddedLyrics.isrcFromBytes(id3(major = 3, encoding = 0, lyrics = lrc, isrc = "ZZ-OM7-10-29604")))
        assertNull(EmbeddedLyrics.isrcFromBytes(id3(major = 3, encoding = 0, lyrics = lrc, isrc = "not a code")))
    }

    // ---- Lines ----

    @Test
    fun `lyrics with no timestamps show as plain lines`() {
        assertEquals(
            listOf(LyricLine(0L, "first line"), LyricLine(0L, "second line")),
            EmbeddedLyrics.linesOf("first line\n\nsecond line\n"),
        )
        assertEquals(2, EmbeddedLyrics.linesOf(lrc)!!.count { !it.isGap })
        assertNull(EmbeddedLyrics.linesOf("  \n"))
    }

    @Test
    fun `an lrc header over plain words is not sung`() {
        assertEquals(listOf(LyricLine(0L, "first line")), EmbeddedLyrics.linesOf("[ar:Artist]\n[ti:Title]\nfirst line"))
        assertNull(EmbeddedLyrics.linesOf("[ar:Artist]\n[length:03:20]"))
    }

    @Test
    fun `only timed lyrics count as synced`() {
        assertTrue(EmbeddedLyrics.isSynced(EmbeddedLyrics.linesOf(lrc)!!))
        assertFalse(EmbeddedLyrics.isSynced(EmbeddedLyrics.linesOf("first line\nsecond line")!!))
    }

    // ---- MP4 ----

    @Test
    fun `an m4a's lyrics atom is read`() {
        assertEquals(lrc, EmbeddedLyrics.fromBytes(mp4(lyr(lrc))))
    }

    @Test
    fun `an m4a whose moov comes after the audio is read too`() {
        assertEquals(lrc, EmbeddedLyrics.fromBytes(mp4(lyr(lrc), moovLast = true)))
    }

    /** A cover is a `data` box too, in the same `ilst`: reading the first one that turns up would hand a JPEG back as a string. */
    @Test
    fun `a cover ahead of the lyrics is not mistaken for them`() {
        assertEquals(lrc, EmbeddedLyrics.fromBytes(mp4(cover(ByteArray(64) { 0x7F }), lyr(lrc))))
    }

    @Test
    fun `an m4a's word-timed field wins over the plain one`() {
        val bytes = mp4(lyr(wordTimed.toLrc()), freeform(WORD_LYRICS_FIELD, wordTimed.toEnhancedLrc()))
        val read = Lrc.parse(EmbeddedLyrics.fromBytes(bytes)!!).filterNot { it.isGap }
        assertEquals(listOf("two", "words"), read.single().words.map { it.text })
    }

    @Test
    fun `an m4a with no lyrics reads back as nothing`() {
        assertNull(EmbeddedLyrics.fromBytes(mp4(cover(ByteArray(16)))))
    }

    // ---- FLAC ----

    @Test
    fun `a flac's lyrics comment is read, whatever its case`() {
        assertEquals(lrc, EmbeddedLyrics.fromBytes(flac("TITLE=t", "lyrics=$lrc")))
        assertEquals("first line", EmbeddedLyrics.fromBytes(flac("UNSYNCEDLYRICS=first line")))
    }

    @Test
    fun `a flac's word-timed field and isrc are read`() {
        val bytes = flac("LYRICS=${wordTimed.toLrc()}", "$WORD_LYRICS_FIELD=${wordTimed.toEnhancedLrc()}", "ISRC=zzom71029604")
        assertEquals(wordTimed.toEnhancedLrc(), EmbeddedLyrics.fromBytes(bytes))
        assertEquals("ZZOM71029604", EmbeddedLyrics.isrcFromBytes(bytes))
    }

    @Test
    fun `a flac with no lyrics reads back as nothing`() {
        assertNull(EmbeddedLyrics.fromBytes(flac("TITLE=t", "ARTIST=a")))
    }

    // ---- Matroska ----

    @Test
    fun `a webm's lyrics tag is read`() {
        assertEquals(lrc, EmbeddedLyrics.fromBytes(matroska(simpleTag("TITLE", "t"), simpleTag("LYRICS", lrc))))
    }

    @Test
    fun `a webm's word-timed tag wins over the plain one`() {
        val bytes = matroska(simpleTag("LYRICS", wordTimed.toLrc()), simpleTag(WORD_LYRICS_FIELD, wordTimed.toEnhancedLrc()))
        assertEquals(wordTimed.toEnhancedLrc(), EmbeddedLyrics.fromBytes(bytes))
    }

    // ---- Anything else ----

    @Test
    fun `something that is none of the containers is not guessed at`() {
        assertNull(EmbeddedLyrics.fromBytes(ByteArray(512) { it.toByte() }))
        assertNull(EmbeddedLyrics.fromBytes(ByteArray(0)))
    }

    @Test
    fun `a truncated or lying tag reads as nothing rather than throwing`() {
        val whole = flac("LYRICS=$lrc")
        for (cut in listOf(4, 10, 42, whole.size - 5)) assertNull(EmbeddedLyrics.fromBytes(whole.copyOf(cut)))
        val lying = id3(major = 3, encoding = 0, lyrics = lrc).also { it[9] = 0x7F; it[8] = 0x7F }
        EmbeddedLyrics.fromBytes(lying)
    }

    // ---- Through the port ----

    @Test
    fun `read opens the file through the port and draws its lyrics`() {
        val files = mapOf("content://songs/1" to flac("LYRICS=$lrc", "ISRC=ZZOM71029604"))
        val found = EmbeddedLyrics { uri -> files[uri]?.let(::ByteArrayInputStream) }.read("content://songs/1")!!
        assertEquals(listOf("first line", "second line"), found.lines!!.filterNot { it.isGap }.map { it.text })
        assertEquals("ZZOM71029604", found.isrc)
    }

    @Test
    fun `a file that cannot be opened is no answer`() {
        assertNull(EmbeddedLyrics { null }.read("content://songs/gone"))
        assertNull(EmbeddedLyrics { throw IOException("gone") }.read("content://songs/gone"))
    }

    @Test
    fun `a file with no lyrics still hands back its isrc`() {
        val found = EmbeddedLyrics { ByteArrayInputStream(flac("ISRC=ZZOM71029604")) }.read("file:///song.flac")!!
        assertNull(found.lines)
        assertEquals("ZZOM71029604", found.isrc)
    }
}
