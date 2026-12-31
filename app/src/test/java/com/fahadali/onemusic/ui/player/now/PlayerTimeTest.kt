package com.fahadali.onemusic.ui.player.now

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerTimeTest {
    @Test
    fun timesReadAsThePlayerWritesThem() {
        assertEquals("0:00", PlayerTime.format(0))
        assertEquals("3:07", PlayerTime.format(187_400))
        assertEquals("1:02:45", PlayerTime.format(3_765_000))
        assertEquals("0:00", PlayerTime.format(-5))
    }

    @Test
    fun remainingRoundsUpSoItEndsAtZero() {
        assertEquals(1_000, PlayerTime.remaining(199_200, 200_000))
        assertEquals(0, PlayerTime.remaining(200_000, 200_000))
        assertEquals(126_000, PlayerTime.remaining(74_000, 200_000))
    }
}
