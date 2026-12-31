package com.fahadali.onemusic.ui.player

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.client.PlayerSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the mini player shows for each playback snapshot. */
class MiniPlayerStateTest {

    private val song = Song(
        videoId = "content://media/external/audio/media/7",
        title = "Blue",
        artist = "Someone",
        thumbnailUrl = "content://media/external/audio/media/7/albumart",
    )

    @Test
    fun nothingQueuedIsIdle() {
        for (snapshot in listOf(PlayerSnapshot(), PlayerSnapshot(connected = true))) {
            val state = MiniPlayerState.from(snapshot)
            assertTrue(state.idle)
            assertFalse(state.playing)
            assertFalse(state.canNext)
            assertFalse(state.canPrevious)
            assertNull(state.artUri)
        }
    }

    @Test
    fun aSongShowsItsTitleArtistAndCover() {
        val state = MiniPlayerState.from(
            PlayerSnapshot(
                connected = true,
                current = song,
                playWhenReady = true,
                playbackState = Player.STATE_READY,
                hasNext = true,
                durationMs = 180_000,
            ),
        )
        assertFalse(state.idle)
        assertEquals("Blue", state.title)
        assertEquals("Someone", state.artist)
        assertEquals(song.thumbnailUrl, state.artUri)
        assertTrue(state.playing)
        assertFalse(state.buffering)
        assertTrue(state.canNext)
        assertTrue("previous restarts the song at least", state.canPrevious)
        assertEquals(180_000, state.durationMs)
    }

    @Test
    fun pausedShowsPlay() {
        val state = MiniPlayerState.from(PlayerSnapshot(connected = true, current = song, playWhenReady = false))
        assertFalse(state.playing)
    }

    @Test
    fun loadingWhileMeantToPlayShowsTheSpinner() {
        val loading = PlayerSnapshot(connected = true, current = song, playWhenReady = true, playbackState = Player.STATE_BUFFERING)
        assertTrue(MiniPlayerState.from(loading).buffering)
        // Paused while loading: the play glyph, no spinner.
        assertFalse(MiniPlayerState.from(loading.copy(playWhenReady = false)).buffering)
    }

    @Test
    fun anErrorReplacesTheArtistLine() {
        val state = MiniPlayerState.from(
            PlayerSnapshot(connected = true, current = song, errorCode = PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND),
        )
        assertTrue(state.error)
        assertEquals("Blue", state.title)
    }
}
