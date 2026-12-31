package com.fahadali.onemusic.engine.youtube.pages

import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.queue.QueueCoordinator
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import org.junit.Assert.assertEquals
import org.junit.Test

/** A tap on an online page plays the page's songs as shown: the whole list, or only what the filter left. */
class OnlinePageQueueTest {

    private fun testSong(
        id: String,
        title: String = "Title $id",
        artist: String = "Artist $id",
        album: String? = null,
        tier: QueueTier = QueueTier.CONTEXT,
        entryId: String? = null,
    ) = Song(
        videoId = id,
        title = title,
        artist = artist,
        albumName = album,
        thumbnailUrl = null,
        queueTier = tier,
        queueEntryId = entryId,
    )

    private val source = QueueSource("My Playlist", PlaybackSourceType.BROWSE, "playlist-123")

    @Test
    fun anUnfilteredPlaylistIsTheWholeContextQueueFromTheTappedRow() {
        val playlistSongs = List(50) { i -> testSong(id = "track-$i", title = "Song $i", artist = "Artist $i") }

        val matches = playlistSongs.matching("")
        assertEquals(50, matches.size)
        matches.forEachIndexed { idx, entry ->
            assertEquals(idx, entry.index)
            assertEquals(playlistSongs[idx], entry.value)
        }
        val queue = matches.map { it.value }
        assertEquals(playlistSongs, queue)

        val position = 20
        assertEquals("track-20", queue[position].videoId)
        val userQueueSong = testSong("u1", tier = QueueTier.USER_QUEUE, entryId = "entry-u1")
        val result = QueueCoordinator.buildContextQueue(
            currentTimeline = listOf(testSong("current"), userQueueSong),
            currentIndex = 0,
            newContextSongs = queue,
            selectedIndex = position,
            contextSource = source,
        )

        assertEquals(20, result.startIndex)
        assertEquals("track-20", result.timeline[result.startIndex].videoId)
        for (i in 0 until 20) assertEquals("track-$i", result.timeline[i].videoId)
        // The user's own queue stays right after the tapped track.
        assertEquals("u1", result.timeline[21].videoId)
        assertEquals(QueueTier.USER_QUEUE, result.timeline[21].queueTier)
        for (i in 21 until 50) assertEquals("track-$i", result.timeline[i + 1].videoId)
    }

    @Test
    fun aFilteredPageQueuesOnlyWhatTheFilterLeft() {
        val playlistSongs = List(100) { i ->
            when (i) {
                11 -> testSong(id = "track-12", title = "First Light", artist = "Test Singer")
                46 -> testSong(id = "track-47", title = "Blank Page", artist = "Test Singer")
                82 -> testSong(id = "track-83", title = "Long Road", artist = "Test Singer")
                else -> testSong(id = "track-${i + 1}", title = "Other Song $i", artist = "Other Artist")
            }
        }

        val matches = playlistSongs.matching("Singer")
        assertEquals(3, matches.size)
        // The rows keep their places in the whole list, for the numbers shown beside them.
        assertEquals(listOf(11, 46, 82), matches.map { it.index })

        val queue = matches.map { it.value }
        assertEquals(listOf("track-12", "track-47", "track-83"), queue.map { it.videoId })

        val userQueueSong = testSong("u1", tier = QueueTier.USER_QUEUE, entryId = "entry-u1")
        val result = QueueCoordinator.buildContextQueue(
            currentTimeline = listOf(testSong("current"), userQueueSong),
            currentIndex = 0,
            newContextSongs = queue,
            selectedIndex = 1,
            contextSource = source,
        )

        assertEquals(1, result.startIndex)
        assertEquals(listOf("track-12", "track-47", "u1", "track-83"), result.timeline.map { it.videoId })
        assertEquals(
            listOf(QueueTier.CONTEXT, QueueTier.CONTEXT, QueueTier.USER_QUEUE, QueueTier.CONTEXT),
            result.timeline.map { it.queueTier },
        )
    }

    @Test
    fun theFilterReadsTitleArtistAndAlbumWhateverTheCase() {
        val songs = listOf(
            testSong(id = "1", title = "Midnight City", artist = "M83", album = "Hurry Up"),
            testSong(id = "2", title = "City Lights", artist = "Various", album = "Soundtrack"),
            testSong(id = "3", title = "Something Else", artist = "City High", album = "Self-Titled"),
            testSong(id = "4", title = "Unrelated", artist = "Unknown", album = "Unknown"),
        )
        assertEquals(listOf("1", "2", "3"), songs.matching("city").map { it.value.videoId })
    }
}
