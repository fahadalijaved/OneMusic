package com.fahadali.onemusic.engine.playback

import com.fahadali.onemusic.engine.lyrics.LyricLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemLyricsTest {

    @Test
    fun `the words go out one line each, without the gaps`() {
        val lines = listOf(LyricLine(0, " First line "), LyricLine(4_000, ""), LyricLine(8_000, "Second line"))
        assertEquals("First line\nSecond line", SystemLyrics.text(lines))
    }

    @Test
    fun `no lines is an empty answer`() {
        assertEquals("", SystemLyrics.text(emptyList()))
    }

    @Test
    fun `a very long song is cut between lines`() {
        val text = SystemLyrics.text(List(5_000) { LyricLine(it * 100L, "line number $it") })
        assertTrue(text.length <= SystemLyrics.MAX_CHARS)
        assertTrue(text.lines().last().startsWith("line number "))
    }

    @Test
    fun `a request is for the track it names, or for the one playing`() {
        assertTrue(SystemLyrics.isFor(null, "abc"))
        assertTrue(SystemLyrics.isFor("", "abc"))
        assertTrue(SystemLyrics.isFor("abc", "abc"))
        assertFalse(SystemLyrics.isFor("other", "abc"))
    }
}
