package com.fahadali.onemusic.ui.library

import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.client.BulkQueueResult
import com.fahadali.onemusic.engine.playback.client.QueueAddResult
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.LibraryItem.PlaceRow.Place
import com.fahadali.onemusic.ui.library.list.LibraryListViewModel.Event
import com.fahadali.onemusic.ui.library.list.ListPlayback
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** The queue and the favourites on the page songs are added on: where their rows stand, and what a tap on each does. */
class PlaceAddsTest {

    private object Words : AddToPlaylistRows.Words {
        override fun count(size: Int) = "$size songs"
        override fun youTubePlaylist(count: Int?) = "YouTube Music"
        override val heading = "YouTube Music"
        override val onlyOnline = "Only YouTube Music songs"
    }

    private class Player(private val answer: BulkQueueResult) : ListPlayback {
        val asked = ArrayList<Pair<List<String>, Boolean>>()
        override suspend fun play(songs: List<Song>, index: Int, source: QueueSource) = error("nothing plays")
        override suspend fun playAll(songs: List<Song>, start: Int, shuffle: Boolean, source: QueueSource): Boolean = error("nothing plays")
        override suspend fun addToQueue(song: Song, next: Boolean, source: QueueSource): QueueAddResult = error("they go together")
        override suspend fun addAllToQueue(songs: List<Song>, next: Boolean, source: QueueSource): BulkQueueResult {
            asked += songs.map { it.videoId } to next
            return answer
        }
    }

    private val songs = listOf("c", "a", "b").map { Song(it, "Song $it", "Artist", null) }
    private val source = QueueSource("Queue", PlaybackSourceType.QUEUE)

    private fun places(favourites: Boolean) =
        AddToPlaylistRows.model(emptyList(), { emptyList() }, null, Words, favourites).items.filterIsInstance<LibraryItem.PlaceRow>().map { it.place }

    @Test
    fun bothFollowNewPlaylistAndSongsFromTheFavouritesAreNotOfferedThem() {
        val items = AddToPlaylistRows.model(emptyList(), { emptyList() }, null, Words).items
        assertEquals(LibraryItem.NewPlaylistRow, items.first())
        assertEquals("ids are unique", items.size, items.map { it.id }.toSet().size)
        assertEquals(listOf(Place.QUEUE, Place.FAVOURITES), places(favourites = true))
        assertEquals(listOf(Place.QUEUE), places(favourites = false))
    }

    @Test
    fun theQueueTakesThemTogetherInTheirOrderAfterThoseAddedByHand() = runBlocking {
        val player = Player(BulkQueueResult(added = 2, alreadyQueued = 1))
        val event = PlaceAdds.queue(songs, player, source)
        assertEquals(listOf(listOf("c", "a", "b") to false), player.asked)
        assertEquals(Event.QueuedMany(BulkQueueResult(added = 2, alreadyQueued = 1)), event)
        assertEquals(Event.PlayFailed, PlaceAdds.queue(songs, Player(BulkQueueResult(0, 0, failed = true)), source))
    }

    @Test
    fun theFavouritesTakeThemAllAndSayHowManyWereNew() = runBlocking {
        val added = ArrayList<String>()
        val event = PlaceAdds.favourites(songs) { all ->
            added += all.map { it.videoId }
            2
        }
        assertEquals(listOf("c", "a", "b"), added)
        assertEquals(Event.FavouritesAdded(count = 2, asked = 3), event)
    }
}
