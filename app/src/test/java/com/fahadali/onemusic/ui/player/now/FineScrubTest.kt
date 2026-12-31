package com.fahadali.onemusic.ui.player.now

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FineScrubTest {

    @Test
    fun `on the bar the song follows the finger`() {
        val scrub = FineScrub().apply { start(200, 1000) }
        assertEquals(200, scrub.move(200))
        assertEquals(640, scrub.move(640))
        assertFalse(scrub.lift(FineScrub.HALF_DP))
    }

    @Test
    fun `lifted, a move goes half and then a quarter as far, from where it was`() {
        val scrub = FineScrub().apply { start(500, 1000) }
        assertTrue(scrub.lift(FineScrub.HALF_DP + 1))
        assertEquals("the lift itself moves nothing", 500, scrub.move(500))
        assertEquals(550, scrub.move(600))
        assertTrue(scrub.lift(FineScrub.QUARTER_DP + 1))
        assertEquals(FineScrub.Rate.QUARTER, scrub.rate)
        assertEquals(550, scrub.move(600))
        assertEquals(560, scrub.move(640))
    }

    @Test
    fun `back on the bar the song keeps its place and moves at full speed again`() {
        val scrub = FineScrub().apply { start(500, 1000) }
        scrub.lift(200f)
        scrub.move(900)
        assertTrue(scrub.lift(0f))
        assertEquals(600, scrub.move(900))
        assertEquals(610, scrub.move(910))
    }

    @Test
    fun `it stops at the song's ends`() {
        val scrub = FineScrub().apply { start(900, 1000) }
        scrub.lift(200f)
        assertEquals(1000, scrub.move(5000))
        assertEquals(0, FineScrub().apply { start(10, 1000) }.move(-50))
    }

    @Test
    fun `the rates begin twenty and eighty dp over the bar`() {
        val scrub = FineScrub().apply { start(0, 1000) }
        assertFalse(scrub.lift(20f))
        assertTrue(scrub.lift(21f))
        assertEquals(FineScrub.Rate.HALF, scrub.rate)
        assertFalse(scrub.lift(80f))
        assertTrue(scrub.lift(81f))
        assertEquals(FineScrub.Rate.QUARTER, scrub.rate)
        assertTrue(scrub.lift(19f))
        assertEquals(FineScrub.Rate.FULL, scrub.rate)
    }
}
