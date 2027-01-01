package com.fahadali.onemusic.engine.youtube.pages

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.OnlineMusic.SongPage
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A page's fill-in rides out a dropped continuation request, merges by entry and stops when a page adds nothing. */
class FillInRetryTest {

    private fun song(id: String, set: String? = null) = Song(videoId = id, title = id, artist = "A", thumbnailUrl = null, setVideoId = set)

    @Test
    fun aPageThatFailsTwiceIsFetchedOnTheThirdTry() = runTest {
        var tries = 0
        val page = retryingOrNull(longArrayOf(2_000L, 5_000L, 15_000L)) { if (++tries < 3) null else "page" }
        assertEquals("page", page)
        assertEquals(3, tries)
        assertEquals(7_000L, currentTime)
    }

    @Test
    fun aPageThatNeverComesGivesUpAfterTheLastWait() = runTest {
        var tries = 0
        assertNull(retryingOrNull(longArrayOf(2_000L, 5_000L)) { tries++; null })
        assertEquals(3, tries)
    }

    @Test
    fun aPageThatComesAtOnceIsNotWaitedOn() = runTest {
        assertEquals("page", retryingOrNull(longArrayOf(2_000L)) { "page" })
        assertEquals(0L, currentTime)
    }

    @Test
    fun theFillInWaitsForTheFirstPageToShowThenMergesByEntry() = runTest {
        val pages = mapOf(
            "t1" to SongPage(listOf(song("b"), song("a", "s2"), song("c")), "t2"),
            "t2" to SongPage(listOf(song("d")), null),
        )
        val first = FilledPage(listOf(song("a", "s1"), song("b")), continuation = "t1")
        val grown = fillIn(first, "cover", { pages[it] }).toList()
        assertEquals(FILL_IN_START_DELAY_MS, currentTime)
        assertEquals(2, grown.size)
        assertEquals(listOf("a", "b", "a", "c", "d"), grown.last().songs.map { it.videoId })
        assertEquals("cover", grown.last().songs.last().thumbnailUrl)
        assertNull(grown.last().continuation)
    }

    @Test
    fun aPageThatAddsNothingEndsTheWalk() = runTest {
        var calls = 0
        val first = FilledPage(listOf(song("a")), continuation = "loop")
        val grown = fillIn(first, null, { calls++; SongPage(listOf(song("a")), "loop") }).toList()
        assertEquals(emptyList<FilledPage>(), grown)
        assertEquals(1, calls)
    }

    @Test
    fun aPageWhoseSongsAreAllGoneDoesNotEndTheWalk() = runTest {
        val pages = mapOf("t1" to SongPage(emptyList(), "t2"), "t2" to SongPage(listOf(song("b")), null))
        val grown = fillIn(FilledPage(listOf(song("a")), continuation = "t1"), null, { pages[it] }).toList()
        assertEquals(listOf("a", "b"), grown.single().songs.map { it.videoId })
    }

    @Test
    fun aFeedOfEmptyPagesEnds() = runTest {
        var calls = 0
        val grown = fillIn(FilledPage(listOf(song("a")), continuation = "t0"), null, { calls++; SongPage(emptyList(), "t$calls") }).toList()
        assertEquals(emptyList<FilledPage>(), grown)
        assertEquals(EMPTY_PAGES, calls)
    }

    @Test
    fun suggestionsGrowApartFromTheSongs() = runTest {
        val first = FilledPage(listOf(song("a")), continuation = "t1")
        val grown = fillIn(first, null, { SongPage(emptyList(), null, suggested = listOf(song("a"), song("s"))) }).toList()
        assertEquals(listOf("s"), grown.single().suggested.map { it.videoId })
        assertEquals(listOf("a"), grown.single().songs.map { it.videoId })
    }

    @Test
    fun noTokenNoWalk() = runTest {
        assertEquals(emptyList<FilledPage>(), fillIn(FilledPage(listOf(song("a"))), null, { error("not asked") }).toList())
        assertEquals(0L, currentTime)
    }
}
