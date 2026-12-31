package com.fahadali.onemusic.engine.playback.client

import org.junit.Assert.assertEquals
import org.junit.Test

class PositionReadingTest {

    @Test
    fun aPlayingReadingMovesOnWithTimeAndSpeed() {
        val reading = PositionReading(positionMs = 10_000, durationMs = 200_000, speed = 1.5f, elapsedRealtimeMs = 1_000, playing = true)
        assertEquals(10_000, reading.positionAt(1_000))
        assertEquals(11_500, reading.positionAt(2_000))
        assertEquals("never before the reading", 10_000, reading.positionAt(500))
        assertEquals("never past the end", 200_000, reading.positionAt(1_000_000))
    }

    @Test
    fun aPausedReadingStaysPut() {
        val reading = PositionReading(positionMs = 10_000, durationMs = 20_000, elapsedRealtimeMs = 1_000, playing = false)
        assertEquals(10_000, reading.positionAt(9_000))
        assertEquals(0.5f, reading.fractionAt(9_000))
        assertEquals(0f, PositionReading().fractionAt(5))
    }
}
