package com.fahadali.onemusic.ui.player.now

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What comes in the cover's place: not over the cover, and without a flash when it is turned round halfway. */
class PlaceFadeTest {

    @Test
    fun theWordsWaitForTheCoverToBeClear() {
        val fade = PlaceFade()
        assertEquals(0f, fade.at(0.8f, coming = true))
        assertTrue(fade.at(0.95f, coming = true) in 0.3f..0.95f)
        assertEquals(1f, fade.at(1f, coming = true))
    }

    @Test
    fun theyLeaveAtOnceAndAreGoneBeforeTheCoverIsBack() {
        val fade = PlaceFade()
        fade.at(1f, coming = true)
        assertTrue(fade.at(0.8f, coming = false) in 0.3f..0.9f)
        assertEquals(0f, fade.at(0.4f, coming = false))
    }

    @Test
    fun turnedRoundTheyNeverGoTheOtherWay() {
        val fade = PlaceFade()
        assertEquals(0f, fade.at(0.7f, coming = true))
        assertEquals("not yet there: nothing shows on the way back", 0f, fade.at(0.7f, coming = false))
        fade.at(1f, coming = true)
        val leaving = fade.at(0.75f, coming = false)
        assertEquals("called back: no darker first", leaving, fade.at(0.76f, coming = true))
    }
}
