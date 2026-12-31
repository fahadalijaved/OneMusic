package com.fahadali.onemusic.engine.lyrics

import com.fahadali.onemusic.engine.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The name a song's lyrics, offset and chosen source are kept under, and the track the player's song becomes. */
class LyricsCacheKeyTest {

    private fun song(id: String, localUri: String? = null, duration: String? = "3:25") =
        Song(videoId = id, title = "Made Up Title", artist = "Nobody", thumbnailUrl = null, durationText = duration, localUri = localUri)

    @Test
    fun `a YouTube Music song is kept under its video id`() {
        val track = LyricsTrack.of(song("dQw4w9WgXcQ"))
        assertEquals("yt:dQw4w9WgXcQ", track.key)
        assertEquals("dQw4w9WgXcQ", track.videoId)
        assertNull(track.localUri)
        assertEquals(205_000L, track.durationMs)
    }

    @Test
    fun `a song on the phone is kept under its id and length`() {
        val track = LyricsTrack.of(song("content://media/external/audio/media/42"), durationMs = 187_900)
        assertEquals("local:content://media/external/audio/media/42:187", track.key)
        assertEquals("content://media/external/audio/media/42", track.localUri)
        assertNull(track.videoId)
    }

    @Test
    fun `the same file at another length is another song`() {
        val id = "content://media/external/audio/media/42"
        val first = LyricsTrack.of(song(id), durationMs = 187_000).key
        val second = LyricsTrack.of(song(id), durationMs = 201_000).key
        assertEquals(false, first == second)
    }

    @Test
    fun `a downloaded YouTube Music song reads its file and keeps its video id`() {
        val track = LyricsTrack.of(song("dQw4w9WgXcQ"), downloadedUri = "file:///data/downloads/dQw4w9WgXcQ.opus")
        assertEquals("yt:dQw4w9WgXcQ", track.key)
        assertEquals("file:///data/downloads/dQw4w9WgXcQ.opus", track.localUri)
    }

    @Test
    fun `the player's length wins over the row's text`() {
        assertEquals(200_400L, LyricsTrack.of(song("dQw4w9WgXcQ"), durationMs = 200_400).durationMs)
        assertEquals(0L, LyricsTrack.of(song("dQw4w9WgXcQ", duration = null)).durationMs)
    }

    @Test
    fun `durations are read in every shape a row writes them`() {
        assertEquals(205_000L, LyricsTrack.parseDuration("3:25"))
        assertEquals(3_723_000L, LyricsTrack.parseDuration("1:02:03"))
        assertEquals(0L, LyricsTrack.parseDuration("live"))
        assertEquals(0L, LyricsTrack.parseDuration("205"))
        assertEquals(0L, LyricsTrack.parseDuration(null))
    }
}
