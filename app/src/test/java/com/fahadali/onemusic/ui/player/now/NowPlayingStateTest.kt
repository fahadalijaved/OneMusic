package com.fahadali.onemusic.ui.player.now

import androidx.media3.common.Player
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.client.PlayerSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Now Playing shows for a playback snapshot, and the songs a swipe on the cover offers each way. */
class NowPlayingStateTest {

    private fun song(i: Int, entry: String = "e$i") =
        Song(videoId = "content://media/external/audio/media/$i", title = "Song $i", artist = "Artist $i", thumbnailUrl = null, queueEntryId = entry)

    private val queue = (0..3).map { song(it) }

    private fun snapshot(index: Int, hasNext: Boolean = true, hasPrevious: Boolean = true) = PlayerSnapshot(
        connected = true,
        current = queue[index].copy(playbackSource = "Tracks"),
        currentIndex = index,
        queue = queue,
        playWhenReady = true,
        playbackState = Player.STATE_READY,
        shuffle = true,
        repeatMode = Player.REPEAT_MODE_ALL,
        durationMs = 200_000,
        hasNext = hasNext,
        hasPrevious = hasPrevious,
    )

    @Test
    fun aSnapshotBecomesWhatThePlayerShows() {
        val s = NowPlayingState.from(snapshot(1))
        assertFalse(s.idle)
        assertEquals("Song 1", s.song?.title)
        assertEquals("Tracks", s.source)
        assertTrue(s.playing)
        assertFalse(s.buffering)
        assertTrue(s.shuffle)
        assertEquals(Player.REPEAT_MODE_ALL, s.repeatMode)
        assertEquals(200_000, s.durationMs)
    }

    @Test
    fun nothingQueuedIsIdle() {
        assertTrue(NowPlayingState.from(PlayerSnapshot(connected = true)).idle)
    }

    @Test
    fun theSameSongQueuedTwiceIsTwoPlaces() {
        assertFalse(InfoSong.of(song(1, "a")).key == InfoSong.of(song(1, "b")).key)
    }

    @Test
    fun neighboursAreTheRowsEitherSideAndWrapAround() {
        assertEquals(2, neighbourRow(4, 1, next = true, available = true))
        assertEquals(0, neighbourRow(4, 1, next = false, available = true))
        assertEquals(0, neighbourRow(4, 3, next = true, available = true))
        assertEquals(3, neighbourRow(4, 0, next = false, available = true))
        assertNull(neighbourRow(4, 1, next = true, available = false))
        assertNull(neighbourRow(1, 0, next = true, available = true))
        assertNull(neighbourRow(4, 9, next = true, available = true))
    }

    @Test
    fun aSwipeGoesToTheRowOnThatSideAndNowhereAtTheQueuesEnd() {
        val s = NowPlayingState.from(snapshot(1))
        assertEquals(0, s.beside(next = false)?.row)
        assertEquals(2, s.beside(next = true)?.row)
        assertNull(NowPlayingState.from(snapshot(0, hasPrevious = false)).beside(next = false))
        assertNull(NowPlayingState.from(snapshot(3, hasNext = false)).beside(next = true))
        assertEquals("all songs repeat: round to the first", 0, NowPlayingState.from(snapshot(3)).beside(next = true)?.row)
    }
}
