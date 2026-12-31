package com.fahadali.onemusic.engine.youtube.home

import com.fahadali.onemusic.engine.youtube.model.HomeFeed
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.MoodGenre
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Every case asserts the settled state after the fakes answer (virtual time); never an intermediate value. */
class OnlineHomeTest {

    private fun card(id: String) = ShelfItem(id, "", null, null, id)
    private fun song(id: String) = ShelfItem(id, "", null, id, null)
    private fun shelf(title: String, vararg ids: String) = HomeShelf(title, ids.map(::card))

    private class Kept : HomeSnapshots {
        val stored = HashMap<String, HomeSnapshot>()
        val written = ArrayList<Pair<String, List<HomeShelf>>>()
        override suspend fun read(account: String) = stored[account]
        override fun write(account: String, shelves: List<HomeShelf>, moods: List<MoodGenre>) {
            written += account to shelves
        }
    }

    private class Feed {
        var home: suspend () -> Result<HomeFeed> = { Result.success(HomeFeed(listOf(HomeShelf("Core", listOf(ShelfItem("c1", "", null, null, "c1")))), null)) }
        var recents: suspend () -> Result<HomeShelf?> = { Result.success(null) }
        val supplements = HashMap<String, suspend () -> Result<List<HomeShelf>>>()
        val pages = HashMap<String, Result<HomeFeed>>()
        var moreCalls = 0
        var moods: suspend (MoodGenre) -> Result<List<HomeShelf>> = { Result.success(listOf(HomeShelf(it.title, listOf(ShelfItem("m1", "", null, null, "m1"))))) }
        fun fetchers() = HomeFetchers(
            home = { home() },
            recents = { recents() },
            supplement = { id -> supplements[id]?.invoke() ?: Result.success(emptyList()) },
            more = { token -> moreCalls++; pages[token] ?: Result.failure(IOException("no page")) },
            mood = { moods(it) },
            supplementIds = listOf("s1", "s2"),
        )
    }

    private fun TestScope.home(feed: Feed, kept: Kept = Kept(), account: () -> String = { "anon" }) =
        OnlineHome(feed.fetchers(), kept, this, account, clock = { 42L })

    private val OnlineHome.titles get() = state.value.shelves.map { it.title }

    @Test
    fun aMoodTakesTheFeedsPlaceAndGivesItBack() = runTest {
        val relax = MoodGenre("Relax", "FEmusic_home", "p1")
        val feed = Feed().apply { home = { Result.success(HomeFeed(listOf(shelf("Core", "c1")), null, listOf(relax))) } }
        val home = home(feed)
        home.start()
        advanceUntilIdle()
        assertEquals(listOf(relax), home.state.value.moods)
        home.choose(relax)
        advanceUntilIdle()
        assertEquals(listOf("Relax"), home.state.value.moodShelves?.map { it.title })
        assertEquals("the feed stays behind it", listOf("Core"), home.titles)
        home.choose(null)
        assertNull(home.state.value.moodShelves)
        feed.moods = { Result.failure(IOException("no network")) }
        home.choose(relax)
        advanceUntilIdle()
        assertTrue(home.state.value.moodFailed)
        // Gone from the feed's own moods: the whole feed again.
        feed.home = { Result.success(HomeFeed(listOf(shelf("Core", "c1")), null)) }
        home.refresh()
        advanceUntilIdle()
        assertNull(home.state.value.mood)
    }

    @Test
    fun theKeptPageShowsFirstThenTheNetworkReplacesIt() = runTest {
        val gate = CompletableDeferred<Result<HomeFeed>>()
        val feed = Feed().apply { home = { gate.await() } }
        val kept = Kept().apply { stored["anon"] = HomeSnapshot(listOf(shelf("Kept", "k")), savedAt = 7L) }
        val home = home(feed, kept)
        home.start()
        advanceUntilIdle()
        assertEquals(listOf("Kept"), home.titles)
        assertTrue(home.state.value.fromCache)
        assertEquals(7L, home.state.value.savedAt)
        assertTrue(home.state.value.loading)

        gate.complete(Result.success(HomeFeed(listOf(shelf("Fresh", "f")), null)))
        advanceUntilIdle()
        assertEquals(listOf("Fresh"), home.titles)
        assertFalse(home.state.value.fromCache)
        assertFalse(home.state.value.loading)
        assertEquals(42L, home.state.value.savedAt)
        assertEquals(listOf("anon" to listOf(shelf("Fresh", "f"))), kept.written)
    }

    @Test
    fun aNewerLoadWinsOverAnOlderSlowOne() = runTest {
        val slow = CompletableDeferred<Result<HomeFeed>>()
        var calls = 0
        val feed = Feed().apply {
            home = { if (++calls == 1) slow.await() else Result.success(HomeFeed(listOf(shelf("New", "n")), null)) }
        }
        val home = home(feed)
        home.start()
        advanceUntilIdle()
        home.refresh()
        advanceUntilIdle()
        slow.complete(Result.success(HomeFeed(listOf(shelf("Old", "o")), null)))
        advanceUntilIdle()
        assertEquals(listOf("New"), home.titles)
    }

    @Test
    fun recentsLeadAndReplaceAStaleShelfOfTheSameTitle() = runTest {
        val feed = Feed().apply {
            home = { Result.success(HomeFeed(listOf(shelf("Recents", "stale"), shelf("Core", "c")), null)) }
            recents = { Result.success(HomeShelf("Recents", listOf(song("r1")))) }
            supplements["s1"] = { Result.success(listOf(shelf("New releases", "n"))) }
        }
        val home = home(feed)
        home.start()
        advanceUntilIdle()
        assertEquals(listOf("Recents", "Core", "New releases"), home.titles)
        assertEquals("r1", home.state.value.shelves[0].items[0].videoId)
    }

    @Test
    fun supplementsKeepTheirOrderAndRepeatsAreDropped() = runTest {
        val gate = CompletableDeferred<Unit>()
        val feed = Feed().apply {
            home = { Result.success(HomeFeed(listOf(shelf("Core", "a", "b")), null)) }
            supplements["s1"] = { gate.await(); Result.success(listOf(shelf("First", "a", "x", "y"))) }
            supplements["s2"] = { Result.success(listOf(shelf("core", "z"), shelf("Second", "q"))) }
        }
        val home = home(feed)
        home.start()
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("Core", "First", "Second"), home.titles)
        assertEquals(listOf("x", "y"), home.state.value.shelves[1].items.map { it.browseId })
    }

    @Test
    fun aFailedSupplementDoesNotFailTheFeed() = runTest {
        val feed = Feed().apply {
            supplements["s1"] = { Result.failure(IOException("down")) }
            supplements["s2"] = { throw IOException("thrown") }
            recents = { Result.failure(IOException("down")) }
        }
        val home = home(feed)
        home.start()
        advanceUntilIdle()
        assertEquals(listOf("Core"), home.titles)
        assertNull(home.state.value.failure)
    }

    @Test
    fun aFailureWithAKeptPageKeepsItAndSaysSo() = runTest {
        val feed = Feed().apply { home = { Result.failure(IOException("offline")) } }
        val kept = Kept().apply { stored["anon"] = HomeSnapshot(listOf(shelf("Kept", "k")), savedAt = 7L) }
        val home = home(feed, kept)
        home.start()
        advanceUntilIdle()
        assertEquals(listOf("Kept"), home.titles)
        assertTrue(home.state.value.fromCache)
        assertNotNull(home.state.value.failure)
        assertFalse(home.state.value.loading)
        assertTrue(kept.written.isEmpty())
    }

    @Test
    fun aPageThatAddsNothingStopsPaging() = runTest {
        val feed = Feed().apply {
            home = { Result.success(HomeFeed(listOf(shelf("Core", "a")), "t1")) }
            pages["t1"] = Result.success(HomeFeed(listOf(shelf("More", "b")), "t2"))
            pages["t2"] = Result.success(HomeFeed(listOf(shelf("Again", "a", "b")), "t3"))
        }
        val home = home(feed)
        home.start()
        advanceUntilIdle()
        assertTrue(home.state.value.canLoadMore)
        home.loadMore()
        advanceUntilIdle()
        assertEquals(listOf("Core", "More"), home.titles)
        assertTrue(home.state.value.canLoadMore)
        home.loadMore()
        advanceUntilIdle()
        assertFalse(home.state.value.canLoadMore)
        home.loadMore()
        advanceUntilIdle()
        assertEquals(2, feed.moreCalls)
    }

    @Test
    fun aFailedPageIsAskedForAgainOnlyByTryAgain() = runTest {
        val feed = Feed().apply {
            home = { Result.success(HomeFeed(listOf(shelf("Core", "a")), "t1")) }
        }
        val home = home(feed)
        home.start()
        advanceUntilIdle()
        home.loadMore()
        advanceUntilIdle()
        assertEquals(1, feed.moreCalls)
        assertTrue(home.state.value.moreFailed)
        // The list's end on screen again and again: no new request.
        repeat(5) {
            home.loadMore()
            advanceUntilIdle()
        }
        assertEquals(1, feed.moreCalls)
        // Try again asks once; it works this time.
        feed.pages["t1"] = Result.success(HomeFeed(listOf(shelf("More", "b")), null))
        home.loadMore(retry = true)
        advanceUntilIdle()
        assertEquals(2, feed.moreCalls)
        assertFalse(home.state.value.moreFailed)
        assertEquals(listOf("Core", "More"), home.titles)
    }

    @Test
    fun aRepeatingTokenStopsPaging() = runTest {
        val feed = Feed().apply {
            home = { Result.success(HomeFeed(listOf(shelf("Core", "a")), "t1")) }
            pages["t1"] = Result.success(HomeFeed(listOf(shelf("More", "b")), "t1"))
        }
        val home = home(feed)
        home.start()
        advanceUntilIdle()
        home.loadMore()
        advanceUntilIdle()
        assertEquals(listOf("Core", "More"), home.titles)
        assertFalse(home.state.value.canLoadMore)
    }

    @Test
    fun refreshingRecentsTouchesOnlyTheLeadShelf() = runTest {
        var recentsCalls = 0
        var homeCalls = 0
        val feed = Feed().apply {
            home = { homeCalls++; Result.success(HomeFeed(listOf(shelf("Core", "a")), null)) }
            recents = { recentsCalls++; Result.success(HomeShelf("Recents", listOf(song("r$recentsCalls")))) }
        }
        val home = home(feed)
        home.start()
        advanceUntilIdle()
        home.refreshRecents()
        advanceUntilIdle()
        assertEquals(1, homeCalls)
        assertEquals(listOf("Recents", "Core"), home.titles)
        assertEquals("r2", home.state.value.shelves[0].items[0].videoId)
    }

    @Test
    fun startIsANoOpOnceLoadedAndASwitchOfAccountLoadsAgain() = runTest {
        var homeCalls = 0
        var account = "a1"
        val feed = Feed().apply { home = { homeCalls++; Result.success(HomeFeed(listOf(shelf("Core $homeCalls", "c")), null)) } }
        val kept = Kept().apply { stored["a2"] = HomeSnapshot(listOf(shelf("Kept for a2", "k")), 1L) }
        val home = home(feed, kept) { account }
        home.start()
        advanceUntilIdle()
        home.start()
        advanceUntilIdle()
        assertEquals(1, homeCalls)
        account = "a2"
        val gate = CompletableDeferred<Result<HomeFeed>>()
        feed.home = { gate.await() }
        home.start()
        advanceUntilIdle()
        assertEquals(listOf("Kept for a2"), home.titles)
        gate.complete(Result.success(HomeFeed(listOf(shelf("Fresh a2", "f")), null)))
        advanceUntilIdle()
        assertEquals(listOf("Fresh a2"), home.titles)
        assertEquals("a2", kept.written.last().first)
    }
}
