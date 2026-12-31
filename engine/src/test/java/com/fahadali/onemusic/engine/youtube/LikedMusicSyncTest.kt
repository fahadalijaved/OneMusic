package com.fahadali.onemusic.engine.youtube

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.OnlineMusic.SongPage
import com.fahadali.onemusic.engine.youtube.innertube.InnertubeParser
import com.fahadali.onemusic.engine.youtube.model.LikeStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The liked-music sync: a liked list longer than one page (or the ten-page cap of other lists) has every id known as liked,
 * without holding the library page open, and a song menu that says nothing about a rating never takes back a known like.
 */
class LikedMusicSyncTest {

    private fun song(id: String) = Song(videoId = id, title = "t", artist = "a", thumbnailUrl = null)

    private fun songs(n: Int, offset: Int): List<Song> = List(n) { song("v${offset + it}") }

    @Before
    fun startClean() = LikeState.clear()

    @After
    fun tearDown() = LikeState.clear()

    @Test
    fun theSyncFollowsContinuationsPastTheTenPageCap() = runTest {
        val pageCount = 12
        val perPage = 100
        val pages = LinkedHashMap<String, SongPage>()
        for (p in 0 until pageCount) {
            pages["page-$p"] = SongPage(songs = songs(perPage, p * perPage), continuation = if (p == pageCount - 1) null else "page-${p + 1}")
        }
        OnlineMusic.syncLikedMusic("page-0") { pages[it] }
        val liked = LikeState.overrides.value
        assertEquals(pageCount * perPage, liked.size)
        assertEquals(pageCount * perPage, liked.values.count { it == LikeStatus.LIKE })
        assertTrue(liked.containsKey("v${pageCount * perPage - 1}"))
    }

    @Test
    fun theSyncStopsWhenAContinuationPointsBackAtAPageAlreadyRead() = runTest {
        val pages = mapOf("t0" to SongPage(songs(3, 0), "t1"), "t1" to SongPage(songs(3, 3), "t0"))
        var calls = 0
        OnlineMusic.syncLikedMusic("t0") { calls++; pages[it] }
        assertEquals(2, calls)
        assertEquals(setOf("v0", "v1", "v2", "v3", "v4", "v5"), LikeState.overrides.value.keys)
    }

    @Test
    fun theSyncStopsWhenTheContinuationRunsDry() = runTest {
        val pages = mapOf("t0" to SongPage(songs(3, 0), "t1"), "t1" to SongPage(songs(3, 3), null))
        var calls = 0
        OnlineMusic.syncLikedMusic("t0") { calls++; pages[it] }
        assertEquals(2, calls)
        assertEquals(setOf("v0", "v1", "v2", "v3", "v4", "v5"), LikeState.overrides.value.keys)
    }

    @Test
    fun noContinuationNoSync() = runTest {
        var calls = 0
        OnlineMusic.syncLikedMusic(null) { calls++; error("never called") }
        assertEquals(0, calls)
        assertTrue(LikeState.overrides.value.isEmpty())
    }

    @Test
    fun theFirstPageIsSeededWhileTheBackgroundSyncIsStillRunning() = runTest {
        val gate = CompletableDeferred<SongPage?>()
        val background = launch { OnlineMusic.syncLikedMusic("t0") { gate.await() } }
        try {
            yield()
            val firstPageIds = setOf("v0", "v1", "v2")
            LikeState.seedLiked(firstPageIds)
            assertEquals(firstPageIds, LikeState.overrides.value.keys)
        } finally {
            if (!gate.isCompleted) gate.complete(SongPage(songs(3, 3), null))
        }
        background.join()
        assertEquals(setOf("v0", "v1", "v2", "v3", "v4", "v5"), LikeState.overrides.value.keys)
    }

    @Test
    fun aFailedContinuationStopsTheSyncKeepingEarlierIds() = runTest {
        val pages = mapOf("t0" to SongPage(songs(3, 0), "t1"))
        OnlineMusic.syncLikedMusic("t0") { if (it == "t1") null else pages[it] }
        assertEquals(setOf("v0", "v1", "v2"), LikeState.overrides.value.keys)
    }

    @Test
    fun cancellingTheSyncStopsFurtherPages() = runTest {
        val pages = mapOf("t0" to SongPage(songs(3, 0), "t1"))
        val reachedSecond = Channel<Unit>(1)
        val job = launch {
            OnlineMusic.syncLikedMusic("t0") {
                if (it == "t1") {
                    reachedSecond.trySend(Unit)
                    yield()
                    SongPage(songs(3, 3), "t2")
                } else {
                    pages[it]
                }
            }
        }
        reachedSecond.receive()
        job.cancel()
        job.join()
        assertEquals(setOf("v0", "v1", "v2"), LikeState.overrides.value.keys)
    }

    @Test
    fun aRowWithoutALikeButtonStatesNoRating() {
        val json = """{"contents":[{"playlistPanelVideoRenderer":{"videoId":"abc123","menu":{"menuRenderer":{"items":[]}}}}]}"""
        assertNull(InnertubeParser.parseSongMenu(Json.parseToJsonElement(json), "abc123")?.likeStatus)
    }

    @Test
    fun aKnownLikeSurvivesAMenuThatSaysNothing() {
        LikeState.set("abc123", LikeStatus.LIKE)
        InnertubeParser.parseSongMenu(
            Json.parseToJsonElement("""{"contents":[{"playlistPanelVideoRenderer":{"videoId":"abc123"}}]}"""),
            "abc123",
        )?.let { LikeState.rememberStated("abc123", it.likeStatus) }
        assertEquals(LikeStatus.LIKE, LikeState.overrides.value["abc123"])
    }

    @Test
    fun aStatedIndifferentRatingDoesNotTakeBackAKnownLike() {
        LikeState.set("abc123", LikeStatus.LIKE)
        LikeState.rememberStated("abc123", LikeStatus.INDIFFERENT)
        assertEquals(LikeStatus.LIKE, LikeState.overrides.value["abc123"])
    }
}
