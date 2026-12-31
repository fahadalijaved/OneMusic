package com.fahadali.onemusic.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The share video's clock: picked lines become stretches of the song, joined where they run on, held to 60 s. Made-up words. */
class ShareTimelineTest {

    private fun line(start: Long?, end: Long?, text: String = "we fold the paper") = LyricsShareLine(text, null, startMs = start, endMs = end)
    private val gap = LyricsShareLine("", null, isGap = true)

    @Test
    fun `lines that run on from each other play as one take`() {
        val t = ShareTimeline.of(listOf(line(10_000, 12_000), line(12_000, 15_500)))!!
        assertEquals(1, t.segments.size)
        assertEquals(listOf(10_000L, 15_500L), t.segments.single().toList())
        assertEquals(5_500L, t.durationMs)
        assertEquals(listOf(0L to 2_000L, 2_000L to 5_500L), t.windows.map { it.fromMs to it.toMs })
    }

    @Test
    fun `a skip cuts straight to the next stretch`() {
        val t = ShareTimeline.of(listOf(line(10_000, 12_000), gap, line(40_000, 43_000)))!!
        assertEquals(listOf(listOf(10_000L, 12_000L), listOf(40_000L, 43_000L)), t.segments.map { it.toList() })
        assertEquals(listOf(0, 2), t.windows.map { it.line })
        assertEquals(11_000L, t.songMsAt(1_000_000L))
        assertEquals("one second into the second stretch", 41_000L, t.songMsAt(3_000_000L))
        assertEquals("past the end holds the last moment", 43_000L, t.songMsAt(99_000_000L))
    }

    @Test
    fun `the video is held to a minute`() {
        val t = ShareTimeline.of(listOf(line(0, 50_000), gap, line(100_000, 130_000)))!!
        assertEquals(ShareTimeline.MAX_SHARE_MS, t.durationMs)
        assertEquals(listOf(100_000L, 110_000L), t.segments[1].toList())
    }

    @Test
    fun `a stamp glitch shorter than 300 ms is left out`() {
        val t = ShareTimeline.of(listOf(line(5_000, 5_200), line(8_000, 9_000)))!!
        assertEquals(listOf(1), t.windows.map { it.line })
        assertEquals(1_000L, t.durationMs)
    }

    @Test
    fun `untimed lines make no video`() {
        assertNull(ShareTimeline.of(listOf(line(null, null), line(null, null))))
    }
}
