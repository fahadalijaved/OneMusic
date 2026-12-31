package com.fahadali.onemusic.engine.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CastClockTest {

    private var now = 0L
    private val clock = CastClock { now }.apply { setPlaying(true) }

    /** The player hands over sound from [from] to [to], as far as it is taken; where that stopped. */
    private fun give(from: Long, to: Long, zero: Long = 0, newSong: Boolean = false): Long {
        var at = from
        var starts = newSong
        while (at < to && clock.take(at, zero, starts)) {
            starts = false
            at += PIECE
        }
        return at
    }

    @Test
    fun `stands until the TV sounds and goes with it then`() {
        assertEquals(CastClock.UNSET, clock.positionUs())
        val taken = give(0, 60 * SECOND)
        assertTrue("some seconds ahead, no more: $taken", taken in 3 * SECOND..4 * SECOND)
        now += SECOND
        assertEquals(0, clock.positionUs())
        clock.run(0)
        now += SECOND
        assertEquals(SECOND, clock.positionUs())
        clock.stand()
        now += 5 * SECOND
        assertEquals(SECOND, clock.positionUs())
        clock.run(500)
        assertEquals("never back", SECOND, clock.positionUs())
        now += SECOND
        assertEquals(3 * SECOND / 2, clock.positionUs())
    }

    @Test
    fun `waits at the end of a song until the TV is through`() {
        give(0, 2 * SECOND)
        // The next song: its zero is where this one ends, its first sound a little later.
        assertTrue(clock.take(2 * SECOND + 6_500, 2 * SECOND, true))
        clock.run(0)
        now += 5 * SECOND
        assertEquals(2 * SECOND - 1, clock.positionUs())
        clock.songEnded()
        assertEquals(2 * SECOND, clock.positionUs())
        clock.run(0)
        now += SECOND / 1000
        assertEquals(2 * SECOND + SECOND / 1000, clock.positionUs())
    }

    @Test
    fun `the TV through early takes the player to the end`() {
        val taken = give(0, 60 * SECOND)
        clock.songEnded()
        assertEquals("all of it now", 60 * SECOND, give(taken, 60 * SECOND))
        clock.noMore()
        assertTrue(clock.ended())
        assertFalse(clock.pending())
    }

    @Test
    fun `the last song ends with the TV, not before`() {
        give(0, SECOND)
        clock.noMore()
        clock.run(0)
        now += 3 * SECOND
        assertFalse(clock.ended())
        clock.songEnded()
        assertTrue(clock.ended())
    }

    private companion object {
        const val SECOND = 1_000_000L
        const val PIECE = 20_000L
    }
}
