package com.fahadali.onemusic.engine.youtube.innertube

import com.fahadali.onemusic.engine.youtube.Fixtures
import com.fahadali.onemusic.engine.youtube.model.LibraryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What an online album page reads (synthetic_album.json and synthetic_playlist.json): header, rows, save state, blurb. */
class AlbumPageParseTest {

    private val album = Fixtures.json("synthetic_album.json")
    private val playlist = Fixtures.json("synthetic_playlist.json")

    @Test
    fun theHeaderNamesTheAlbumItsArtistAndYear() {
        val header = InnertubeParser.parseBrowseHeader(album)!!
        assertEquals("First Album", header.title)
        assertEquals("Synthetic Artist One • Album • 2024", header.subtitle)
        assertTrue(header.thumbnailUrl!!.contains("w544-h544"))
    }

    @Test
    fun rowsWithoutACreditAreBilledToTheAlbumArtist() {
        val songs = InnertubeParser.collectSongsDeep(album)
        assertEquals(listOf("Opening", "Middle", "Guest Turn", "Closing"), songs.map { it.title })
        assertEquals("Synthetic Artist One", songs[0].artist)
        assertEquals("Synthetic Artist Two", songs[2].artist)
        assertEquals("3:30", songs[0].durationText)
        assertTrue(songs.all { it.setVideoId == null })
    }

    @Test
    fun saveStateDescriptionAndBackingPlaylist() {
        assertEquals(LibraryState("OLAK5uy_synthetic0001", saved = false), InnertubeParser.parseLibraryState(album))
        assertEquals("A made-up album written for tests.", InnertubeParser.parseDescription(album))
        assertEquals("OLAK5uy_synthetic0001", InnertubeParser.parseAlbumPlaylistId(album))
        // An album has no playlist shelf of its own: its rows are read by the general walk.
        assertNull(InnertubeParser.parsePlaylistShelf(album))
    }

    @Test
    fun aPlaylistPageKeepsItsEntriesSuggestionsAndNextPage() {
        val shelf = InnertubeParser.parsePlaylistShelf(playlist)!!
        // Read once per video id: a song added twice is one row of the first page.
        assertEquals(listOf("syn00000301", "syn00000302"), shelf.songs.map { it.videoId })
        assertEquals("SETsynthetic301", shelf.songs[0].setVideoId)
        assertEquals(listOf("syn00000310"), shelf.suggested.map { it.videoId })
        assertEquals("synthetic-playlist-continuation-1", shelf.continuation)
        assertEquals(false, InnertubeParser.parsePlaylistOwned(playlist))
        assertEquals(LibraryState("PLsynthetic0001", saved = true), InnertubeParser.parseLibraryState(playlist))
        assertEquals("Synthetic Road Trip", InnertubeParser.parseBrowseHeader(playlist)!!.title)
    }
}
