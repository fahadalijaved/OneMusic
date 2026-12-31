package com.fahadali.onemusic.engine.format

import org.junit.Assert.assertEquals
import org.junit.Test

class DurationsTest {

    @Test
    fun formatsMinutesAndSeconds() {
        assertEquals("0:00", formatDuration(0L))
        assertEquals("0:07", formatDuration(7_999L))
        assertEquals("3:05", formatDuration(185_000L))
        assertEquals("59:59", formatDuration(3_599_000L))
    }

    @Test
    fun formatsHoursFromOneHourOn() {
        assertEquals("1:00:00", formatDuration(3_600_000L))
        assertEquals("10:02:03", formatDuration(36_123_000L))
    }

    @Test
    fun treatsNegativeAsZero() {
        assertEquals("0:00", formatDuration(-1_500L))
    }
}
