package com.fahadali.onemusic.engine.playback.stream.status

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The download speed: measured over open time only, smoothed, and never fooled by a burst in a millisecond. */
class ThroughputMeterTest {

    @Test
    fun theFirstWindowSetsTheSpeed() {
        val m = ThroughputMeter()
        assertEquals(0, m.sample(0, 0))
        assertEquals(1_000_000, m.sample(500_000, 500))
    }

    @Test
    fun aWindowShorterThanTheMinimumWaits() {
        val m = ThroughputMeter(minWindowMs = 100)
        m.sample(0, 0)
        assertEquals(0, m.sample(64_000, 1))
        // The burst is kept and counted once the window is long enough.
        assertEquals(640_000, m.sample(64_000, 100))
    }

    @Test
    fun timeWithNoReadOpenChangesNothing() {
        val m = ThroughputMeter()
        m.sample(0, 0)
        val first = m.sample(1_000_000, 1_000)
        // The buffer is full: no bytes, no open time. The speed stays what it was, not zero.
        assertEquals(first, m.sample(1_000_000, 1_000))
        assertEquals(first, m.sample(1_000_000, 1_000))
    }

    @Test
    fun aChangeIsFollowedSmoothly() {
        val m = ThroughputMeter(halfLifeMs = 1_000)
        m.sample(0, 0)
        m.sample(1_000_000, 1_000) // 1 MB/s
        // One half-life at 3 MB/s: half way there.
        assertEquals(2_000_000, m.sample(4_000_000, 2_000))
        // Many more: close to 3 MB/s, never past it.
        var bytes = 4_000_000L
        var ms = 2_000L
        repeat(60) {
            bytes += 300_000
            ms += 100
            m.sample(bytes, ms)
        }
        assertTrue(m.bytesPerSecond in 2_900_000..3_000_000)
    }

    @Test
    fun countersThatGoBackStartAgain() {
        val m = ThroughputMeter()
        m.sample(0, 0)
        val before = m.sample(2_000_000, 1_000)
        // Reset upstream: the next reading only re-bases.
        assertEquals(before, m.sample(10, 5))
        m.reset()
        assertEquals(0, m.bytesPerSecond)
    }
}
