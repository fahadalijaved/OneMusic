package com.fahadali.onemusic.engine.library

import com.fahadali.onemusic.engine.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlbumOrderTest {

    private fun song(id: String, title: String = id, album: String? = "Album", track: Int? = null, disc: Int? = null) =
        Song(videoId = id, title = title, artist = "Artist", thumbnailUrl = null, albumName = album, trackNumber = track, discNumber = disc)

    @Test
    fun mediaStoreTrackNumbersLoseTheirDisc() {
        assertEquals(3, LocalTracks.trackNumber(3))
        assertEquals(3, LocalTracks.trackNumber(1003))
        assertEquals(1, LocalTracks.trackNumber(2001))
        assertNull(LocalTracks.trackNumber(0))
        assertNull(LocalTracks.trackNumber(-1))
        assertNull(LocalTracks.trackNumber(null))
    }

    @Test
    fun anAlbumSortsByItsTagsNotItsTitles() {
        val group = listOf(song("c", "C Song", track = 3), song("a", "A Song", track = 1), song("b", "B Song", track = 2))
        assertEquals(listOf("a", "b", "c"), group.sortedForAlbum().map { it.videoId })
    }

    @Test
    fun discsComeInOrderThenTracks() {
        val group = listOf(
            song("d2t1", track = 1, disc = 2),
            song("d1t2", track = 2, disc = 1),
            song("d1t1", track = 1, disc = 1),
        )
        assertEquals(listOf("d1t1", "d1t2", "d2t1"), group.sortedForAlbum().map { it.videoId })
        assertEquals(listOf(1, 2), group.discs())
        assertEquals(emptyList<Int>(), listOf(song("a", track = 1, disc = 1)).discs())
    }

    @Test
    fun withoutTagsTheOrderStays() {
        val group = listOf(song("b", "B Song"), song("a", "A Song"))
        assertEquals(listOf("b", "a"), group.sortedForAlbum().map { it.videoId })
    }

    @Test
    fun untaggedRowsSortLast() {
        val group = listOf(song("u", "A Untagged"), song("t2", "B Song", track = 2), song("t1", "C Song", track = 1))
        assertEquals(listOf("t1", "t2", "u"), group.sortedForAlbum().map { it.videoId })
    }
}
