package com.fahadali.onemusic.engine.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoMixTest {
    @Test
    fun aQuietEndingOrOpeningCanOverlapForLonger() {
        val bothLoud = AutoMix.overlapMs(8_000, -12.0, -11.0)
        val softIntro = AutoMix.overlapMs(8_000, -12.0, -34.0)
        val softEnding = AutoMix.overlapMs(8_000, -28.0, -11.0)
        val bothQuiet = AutoMix.overlapMs(8_000, -42.0, -60.0)
        assertTrue(bothLoud < softIntro && softIntro < softEnding && softEnding < bothQuiet)
        assertEquals(8_000L, bothQuiet)
        assertEquals(bothLoud, AutoMix.fadeMs(bothLoud, -12.0))
        assertEquals("dead air gives way promptly", 1_200L, AutoMix.fadeMs(bothQuiet, -60.0))
    }

    @Test
    fun missingMeasurementsHaveABoundedFallback() {
        assertEquals(3_000L, AutoMix.overlapMs(8_000, null, null))
        assertEquals(2_000L, AutoMix.overlapMs(2_000, null, -20.0))
        assertEquals(1_800L, AutoMix.overlapMs(8_000, -12.0, null))
        assertEquals(6_500L, AutoMix.overlapMs(8_000, -40.0, null))
    }

    @Test
    fun bothSongsLimitTheWindow() {
        assertEquals(0L, AutoMix.windowMs(10_000))
        assertEquals(0L, AutoMix.windowMs(180_000, 14_999))
        assertEquals(5_000L, AutoMix.windowMs(50_000, 180_000))
        assertEquals(3_000L, AutoMix.windowMs(180_000, 30_000))
        assertEquals(8_000L, AutoMix.windowMs(180_000))
    }
}
