package com.fahadali.onemusic.ui.player.queue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs

/** The columns of the mark of the song playing now. */
class PlayingDotsTest {

    private fun PlayingDots.heights() = List(PlayingDots.COLUMNS, ::height)
    private fun PlayingDots.column(column: Int, playing: Boolean) = List(PlayingDots.HIGHEST) { alpha(column, it, playing) }

    @Test
    fun aColumnMovesOneDotAtATimeAndNeverHigherThanFive() {
        val dots = PlayingDots(Random(7))
        val seen = HashSet<Int>()
        repeat(500) {
            val before = dots.heights()
            dots.step(playing = true)
            dots.heights().forEachIndexed { i, height ->
                assertTrue(abs(height - before[i]) <= 1)
                assertTrue(height in 0..PlayingDots.HIGHEST)
                seen += height
            }
        }
        assertEquals((0..PlayingDots.HIGHEST).toSet(), seen)
    }

    @Test
    fun pausedItSettlesToThreeDotsInALine() {
        val dots = PlayingDots(Random(7))
        repeat(40) { dots.step(playing = true) }
        var steps = 0
        while (!dots.atRest) {
            dots.step(playing = false)
            assertTrue(++steps <= 3)
        }
        repeat(PlayingDots.COLUMNS) { assertEquals(listOf(0, 0, 255, 0, 0), dots.column(it, playing = false)) }
    }

    @Test
    fun aFallingColumnFadesTowardItsTop() {
        val dots = PlayingDots(Random(7))
        var fell = false
        repeat(200) {
            val before = dots.heights()
            dots.step(playing = true)
            for (i in 0 until PlayingDots.COLUMNS) {
                val drawn = dots.column(i, playing = true).take(dots.height(i))
                assertEquals(drawn.sortedDescending(), drawn)
                if (dots.height(i) > before[i]) assertTrue(drawn.all { it == 255 })
                if (dots.height(i) < before[i] && dots.height(i) > 1) {
                    fell = true
                    assertTrue(drawn.last() < 255)
                }
            }
        }
        assertTrue(fell)
    }

    @Test
    fun withAnimationsOffItIsAStillPictureThatSaysWhich() {
        val dots = PlayingDots()
        dots.stand(playing = true)
        assertEquals(listOf(2, 5, 3), dots.heights())
        dots.stand(playing = false)
        assertTrue(dots.atRest)
    }
}
