package com.fahadali.onemusic.ui.player.lyrics

import org.junit.Assert.assertEquals
import org.junit.Test

/** The lyrics offset: a positive one shows every line later, and a tapped line is sought to with it. */
class LyricsOffsetTest {
    @Test
    fun `positive offset delays lyrics`() {
        assertEquals(8_500L, adjustedLyricsPosition(positionMs = 10_000L, offsetMs = 1_500))
    }

    @Test
    fun `negative offset advances lyrics`() {
        assertEquals(11_500L, adjustedLyricsPosition(positionMs = 10_000L, offsetMs = -1_500))
    }

    @Test
    fun `offset never produces a negative lyric clock`() {
        assertEquals(0L, adjustedLyricsPosition(positionMs = 500L, offsetMs = 1_500))
    }

    @Test
    fun `seeking a lyric includes its offset`() {
        assertEquals(11_500L, adjustedLyricsSeekTarget(lineTimeMs = 10_000L, offsetMs = 1_500))
        assertEquals(8_500L, adjustedLyricsSeekTarget(lineTimeMs = 10_000L, offsetMs = -1_500))
    }

    @Test
    fun `the playhead moves its readings by the offset and says so`() {
        val playhead = LyricPlayhead()
        playhead.set(com.fahadali.onemusic.engine.playback.client.PositionReading(positionMs = 10_000L, elapsedRealtimeMs = 5_000L, playing = true))
        val before = playhead.discontinuity
        playhead.setOffset(1_500)
        assertEquals(8_500L, playhead.positionMs)
        assertEquals(true, playhead.discontinuity != before)
    }
}
