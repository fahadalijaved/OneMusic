package com.fahadali.onemusic.engine.lyrics

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Test

/** The page draws a line while a worker lays it out: both may be the first to ask where its words are. */
class LyricLineThreadsTest {

    private fun line(n: Int): LyricLine {
        val words = "Jaaoonga kahaan main to hoon yahaan".split(' ')
        return LyricLine(
            timeMs = n * 1000L, text = words.joinToString(" "),
            words = words.mapIndexed { i, word -> LyricWord(n * 1000L + i * 2000L, n * 1000L + (i + 1) * 2000L, word) },
        )
    }

    /** Whole songs of fresh lines, walked by two threads side by side: over and over they come to a line at the same moment. */
    @Test
    fun `two threads that ask first at the same time both get the words' places`() {
        val both = Executors.newFixedThreadPool(2)
        try {
            repeat(ROUNDS) { round ->
                val song = List(LINES) { line(it) }
                val waiting = AtomicInteger(2)
                val walk = Callable {
                    waiting.decrementAndGet()
                    // Not a barrier: waking from one takes longer than all of a line's sums.
                    while (waiting.get() > 0) Thread.onSpinWait()
                    song.sumOf { it.wordSpans.size + it.sweepSpans.size + it.growingWords.size + it.animatesUntilMs % 7 }
                }
                val (first, second) = listOf(both.submit(walk), both.submit(walk)).map { it.get() }
                assertEquals("round $round", first, second)
            }
        } finally {
            both.shutdownNow()
        }
    }

    private companion object {
        const val ROUNDS = 200
        const val LINES = 400
    }
}
