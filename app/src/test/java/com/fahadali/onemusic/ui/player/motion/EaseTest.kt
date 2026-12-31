package com.fahadali.onemusic.ui.player.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** One UI's curves: they start and end where they should, only ever go on, and are where the same curve of CSS and Android is. */
class EaseTest {

    @Test
    fun theyGoFromNothingToAll() {
        for (ease in listOf(Ease.EVEN, Ease.SOFT, Ease.LONG, Ease.HELD)) {
            assertEquals(0f, ease.getInterpolation(0f), 0f)
            assertEquals(1f, ease.getInterpolation(1f), 0f)
            assertEquals(0f, ease.getInterpolation(-1f), 0f)
            assertEquals(1f, ease.getInterpolation(2f), 0f)
            var last = 0f
            for (i in 1..100) {
                val now = ease.getInterpolation(i / 100f)
                assertTrue(now >= last)
                last = now
            }
        }
    }

    @Test
    fun evenIsHalfWayInTheMiddle() {
        assertEquals(0.5f, Ease.EVEN.getInterpolation(0.5f), 0.001f)
        // The longer the end, the sooner the middle.
        assertTrue(Ease.SOFT.getInterpolation(0.5f) > 0.6f)
        assertTrue(Ease.LONG.getInterpolation(0.5f) > Ease.SOFT.getInterpolation(0.5f))
    }

    @Test
    fun aKnownCurveIsWhereItIs() {
        // cubic-bezier(.4, 0, .2, 1) at a quarter, half and three quarters.
        assertEquals(0.237f, Ease.HELD.getInterpolation(0.25f), 0.005f)
        assertEquals(0.776f, Ease.HELD.getInterpolation(0.5f), 0.005f)
        assertEquals(0.960f, Ease.HELD.getInterpolation(0.75f), 0.005f)
    }
}
