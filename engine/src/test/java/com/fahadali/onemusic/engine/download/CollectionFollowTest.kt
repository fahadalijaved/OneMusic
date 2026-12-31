package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What decides which songs following a downloaded playlist fetches. All of it fails quietly: a listing cut short is a song that never
 * arrives, and a wrong answer to "is this new" brings back a song the listener removed.
 */
class CollectionFollowTest {

    private fun song(id: String) = Song(videoId = id, title = id, artist = "Artist", thumbnailUrl = null)

    private fun songs(vararg ids: String) = ids.map(::song)

    private fun page(vararg ids: String, next: String? = null, suggested: List<Song> = emptyList()) =
        Result.success(OnlineMusic.SongPage(songs(*ids), next, suggested))

    private fun record(id: String = "VLPL1", vararg ids: String, kind: String = DownloadCollection.KIND_PLAYLIST) =
        DownloadCollection(id = id, title = id, kind = kind, songIds = ids.toList())

    private fun ids(list: List<Song>) = list.map { it.videoId }

    @Test
    fun `a listing follows every page to the end`() = runTest {
        val pages = mapOf("t2" to page("c", "d", next = "t3"), "t3" to page("e"))
        val listing = CollectionFollow.readWholePlaylist(first = { page("a", "b", next = "t2") }, more = { pages.getValue(it) }, pauseMs = 0)
        assertEquals(listOf("a", "b", "c", "d", "e"), ids(listing.songs))
        assertTrue(listing.complete)
    }

    @Test
    fun `a page that fails keeps what came before and says it is incomplete`() = runTest {
        val listing = CollectionFollow.readWholePlaylist(
            first = { page("a", next = "t2") },
            more = { Result.failure(IllegalStateException("offline")) },
            pauseMs = 0,
        )
        assertEquals(listOf("a"), ids(listing.songs))
        assertFalse(listing.complete)
    }

    @Test
    fun `a failed first page is incomplete, not an empty playlist`() = runTest {
        val listing = CollectionFollow.readWholePlaylist(
            first = { Result.failure(IllegalStateException("offline")) },
            more = { error("nothing to continue") },
            pauseMs = 0,
        )
        assertTrue(listing.songs.isEmpty())
        assertFalse(listing.complete)
    }

    @Test
    fun `a feed that loops back on itself ends instead of running forever`() = runTest {
        var requests = 0
        val listing = CollectionFollow.readWholePlaylist(
            first = { page("a", next = "t") },
            more = {
                requests++
                page("a", next = "t")
            },
            pauseMs = 0,
        )
        assertEquals(1, requests)
        assertEquals(listOf("a"), ids(listing.songs))
        assertTrue(listing.complete)
    }

    @Test
    fun `suggested songs are not part of the playlist`() = runTest {
        val listing = CollectionFollow.readWholePlaylist(
            first = { page("a", next = "t2", suggested = songs("x")) },
            more = { page("b", suggested = songs("y")) },
            pauseMs = 0,
        )
        assertEquals(listOf("a", "b"), ids(listing.songs))
    }

    @Test
    fun `only songs the record has never named are new`() {
        // "b" was downloaded and later removed, so it is named but not on the phone.
        val fresh = CollectionFollow.newTracks(songs("a", "b", "c"), record("VLPL1", "a", "b"))
        assertEquals(listOf("c"), ids(fresh))
    }

    @Test
    fun `a song not dealt with is left out of the record so it is tried again`() {
        val order = CollectionFollow.listingToRecord(songs("a", "b", "c"), record("VLPL1", "a"), handled = setOf("c"))
        assertEquals(listOf("a", "c"), order)
    }

    @Test
    fun `a song removed online stays named, after the listing`() {
        val order = CollectionFollow.listingToRecord(songs("b", "c"), record("VLPL1", "a", "b"), handled = setOf("c"))
        assertEquals(listOf("b", "c", "a"), order)
    }

    @Test
    fun `only a YouTube playlist is read, under the id YouTube answers to`() {
        assertEquals(CollectionFollow.Source.Online("VLPL1"), CollectionFollow.sourceOf(record("VLPL1")))
        assertEquals(CollectionFollow.Source.Online("VLPL1"), CollectionFollow.sourceOf(record("PL1")))
        assertNull(CollectionFollow.sourceOf(record("MPREb_1", kind = DownloadCollection.KIND_ALBUM)))
        assertNull(CollectionFollow.sourceOf(record("OLAK5uy_1")))
        assertNull(CollectionFollow.sourceOf(record("other:playlist:1")))
        assertEquals(
            CollectionFollow.Source.Local("p7"),
            CollectionFollow.sourceOf(record("local:playlist:p7", kind = DownloadCollection.KIND_LOCAL_PLAYLIST)),
        )
        assertEquals(
            CollectionFollow.Source.Favourites,
            CollectionFollow.sourceOf(record(DownloadCollection.FAVORITES_ID, kind = DownloadCollection.KIND_FAVORITES)),
        )
    }

    @Test
    fun `removing a collection keeps the songs another collection lists`() {
        val one = record("one", "a", "b", "c")
        val two = record("two", "b")
        val songs = listOf("a", "b", "c").associateWith {
            DownloadedSong(SongMeta(it, it, "Artist"), uri = "file:$it", mime = "audio/mp4")
        }
        assertEquals(setOf("a", "c"), DownloadIndex.tracksOnlyIn(one, listOf(two), songs))
    }
}
