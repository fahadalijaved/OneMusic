package com.fahadali.onemusic.engine.search

import com.fahadali.onemusic.engine.playback.stream.YouTubeUris
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** A recent YouTube Music song plays again from what its entry kept, without asking YouTube first. */
class SearchHistoryTrackMappingTest {

    private val track = SearchEntry(
        kind = SearchKind.TRACK,
        key = YouTubeUris.watchString("syn00000001"),
        title = "Test Song",
        subtitle = "Test Artist",
        art = "https://example.com/art.jpg",
    )

    @Test
    fun anOnlineTrackEntryRebuildsItsSong() {
        val song = track.toSong()
        assertNotNull(song)
        assertEquals("syn00000001", song!!.videoId)
        assertEquals("Test Song", song.title)
        assertEquals("Test Artist", song.artist)
        assertEquals("https://example.com/art.jpg", song.thumbnailUrl)
    }

    @Test
    fun aBareVideoIdWorksToo() {
        assertEquals("syn00000001", track.copy(key = "syn00000001").toSong()?.videoId)
    }

    @Test
    fun pagesWordsAndPhoneSongsAreNoOnlineSong() {
        for (kind in listOf(SearchKind.ALBUM, SearchKind.ARTIST, SearchKind.PLAYLIST, SearchKind.FOLDER, SearchKind.BROWSE, SearchKind.QUERY)) {
            assertNull(kind.name, track.copy(kind = kind).toSong())
        }
        assertNull(track.copy(key = "content://media/external/audio/media/42").toSong())
        assertNull(track.copy(key = "some search").toSong())
    }

    @Test
    fun aPodcastShowKeptAsATrackOpensInsteadOfPlaying() {
        val show = SearchEntry(SearchKind.TRACK, "MPSPsyntheticShow0000000001", "A Synthetic Show", "Podcast").withCorrectedType()
        assertEquals(SearchKind.BROWSE, show.kind)
        assertEquals(SearchTarget.Online("MPSPsyntheticShow0000000001"), show.target())
        assertNull(show.toSong())
    }

    @Test
    fun correctingTypesLeavesARealTrackAlone() {
        assertEquals(track, track.withCorrectedType())
        val phone = track.copy(key = "content://media/external/audio/media/42")
        assertEquals(phone, phone.withCorrectedType())
        val album = SearchEntry(SearchKind.ALBUM, "album:Some Album", "Some Album")
        assertEquals(album, album.withCorrectedType())
    }
}
