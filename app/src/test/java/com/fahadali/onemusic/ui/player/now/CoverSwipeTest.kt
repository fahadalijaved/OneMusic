package com.fahadali.onemusic.ui.player.now

import org.junit.Assert.assertEquals
import org.junit.Test

/** Where a swipe on the cover goes on to, and how soon: a pager's own rules. */
class CoverSwipeTest {

    private val flick = 150f

    @Test
    fun letGoSlowlyTheNearerPageWins() {
        assertEquals(1, CoverSwipe.toward(-0.6f, 0f, flick))
        assertEquals(-1, CoverSwipe.toward(0.6f, 0f, flick))
        assertEquals(0, CoverSwipe.toward(-0.4f, -100f, flick))
        assertEquals(0, CoverSwipe.toward(0.4f, 100f, flick))
    }

    @Test
    fun aFlickGoesTheWayItPoints() {
        assertEquals(1, CoverSwipe.toward(-0.1f, -800f, flick))
        assertEquals(-1, CoverSwipe.toward(0.1f, 800f, flick))
        assertEquals("flicked back it stays", 0, CoverSwipe.toward(-0.7f, 800f, flick))
        assertEquals(0, CoverSwipe.toward(0.7f, -800f, flick))
    }

    @Test
    fun theLastBitOfTheWayTakesNoLongerThanTheRest() {
        assertEquals(0, CoverSwipe.settleMs(0f, 450))
        assertEquals("half an inch", 149, CoverSwipe.settleMs(225f, 450))
        assertEquals("an inch or more", 298, CoverSwipe.settleMs(450f, 450))
        assertEquals(298, CoverSwipe.settleMs(1_100f, 450))
    }
}
