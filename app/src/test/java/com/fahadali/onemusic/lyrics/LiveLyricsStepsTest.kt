package com.fahadali.onemusic.lyrics

import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricWord
import com.fahadali.onemusic.lyrics.LiveLyricsSteps.LEAST_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveLyricsStepsTest {

    private fun line(at: Long, text: String) = LyricLine(at, text)

    @Test
    fun `a short line stays whole`() {
        val steps = LiveLyricsSteps.of(listOf(line(0, "Hello there"), line(4_000, "Again")))
        assertEquals(listOf("Hello there", "Again", null), steps.map { it.piece })
        assertEquals(listOf("Again"), steps[0].after)
    }

    @Test
    fun `a long line runs through in pieces that fit, in order, all words kept`() {
        val text = "Somewhere over the quiet hills the evening light is falling down"
        val steps = LiveLyricsSteps.of(listOf(line(1_000, text), line(9_000, "Next")))
        val pieces = steps.filter { it.line == text }
        assertEquals(text, pieces.joinToString(" ") { it.piece!! })
        assertTrue(pieces.map { it.piece }.toString(), pieces.all { LiveLyricsSteps.width(it.piece!!) <= LiveLyricsSteps.ROOM })
        assertTrue(pieces.zipWithNext().all { (a, b) -> b.atMs - a.atMs >= LEAST_MS })
        assertEquals(1_000L, pieces.first().atMs)
        assertTrue(pieces.last().atMs < 9_000)
    }

    @Test
    fun `a fast line gets fewer, longer pieces`() {
        val text = "Somewhere over the quiet hills the evening light is falling down"
        val pieces = LiveLyricsSteps.of(listOf(line(0, text), line(1_500, "Next"))).filter { it.line == text }
        assertEquals(2, pieces.size)
        assertEquals(text, pieces.joinToString(" ") { it.piece!! })
        assertTrue(pieces.last().atMs + LEAST_MS <= 1_500)
    }

    @Test
    fun `words with their own times decide when a piece comes`() {
        val words = listOf("Somewhere" to 0L, "over" to 700L, "the" to 5_000L, "calm" to 5_200L, "hills" to 5_600L)
        val text = words.joinToString(" ") { it.first }
        val sung = LyricLine(0, text, words.mapIndexed { i, (w, at) -> LyricWord(at, words.getOrNull(i + 1)?.second ?: 6_500L, w) })
        val pieces = LiveLyricsSteps.of(listOf(sung, line(8_000, "Next"))).filter { it.line == text }
        assertEquals(listOf("Somewhere over", "the calm hills"), pieces.map { it.piece })
        assertEquals(5_000L, pieces[1].atMs)
    }

    @Test
    fun `the start and long pauses have no words, short ones keep the line`() {
        val steps = LiveLyricsSteps.of(listOf(line(5_000, "One"), line(8_000, ""), line(20_000, "Two"), line(23_000, ""), line(24_000, "Three")))
        assertEquals(listOf(null, "One", LiveLyricsSteps.REST, "Two", "Three", null), steps.map { it.piece })
        assertEquals("what comes after the pause stands under it", "Two", steps[2].after.first())
        assertEquals(listOf(0L, 5_000L, 8_000L, 20_000L, 24_000L), steps.map { it.atMs }.dropLast(1))
        assertEquals(listOf("One", "Two"), steps[0].after)
    }

    @Test
    fun `the rows only move up, each stays as it was made`() {
        val short = "Hello there my old friend"
        val long = "Somewhere over the quiet hills the evening light is falling down"
        val steps = LiveLyricsSteps.of(listOf(line(0, short), line(4_000, long), line(14_000, ""), line(20_000, "Again"), line(23_000, "The end")))
        val rows = listOf(short, "Somewhere over the quiet", "hills the evening", "light is falling down", "Again", "The end")
        assertEquals("no word alone at the end", rows, steps.filter { it.piece != null && it.row != LiveLyricsSteps.REST_ROW }.map { it.row }.distinct())
        for (step in steps.filter { it.row in rows }) {
            assertEquals(rows.drop(rows.indexOf(step.row) + 1).take(LiveLyricsSteps.UNDER), step.after)
            assertTrue("$step", step.piece!! in step.row)
        }
        assertEquals("a pause leaves what is under it where it was", listOf("Again", "The end"), steps.single { it.row == LiveLyricsSteps.REST_ROW }.after)
    }

    @Test
    fun `a long line breaks where the singer breathes`() {
        fun rows(text: String) = LiveLyricsSteps.of(listOf(line(0, text), line(9_000, "x"))).filter { it.line == text }.map { it.row }.distinct()
        assertEquals(listOf("I'm walking slow,", "and I want something to keep"), rows("I'm walking slow, and I want something to keep"))
        assertEquals(listOf("And when you hear a whisper,", "will you come"), rows("And when you hear a whisper, will you come"))
        assertTrue("not for one small word", rows("Oh, the river knows the way we came around").let { it.size == 2 && it[0].startsWith("Oh, the river") })
        assertEquals("no small word at a row's end", listOf("Sing me the words", "that nobody knows out here"), rows("Sing me the words that nobody knows out here"))
        assertEquals("three rows breathe too", listOf("I have walked along the river,", "I have waited for the evening,", "and the light was gone"), rows("I have walked along the river, I have waited for the evening, and the light was gone"))
        assertEquals("nor where it would not fit", 3, rows("No, never, I have walked along the river in the evening until the light was gone").size)
        assertEquals("whole where it fits", 1, rows("This may be the last, my friend").size)
    }

    @Test
    fun `steps come in order however fast a line is`() {
        val text = "Somewhere over the quiet hills the evening light is falling down and all the birds have gone to sleep"
        for (lasts in 100L..12_000L step 100L) {
            val steps = LiveLyricsSteps.of(listOf(line(1_000, text), line(1_000 + lasts, "Next"), line(20_000, "Last")))
            assertTrue("$lasts: ${steps.map { it.atMs }}", steps.zipWithNext().all { (a, b) -> a.atMs < b.atMs })
            assertEquals(text, steps.filter { it.line == text }.joinToString(" ") { it.piece!! })
            assertEquals(text, steps.filter { it.line == text }.map { it.row }.distinct().joinToString(" "))
        }
    }

    @Test
    fun `a line with only a note on it is a pause`() {
        val steps = LiveLyricsSteps.of(listOf(line(0, "♪"), line(5_000, "One"), line(8_000, "♪ ♪"), line(9_000, "Two"), line(12_000, "♪"), line(30_000, "Three")), whole = true)
        assertEquals(listOf(null, "One", "Two", LiveLyricsSteps.REST, "Three", null), steps.map { it.piece })
    }

    @Test
    fun `wide scripts take twice the room, and break without spaces`() {
        val text = "夜空に浮かぶ星を数えて君を待つ"
        val pieces = LiveLyricsSteps.of(listOf(line(0, text), line(9_000, "x"))).filter { it.line == text }.map { it.piece!! }
        assertTrue(pieces.toString(), pieces.size >= 2)
        assertEquals(text, pieces.joinToString(""))
    }

    @Test
    fun `the step at a moment is the last one begun`() {
        val steps = LiveLyricsSteps.of(listOf(line(1_000, "One"), line(3_000, "Two"), line(5_000, "Three")))
        assertEquals(null, steps[LiveLyricsSteps.at(steps, 0)].piece)
        assertEquals("One", steps[LiveLyricsSteps.at(steps, 1_000)].piece)
        assertEquals("One", steps[LiveLyricsSteps.at(steps, 2_999)].piece)
        assertEquals("Three", steps[LiveLyricsSteps.at(steps, 6_000)].piece)
        assertEquals("the song goes on without words", null, steps[LiveLyricsSteps.at(steps, 60_000)].piece)
        assertEquals(0, LiveLyricsSteps.at(steps, -500))
    }

    @Test
    fun `no lyrics, no steps`() = assertTrue(LiveLyricsSteps.of(listOf(line(0, " "))).isEmpty())
}
