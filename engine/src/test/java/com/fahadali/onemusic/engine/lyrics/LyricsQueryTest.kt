package com.fahadali.onemusic.engine.lyrics

import org.junit.Assert.assertEquals
import org.junit.Test

/** Turning a YouTube title into the name a lyrics database files the song under. Made-up titles. */
class LyricsQueryTest {

    @Test
    fun `strips the credits a catalogue does not file a track under`() {
        assertEquals("Paper Moons", "Paper Moons (feat. Someone Else)".forLyricsSearch())
        assertEquals("Paper Moons", "Paper Moons (with Someone Else)".forLyricsSearch())
        assertEquals("Paper Moons", "Paper Moons [ft. Someone Else]".forLyricsSearch())
        assertEquals("Paper Moons", "Paper Moons feat. Someone Else".forLyricsSearch())
        assertEquals("Paper Moons", "Paper Moons featuring Someone Else".forLyricsSearch())
    }

    @Test
    fun `strips how an upload was labelled`() {
        assertEquals("Glass Rivers", "Glass Rivers (Official Video)".forLyricsSearch())
        assertEquals("Glass Rivers", "Glass Rivers (Official Music Video)".forLyricsSearch())
        assertEquals("Glass Rivers", "Glass Rivers [Lyrics]".forLyricsSearch())
        assertEquals("Glass Rivers", "Glass Rivers (Visualizer)".forLyricsSearch())
        assertEquals("Glass Rivers", "Glass Rivers (4K)".forLyricsSearch())
    }

    @Test
    fun `leaves alone anything that names a different recording`() {
        for (title in listOf(
            "Paper Moons (Night Remix)",
            "Slow Tide (Acoustic)",
            "Song 9 (Live)",
            "Long Road Home (Remastered 2011)",
            "Midnights Again (Sped Up)",
        )) {
            assertEquals(title, title.forLyricsSearch())
        }
    }

    @Test
    fun `handles both at once and leaves ordinary titles untouched`() {
        assertEquals("Fizzy Lights", "Fizzy Lights (feat. A Guest) [Official Video]".forLyricsSearch())
        assertEquals("quiet hours", "quiet hours".forLyricsSearch())
        // A title that is nothing but packaging keeps what it had; better to ask with a bad name than with none.
        assertEquals("(Official Video)", "(Official Video)".forLyricsSearch())
    }

    @Test
    fun `drops the topic suffix from an auto-generated channel`() {
        assertEquals("The Made Up Band", "The Made Up Band - Topic".artistForLyricsSearch())
        assertEquals("The Made Up Band", "The Made Up Band".artistForLyricsSearch())
    }
}
