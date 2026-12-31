package com.fahadali.onemusic.engine.youtube.innertube

import com.fahadali.onemusic.engine.model.ArtistRef
import com.fahadali.onemusic.engine.youtube.Fixtures
import com.fahadali.onemusic.engine.youtube.model.SearchResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Songs search page, as YouTube Music answers it, and its next page: what the minimal online search lists. */
class SearchSongsFixtureTest {

    @Test
    fun songsPageListsEveryTrackWithItsCreditsAndTheNextPage() {
        val page = InnertubeParser.parseSearchPage(Fixtures.json("search_songs.json"))
        val songs = page.rows.map { (it as SearchResult.Track).song }

        assertEquals(listOf("AAAAAAAAAA1", "AAAAAAAAAA2", "AAAAAAAAAA3"), songs.map { it.videoId })
        assertEquals(listOf("First Light", "Second Wind (feat. Guest Singer)", "Third Street"), songs.map { it.title })
        assertEquals(listOf("3:41", "4:05", "2:58"), songs.map { it.durationText })
        assertEquals("FIXTURE_SONGS_PAGE_2", page.continuation)

        val duet = songs[1]
        assertEquals("UC0000000000000000000011", duet.artistId)
        assertEquals(
            listOf(ArtistRef("Fixture Artist", "UC0000000000000000000011"), ArtistRef("Guest Singer", "UC0000000000000000000012")),
            duet.artists,
        )
        assertEquals("MPREb_fixture0002", duet.albumId)
        assertEquals(true, duet.isExplicit)
        assertTrue(songs.none { it.isVideo })
        assertTrue(songs.all { it.thumbnailUrl.orEmpty().startsWith("https://lh3.googleusercontent.com/") })
        assertTrue(songs.all { it.localUri == null })
    }

    @Test
    fun continuationPageListsItsTrackAndEnds() {
        val page = InnertubeParser.parseSearchPage(Fixtures.json("search_songs_continuation.json"))
        val song = (page.rows.single() as SearchResult.Track).song
        assertEquals("AAAAAAAAAA4", song.videoId)
        assertEquals("Fourth Wall", song.title)
        assertFalse(song.isVideo)
        assertNull(page.continuation)
    }
}
