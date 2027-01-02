package com.fahadali.onemusic.ui.youtube

import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.account.AccountSummary
import com.fahadali.onemusic.engine.account.YouTubeProfile
import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.client.PlayerSnapshot
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.youtube.cache.AccountKeys
import com.fahadali.onemusic.engine.youtube.model.HomeFeed
import com.fahadali.onemusic.engine.youtube.home.HomeFetchers
import com.fahadali.onemusic.engine.youtube.home.OnlineHome
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import com.fahadali.onemusic.engine.youtube.model.ShelfLayout
import com.fahadali.onemusic.ui.shelf.PageItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

/**
 * The YouTube Music tab's view model: the feed starts once the account is known (and again for another one), comes back with the
 * network, follows Suggest music videos, and plays songs named after the tab. Only settled states are checked (after
 * [advanceUntilIdle]), never values on the way.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class YouTubeMusicViewModelTest {

    private val main = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(main)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val text = object : YouTubeMusicText {
        override fun showAll(title: String) = "Show all $title"
        override fun moreFor(title: String) = "More for $title"
        override val expired = "Expired"
    }

    private val alex = AccountSummary("a-1", "Alex Rivera", "alex@example.com", null)
    private val sam = AccountSummary("a-2", "Sam Lee", "sam@example.com", null)
    private fun signedIn(who: AccountSummary) =
        AccountState.SignedIn(who, YouTubeProfile("p-${who.accountId}", who.name), emptyList(), listOf(who))

    private val songs = HomeShelf("Quick picks", (1..4).map { ShelfItem("Song $it", "Artist $it", null, "v$it", null) }, layout = ShelfLayout.LIST)
    private val videos = HomeShelf("Music videos", (1..3).map { ShelfItem("Video $it", "Artist", null, "mv$it", null, isVideo = true) }, layout = ShelfLayout.VIDEO)

    /** A test's world: the feed's answers counted, and the flows the view model reads. */
    private inner class World(var fails: Boolean = false, continuation: String? = null) {
        val accounts = MutableStateFlow<AccountState>(AccountState.Restoring)
        val network = MutableStateFlow(NetworkState.UNMETERED)
        val showVideos = MutableStateFlow(true)
        val player = MutableStateFlow(PlayerSnapshot())
        var fetches = 0
        var mores = 0
        var recents = 0
        var played: Pair<Song, QueueSource>? = null
        var playWorks = true

        val home = OnlineHome(
            HomeFetchers(
                home = {
                    fetches++
                    if (fails) Result.failure(IOException("no network in tests")) else Result.success(HomeFeed(listOf(songs, videos), continuation))
                },
                recents = {
                    recents++
                    Result.success(null)
                },
                supplement = { Result.success(emptyList()) },
                more = {
                    mores++
                    Result.success(HomeFeed(emptyList(), null))
                },
                supplementIds = emptyList(),
            ),
            snapshots = null,
            // Not the test's background scope: advanceUntilIdle does not wait for that one.
            scope = CoroutineScope(main + SupervisorJob()),
            accountKey = { AccountKeys.of(accounts.value) },
        )

        val vm = YouTubeMusicViewModel(
            home = home,
            accounts = accounts,
            network = network,
            showVideos = showVideos,
            player = player,
            text = text,
            art = ArtSizes(card = 432, wide = 720, row = 144),
            play = { song, source ->
                played = song to source
                playWorks
            },
            queueTitle = "YouTube Music",
            mapping = main,
        )
    }

    @Test
    fun theFeedWaitsForTheAccountThenStartsOnce() = runTest(main) {
        val w = World()
        advanceUntilIdle()
        assertEquals("not while the stored account is read", 0, w.fetches)
        w.accounts.value = signedIn(alex)
        advanceUntilIdle()
        assertEquals(1, w.fetches)
        // The same account again (a profile list refreshed): no second load.
        w.accounts.value = signedIn(alex).copy(accounts = listOf(alex, sam))
        advanceUntilIdle()
        assertEquals(1, w.fetches)
        assertTrue(w.vm.ui.value!!.items.first() is PageItem.Chips)
    }

    @Test
    fun backOnTheTabAfterAPlayOnlyTheRecentsShelfIsAskedAgain() = runTest(main) {
        val w = World()
        w.accounts.value = signedIn(alex)
        advanceUntilIdle()
        w.vm.onShown()
        advanceUntilIdle()
        val afterLoad = w.recents
        // Shown again with nothing played since: nothing asked.
        w.vm.onShown()
        advanceUntilIdle()
        assertEquals(afterLoad, w.recents)
        // A song played elsewhere, then the tab shown: the recents shelf only.
        w.player.value = PlayerSnapshot(connected = true, current = Song("vplayed0001", "Low Tide", "Marlow Fen", null))
        advanceUntilIdle()
        w.vm.onShown()
        advanceUntilIdle()
        assertEquals(afterLoad + 1, w.recents)
        assertEquals(1, w.fetches)
    }

    @Test
    fun anotherAccountLoadsItsOwnFeed() = runTest(main) {
        val w = World()
        w.accounts.value = signedIn(alex)
        advanceUntilIdle()
        w.accounts.value = signedIn(sam)
        advanceUntilIdle()
        assertEquals(2, w.fetches)
        w.accounts.value = AccountState.SignedOut
        advanceUntilIdle()
        assertEquals(3, w.fetches)
        assertEquals(PageItem.SignIn, w.vm.ui.value!!.items.first())
    }

    @Test
    fun backOnlineAfterAFailureLoadsAgain() = runTest(main) {
        val w = World(fails = true)
        w.network.value = NetworkState.OFFLINE
        w.accounts.value = AccountState.SignedOut
        advanceUntilIdle()
        assertEquals(PageMessage.OFFLINE, w.vm.ui.value!!.message)
        assertEquals(1, w.fetches)
        w.fails = false
        w.network.value = NetworkState.UNMETERED
        advanceUntilIdle()
        assertEquals(2, w.fetches)
        val ui = w.vm.ui.value!!
        assertNull(ui.message)
        assertTrue(ui.items.any { it is PageItem.Shelf })
    }

    @Test
    fun backOnlineWithTheFeedLoadedDoesNotLoadAgain() = runTest(main) {
        val w = World()
        w.accounts.value = AccountState.SignedOut
        advanceUntilIdle()
        w.network.value = NetworkState.OFFLINE
        advanceUntilIdle()
        w.network.value = NetworkState.UNMETERED
        advanceUntilIdle()
        assertEquals(1, w.fetches)
    }

    @Test
    fun showMusicVideosIsFollowed() = runTest(main) {
        val w = World()
        w.accounts.value = AccountState.SignedOut
        advanceUntilIdle()
        fun titles() = w.vm.ui.value!!.items.filterIsInstance<PageItem.Header>().map { it.title }
        assertEquals(listOf("Quick picks", "Music videos"), titles())
        w.showVideos.value = false
        advanceUntilIdle()
        assertEquals(listOf("Quick picks"), titles())
        assertEquals("the switch alone fetches nothing", 1, w.fetches)
    }

    @Test
    fun refreshFetchesAgain() = runTest(main) {
        val w = World()
        w.accounts.value = AccountState.SignedOut
        advanceUntilIdle()
        w.vm.refresh()
        advanceUntilIdle()
        assertEquals(2, w.fetches)
        assertFalse(w.vm.ui.value!!.refreshing)
    }

    @Test
    fun loadMoreOnlyWhenThereIsMore() = runTest(main) {
        val none = World()
        none.accounts.value = AccountState.SignedOut
        advanceUntilIdle()
        none.vm.loadMore()
        advanceUntilIdle()
        assertEquals(0, none.mores)

        val more = World(continuation = "next")
        more.accounts.value = AccountState.SignedOut
        advanceUntilIdle()
        assertTrue(more.vm.ui.value!!.canLoadMore)
        more.vm.loadMore()
        advanceUntilIdle()
        assertEquals(1, more.mores)
        assertFalse("a page that adds nothing ends the feed", more.vm.ui.value!!.canLoadMore)
    }

    @Test
    fun aSongPlaysNamedAfterTheTab() = runTest(main) {
        val w = World()
        advanceUntilIdle()
        val song = Song("v1", "Song 1", "Artist 1", null)
        w.vm.play(song)
        advanceUntilIdle()
        val (playedSong, source) = w.played!!
        assertEquals(song, playedSong)
        assertEquals("YouTube Music", source.title)
        assertEquals(PlaybackSourceType.HOME, source.type)
    }

    @Test
    fun aSongThatWillNotStartIsSaid() = runTest(main) {
        val w = World()
        w.playWorks = false
        advanceUntilIdle()
        w.vm.play(Song("v1", "Song 1", "Artist 1", null))
        advanceUntilIdle()
        assertEquals(YouTubeMusicViewModel.Event.PlayFailed, w.vm.event.first())
    }

    @Test
    fun nowPlayingFollowsThePlayer() = runTest(main) {
        val w = World()
        val song = Song("v2", "Song 2", "Artist 2", null)
        w.player.value = PlayerSnapshot(current = song, playWhenReady = true)
        advanceUntilIdle()
        assertEquals(NowPlaying(song, true), w.vm.nowPlaying.value)
    }
}
