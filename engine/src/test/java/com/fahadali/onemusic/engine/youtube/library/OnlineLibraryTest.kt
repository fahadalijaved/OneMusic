package com.fahadali.onemusic.engine.youtube.library

import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.account.AccountSummary
import com.fahadali.onemusic.engine.account.YouTubeProfile
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.LikeState
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import com.fahadali.onemusic.engine.youtube.OnlineMusic.SongPage
import com.fahadali.onemusic.engine.youtube.cache.AccountKeys
import com.fahadali.onemusic.engine.youtube.cache.OnlineCache
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.LibraryPage
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class OnlineLibraryTest {

    @get:Rule val folder = TemporaryFolder()

    /** Work the test runs to the end: backgroundScope's is left out of advanceUntilIdle. Cancelled after each test. */
    private val scopes = mutableListOf<CoroutineScope>()

    @After
    fun stopWork() = scopes.forEach { it.cancel() }

    private fun TestScope.work() = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)).also { scopes += it }


    @After
    fun forgetLikes() = LikeState.clear()

    private fun signedIn(login: String, others: List<String> = emptyList()): AccountState.SignedIn {
        val summary = AccountSummary(login, "Name", "", null)
        return AccountState.SignedIn(
            account = summary,
            profile = YouTubeProfile("p-$login", "Name", dataSyncId = "sync-$login"),
            profiles = emptyList(),
            accounts = listOf(summary) + others.map { AccountSummary(it, "Name", "", null) },
        )
    }

    private fun song(id: String) = Song(videoId = id, title = id, artist = "A", thumbnailUrl = null)

    private val firstPage = LibraryPage(
        likedSongs = listOf(song("l1"), song("l2")),
        librarySongs = listOf(song("x1")),
        shelves = listOf(
            HomeShelf(OnlineMusic.PLAYLISTS_SHELF, listOf(ShelfItem("Mine", "", null, null, "VLPLmine"), ShelfItem("Liked", "", null, null, "VLLM"))),
            HomeShelf("Albums", listOf(ShelfItem("First", "", null, null, "MPREb_1"))),
        ),
        likedContinuation = "t1",
    )

    private fun TestScope.cache() = OnlineCache(folder.root, work(), io = StandardTestDispatcher(testScheduler))

    @Test
    fun aLongLibraryShowsItsBeginningFirstAndAfterThatOnlyWhole() = runTest {
        val rest = CompletableDeferred<Unit>()
        val asked = mutableListOf<Boolean>()
        val accounts = MutableStateFlow<AccountState>(signedIn("a"))
        val whole = firstPage.copy(librarySongs = listOf(song("x1"), song("x2")), likedContinuation = null)
        val fetch = LibraryFetchers({ quick ->
            asked += quick
            if (!quick) rest.await()
            Result.success(if (quick) whole.copy(librarySongs = listOf(song("x1")), cut = true) else whole)
        }, { null })
        val library = OnlineLibrary(fetch, cache(), accounts, work())
        library.refresh()
        advanceUntilIdle()
        assertEquals(listOf("x1"), library.state.value.librarySongs.map { it.videoId })
        assertEquals(listOf("l1", "l2"), library.state.value.liked.map { it.videoId })
        rest.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("x1", "x2"), library.state.value.librarySongs.map { it.videoId })
        assertEquals(listOf("PLmine"), library.state.value.playlists.map { it.playlistId })
        library.refresh()
        advanceUntilIdle()
        assertEquals("a refresh never shrinks it", listOf(true, false, false), asked)
        assertEquals(2, cache().library(AccountKeys.of(accounts.value))!!.librarySongs.size)
    }

    @Test
    fun theLikedFirstPageIsPublishedBeforeTheBackgroundSyncEnds() = runTest {
        val gate = CompletableDeferred<SongPage?>()
        val accounts = MutableStateFlow<AccountState>(signedIn("a"))
        val library = OnlineLibrary(LibraryFetchers({ Result.success(firstPage) }, { gate.await() }), cache(), accounts, work())
        library.refresh()
        advanceUntilIdle()
        val first = library.state.value
        assertEquals(listOf("l1", "l2"), first.liked.map { it.videoId })
        assertTrue(first.syncing)
        assertFalse(first.likedComplete)
        assertEquals(listOf("PLmine"), first.playlists.map { it.playlistId })
        assertEquals(listOf("Playlists", "Albums"), first.shelves.map { it.title })

        gate.complete(SongPage(listOf(song("l3"), song("l2")), null))
        advanceUntilIdle()
        val done = library.state.value
        assertEquals(listOf("l1", "l2", "l3"), done.liked.map { it.videoId })
        assertTrue(done.likedComplete)
        assertFalse(done.syncing)
        assertTrue(LikeState.overrides.value.containsKey("l3"))
        assertEquals(3, cache().library(AccountKeys.of(accounts.value))!!.liked.size)
    }

    @Test
    fun aSwitchOfAccountCancelsTheSync() = runTest {
        var asked = 0
        val accounts = MutableStateFlow<AccountState>(signedIn("a", others = listOf("b")))
        val gate = CompletableDeferred<SongPage?>()
        val library = OnlineLibrary(
            LibraryFetchers({ Result.success(firstPage) }, { asked++; if (asked == 1) gate.await() else null }),
            cache(), accounts, work(),
        )
        library.follow()
        advanceUntilIdle()
        assertEquals(1, asked)
        accounts.value = signedIn("b", others = listOf("a"))
        advanceUntilIdle()
        gate.complete(SongPage(listOf(song("from-a")), null))
        advanceUntilIdle()
        val state = library.state.value
        assertEquals(AccountKeys.of(accounts.value), state.account)
        assertFalse(state.liked.any { it.videoId == "from-a" })
    }

    @Test
    fun signingOutForgetsTheKeptCopy() = runTest {
        val accounts = MutableStateFlow<AccountState>(signedIn("a"))
        val noMore = LibraryPage(firstPage.likedSongs, emptyList(), emptyList())
        val library = OnlineLibrary(LibraryFetchers({ Result.success(noMore) }, { null }), cache(), accounts, work())
        library.follow()
        advanceUntilIdle()
        val key = AccountKeys.of(accounts.value)
        assertTrue(File(folder.root, "online-library-$key.json").exists())
        accounts.value = AccountState.SignedOut
        advanceUntilIdle()
        assertFalse(File(folder.root, "online-library-$key.json").exists())
        assertEquals(AccountKeys.ANON, library.state.value.account)
        assertTrue(library.state.value.liked.isEmpty())
    }

    @Test
    fun offlineTheKeptCopyIsShown() = runTest {
        val accounts = MutableStateFlow<AccountState>(signedIn("a"))
        val cache = cache()
        cache.putLibrary(AccountKeys.of(accounts.value), listOf(song("kept")), true, emptyList(), emptyList(), emptyList())
        advanceUntilIdle()
        val library = OnlineLibrary(
            LibraryFetchers({ error("not asked offline") }, { null }), cache, accounts, work(), online = { false },
        )
        library.refresh()
        advanceUntilIdle()
        val state = library.state.value
        assertEquals(listOf("kept"), state.liked.map { it.videoId })
        assertTrue(state.fromCache)
        assertFalse(state.loading)
    }

    @Test
    fun aFailedPullKeepsTheKeptCopyAndSaysSo() = runTest {
        val accounts = MutableStateFlow<AccountState>(signedIn("a"))
        val cache = cache()
        cache.putLibrary(AccountKeys.of(accounts.value), listOf(song("kept")), true, emptyList(), emptyList(), emptyList())
        advanceUntilIdle()
        val library = OnlineLibrary(LibraryFetchers({ Result.failure(IOException("down")) }, { null }), cache, accounts, work())
        library.refresh()
        advanceUntilIdle()
        assertEquals(listOf("kept"), library.state.value.liked.map { it.videoId })
        assertNotNull(library.state.value.failure)
        assertTrue(library.state.value.fromCache)
    }

    @Test
    fun aRefreshNeverShowsFewerLikesThanTheListAlreadyShown() = runTest {
        val accounts = MutableStateFlow<AccountState>(signedIn("a"))
        var pulls = 0
        val gate = CompletableDeferred<SongPage?>()
        val library = OnlineLibrary(
            LibraryFetchers(
                library = { pulls++; Result.success(firstPage.copy(likedSongs = if (pulls == 1) firstPage.likedSongs else listOf(song("new"), song("l1")))) },
                more = { if (pulls == 1) SongPage(listOf(song("l3"), song("l4")), null) else gate.await() },
            ),
            cache(), accounts, work(),
        )
        library.refresh()
        advanceUntilIdle()
        assertEquals(listOf("l1", "l2", "l3", "l4"), library.state.value.liked.map { it.videoId })
        assertTrue(library.state.value.likedComplete)

        // The next pull: its first page comes in at the top, nothing shown goes while the rest is read.
        library.refresh()
        advanceUntilIdle()
        val during = library.state.value
        assertEquals(listOf("new", "l1", "l2", "l3", "l4"), during.liked.map { it.videoId })
        assertTrue(during.syncing)
        assertTrue("still the whole list", during.likedComplete)
        assertTrue(cache().library(AccountKeys.of(accounts.value))!!.liked.size >= 4)

        // Whole: the new list replaces the shown one at once (l2 was un-liked elsewhere).
        gate.complete(SongPage(listOf(song("l3"), song("l4")), null))
        advanceUntilIdle()
        val done = library.state.value
        assertEquals(listOf("new", "l1", "l3", "l4"), done.liked.map { it.videoId })
        assertTrue(done.likedComplete)
        assertFalse(done.syncing)
        assertEquals(4, cache().library(AccountKeys.of(accounts.value))!!.liked.size)
    }

    @Test
    fun theKeptCopyIsNotOverwrittenWithTheFirstPage() = runTest {
        val accounts = MutableStateFlow<AccountState>(signedIn("a"))
        val key = AccountKeys.of(accounts.value)
        val cache = cache()
        val kept = (1..5).map { song("k$it") }
        cache.putLibrary(key, kept, true, emptyList(), emptyList(), emptyList())
        advanceUntilIdle()
        // Every further page fails, even after its retries.
        var asked = 0
        val library = OnlineLibrary(
            LibraryFetchers({ Result.success(firstPage.copy(likedSongs = listOf(song("k1"), song("k2")))) }, { asked++; null }),
            cache, accounts, work(),
        )
        library.refresh()
        advanceUntilIdle()
        assertEquals(1 + LIKED_RETRIES_MS.size, asked)
        assertEquals(kept.map { it.videoId }, library.state.value.liked.map { it.videoId })
        assertFalse(library.state.value.syncing)
        assertEquals(kept.map { it.videoId }, cache.library(key)!!.liked.map { it.videoId })
    }

    @Test
    fun aDroppedPageIsAskedForAgain() = runTest {
        val accounts = MutableStateFlow<AccountState>(signedIn("a"))
        var asked = 0
        val library = OnlineLibrary(
            LibraryFetchers({ Result.success(firstPage) }, { asked++; if (asked == 1) null else SongPage(listOf(song("l3")), null) }),
            cache(), accounts, work(),
        )
        library.refresh()
        advanceUntilIdle()
        assertEquals(2, asked)
        assertEquals(listOf("l1", "l2", "l3"), library.state.value.liked.map { it.videoId })
        assertTrue(library.state.value.likedComplete)
    }

    @Test
    fun signedOutThereIsNothing() = runTest {
        val library = OnlineLibrary(LibraryFetchers({ error("not asked") }, { null }), cache(), MutableStateFlow(AccountState.SignedOut), work())
        library.refresh()
        advanceUntilIdle()
        assertEquals(OnlineLibraryState(), library.state.value)
        assertNull(library.state.value.savedAt)
    }
}
