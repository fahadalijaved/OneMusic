package com.fahadali.onemusic.engine.library

import com.fahadali.onemusic.engine.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextMatchTest {

    private val names = listOf("Nepali Rock", "Road Trip", "rock classics", "Beyoncé mix")
    private fun find(query: String) = TextMatch.filter(names, query) { it }

    @Test
    fun aBlankQueryKeepsEverything() = assertEquals(names, find("  "))

    @Test
    fun everyWordInAnyOrderAndCase() {
        assertEquals(listOf("Nepali Rock", "rock classics"), find("ROCK"))
        assertEquals(listOf("Nepali Rock"), find("rock nep"))
        assertEquals(emptyList<String>(), find("jazz"))
    }

    @Test
    fun accentsDoNotMatter() {
        assertEquals(listOf("Beyoncé mix"), find("beyonce"))
        assertEquals(listOf("Beyoncé mix"), find("BEYONCÉ"))
        // Full-width letters fold too (NFKD).
        assertTrue(TextMatch.matches("ＡＢＣ Song", "abc"))
    }

    @Test
    fun aSongIsFoundByItsTitleArtistAndAlbumTogether() {
        val song = Song(videoId = "1", title = "Bohemian Rhapsody", artist = "Queen", thumbnailUrl = null, albumName = "A Night at the Opera")
        val text = TextMatch.searchText(song)
        assertTrue(TextMatch.matches(text, "queen bohemian"))
        assertTrue(TextMatch.matches(text, "opera"))
        assertFalse(TextMatch.matches(text, "queen jazz"))
    }
}
