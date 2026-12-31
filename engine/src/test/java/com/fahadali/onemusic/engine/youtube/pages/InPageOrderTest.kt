package com.fahadali.onemusic.engine.youtube.pages

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.queue.contextEntryKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a tapped page list may hand playback the page's own list instead of the rows on screen. */
class InPageOrderTest {

    private val page = List(5) { i -> Song(videoId = "track-$i", title = "Song $i", artist = "Artist", thumbnailUrl = null) }
    private val pageKeys = page.map { it.contextEntryKey() }
    private fun List<Song>.keys() = map { it.contextEntryKey() }

    @Test
    fun thePageAsItCameOrFilteredDownKeepsItsOrder() {
        assertTrue(inPageOrder(page.sortedForDetail(SongSort.DEFAULT).keys(), pageKeys))
        assertTrue(inPageOrder(page.matching("Song 1").map { it.value }.keys(), pageKeys))
        assertTrue(inPageOrder(listOf(page[0], page[2], page[4]).keys(), pageKeys))
    }

    @Test
    fun aSortedListDoesNot() {
        assertFalse(inPageOrder(page.sortedForDetail(SongSort.DATE_ADDED_DESC).keys(), pageKeys))
        assertFalse(inPageOrder(page.sortedForDetail(SongSort.TITLE_DESC).keys(), pageKeys))
    }

    @Test
    fun aSongThePageDoesNotHaveDoesNot() {
        assertFalse(inPageOrder(listOf("elsewhere"), pageKeys))
    }

    @Test
    fun aPlaylistHoldingASongTwiceKeepsBothEntries() {
        val twice = listOf(
            Song(videoId = "a", title = "A", artist = "X", thumbnailUrl = null, setVideoId = "s1"),
            Song(videoId = "a", title = "A", artist = "X", thumbnailUrl = null, setVideoId = "s2"),
        )
        assertEquals(listOf("a@s1", "a@s2"), twice.keys())
        assertTrue(inPageOrder(twice.keys(), twice.keys()))
    }

    @Test
    fun trackNumbersSortTaggedRowsFirstAndLeaveAnUntaggedPageAlone() {
        val rows = listOf(
            Song(videoId = "b", title = "B", artist = "X", thumbnailUrl = null, trackNumber = 2),
            Song(videoId = "n", title = "N", artist = "X", thumbnailUrl = null),
            Song(videoId = "a", title = "A", artist = "X", thumbnailUrl = null, trackNumber = 1),
        )
        assertEquals(listOf("a", "b", "n"), rows.sortedForDetail(SongSort.TRACK_NUMBER).map { it.videoId })
        assertEquals(page, page.sortedForDetail(SongSort.TRACK_NUMBER))
    }

    @Test
    fun matchingIgnoresAccentsAndKeepsPlaces() {
        val rows = listOf(
            Song(videoId = "1", title = "Halo", artist = "Beyoncé", thumbnailUrl = null),
            Song(videoId = "2", title = "Other", artist = "Someone", thumbnailUrl = null),
        )
        assertEquals(listOf(0), rows.matching("beyonce").map { it.index })
    }

    @Test
    fun rowsWithoutArtTakeThePageCover() {
        val rows = listOf(
            Song(videoId = "1", title = "A", artist = "X", thumbnailUrl = null),
            Song(videoId = "2", title = "B", artist = "X", thumbnailUrl = "own"),
        )
        assertEquals(listOf("cover", "own"), rows.withArtwork("cover").map { it.thumbnailUrl })
        assertEquals(rows, rows.withArtwork(null))
    }
}
