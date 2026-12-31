package com.fahadali.onemusic.engine.playback

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.SpokenRequest.Focus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpokenRequestTest {

    private fun song(id: String, title: String, artist: String, album: String? = null) =
        Song(videoId = id, title = title, artist = artist, thumbnailUrl = null, albumName = album)

    private val library = listOf(
        song("1", "Halo", "Beyoncé", "I Am"),
        song("2", "Hello", "Adele", "25"),
        song("3", "Hello Again", "The Cars", "Heartbeat City"),
        song("4", "River", "Adele", "25"),
        song("5", "Adele", "Someone Else", "Names"),
    )

    private fun ids(request: SpokenRequest) = SpokenSongs.find(request, library).map { it.videoId }

    @Test
    fun `a title said in full plays that song only`() {
        assertEquals(listOf("2"), ids(SpokenRequest("hello")))
        assertEquals(listOf("2"), ids(SpokenRequest("hello by adele", Focus.SONG, title = "Hello", artist = "Adele")))
    }

    @Test
    fun `accents and case are set aside`() {
        assertEquals(listOf("1"), ids(SpokenRequest("beyonce", Focus.ARTIST, artist = "BEYONCE")))
    }

    @Test
    fun `an artist asked for as one plays all their songs, not a song of that name`() {
        assertEquals(listOf("2", "4"), ids(SpokenRequest("adele", Focus.ARTIST, artist = "Adele")))
        assertEquals(listOf("5"), ids(SpokenRequest("adele")))
    }

    @Test
    fun `an album plays whole`() {
        assertEquals(setOf("2", "4"), ids(SpokenRequest("25", Focus.ALBUM, album = "25")).toSet())
    }

    @Test
    fun `loose words fall back to any song holding them all`() {
        assertEquals(listOf("3"), ids(SpokenRequest("cars hello")))
        assertEquals(emptyList<String>(), ids(SpokenRequest("nothing like this")))
    }

    @Test
    fun `a name is not found inside another word`() {
        val songs = listOf(song("9", "Fantasia", "Orchestra"), song("10", "Sialala", "Band"))
        assertEquals(emptyList<Song>(), SpokenSongs.find(SpokenRequest("sia", Focus.ARTIST, artist = "Sia"), songs))
        assertEquals(listOf("10"), SpokenSongs.find(SpokenRequest("sia"), songs).map { it.videoId })
        assertNull(SpokenSongs.nameFor("sia", listOf("Fantasia")))
    }

    @Test
    fun `play some music asks for nothing in particular`() {
        assertTrue(SpokenRequest("").anything)
        assertFalse(SpokenRequest("", artist = "Adele").anything)
        assertEquals(emptyList<String>(), ids(SpokenRequest(" ")))
    }

    @Test
    fun `the focus is read from its content type`() {
        assertEquals(Focus.ARTIST, SpokenRequest.focusOf("vnd.android.cursor.item/artist"))
        assertEquals(Focus.SONG, SpokenRequest.focusOf("vnd.android.cursor.item/audio"))
        assertEquals(Focus.PLAYLIST, SpokenRequest.focusOf("vnd.android.cursor.item/playlist"))
        assertEquals(Focus.ANY, SpokenRequest.focusOf("vnd.android.cursor.item/*"))
        assertEquals(Focus.ANY, SpokenRequest.focusOf(null))
    }

    @Test
    fun `online, the names given are searched for before the words said`() {
        assertEquals("Hello Adele", SpokenRequest("play hello by adele", Focus.SONG, title = "Hello", artist = "Adele").searchText)
        assertEquals("some words", SpokenRequest(" some words ").searchText)
        assertTrue(SpokenRequest("hello").wantsOneSong)
        assertFalse(SpokenRequest("adele", Focus.ARTIST).wantsOneSong)
    }

    @Test
    fun `a playlist is found by its whole name first, then the shortest that holds the words`() {
        val names = listOf("Gym mix long", "Gym mix", "Road trip")
        assertEquals(1, SpokenSongs.nameFor("gym mix", names))
        assertEquals(1, SpokenSongs.nameFor("gym", names))
        assertEquals(2, SpokenSongs.nameFor("Trip", names))
        assertNull(SpokenSongs.nameFor("sleep", names))
        assertNull(SpokenSongs.nameFor(" ", names))
    }
}
