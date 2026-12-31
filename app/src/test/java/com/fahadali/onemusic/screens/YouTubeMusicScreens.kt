package com.fahadali.onemusic.screens

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.ui.browse.BrowsePageFragment
import com.fahadali.onemusic.ui.shelf.PageItem
import com.fahadali.onemusic.ui.shelf.ShelfPageAdapter
import androidx.test.core.app.ActivityScenario
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.account.FakeAccounts
import com.fahadali.onemusic.ui.browse.BrowseKind
import com.fahadali.onemusic.ui.shelf.CardKind
import com.fahadali.onemusic.ui.shelf.CarouselRowHolder
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.shell.MainTab
import com.fahadali.onemusic.screens.OnlineFakes.Feed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/** The YouTube Music tab in each of its states, the card menu, Show all and the Explore tab; shared by the picture classes. */
object YouTubeMusicScreens {

    private fun ytm(name: String, setUp: () -> Unit, then: (MainActivity) -> Unit = {}) {
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare()
        setUp()
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(500)
                a.selectTab(MainTab.YOUTUBE_MUSIC)
                Screens.settle(1500)
                assertEquals(MainTab.YOUTUBE_MUSIC, a.currentTab)
                then(a)
                println("SCREENS $name: ${Screens.texts(a.window.decorView)}")
                Screens.shot(a, name)
            }
        }
    }

    fun signedIn() = ytm("ytm-signed-in", { OnlineFakes.install(account = FakeAccounts.signedIn()) })

    /** A mood chosen: its shelves in the feed's place; the chip again gives the feed back. */
    fun mood() = ytm("ytm-mood", { OnlineFakes.install(account = FakeAccounts.signedIn()) }) { a ->
        val feed = Screens.texts(shelvesList(a))
        fun chip() = shelvesList(a).let { list ->
            val found = ArrayList<View>()
            list.findViewsWithText(found, "Focus", View.FIND_VIEWS_WITH_TEXT)
            found.single()
        }
        chip().performClick()
        Screens.settle(800)
        assertTrue("the chip is the chosen one", chip().isSelected)
        assertTrue("another feed shows", Screens.texts(shelvesList(a)) != feed)
        chip().performClick()
        Screens.settle(800)
        assertEquals(feed, Screens.texts(shelvesList(a)))
        chip().performClick()
        Screens.settle(800)
    }

    /** Scrolled down to the cards: square covers, round artists, 16:9 videos. */
    fun shelves() = ytm("ytm-shelves", { OnlineFakes.install(account = FakeAccounts.signedIn()) }) { a -> scrollTo(a, "Mixed for you") }

    /** Two short song shelves (one song, two songs) above the full ones: each only as high as its rows. */
    fun shortShelves() = ytm("ytm-short-shelves", {
        OnlineFakes.install(account = FakeAccounts.signedIn(), feedShelves = OnlineFakes.shortShelves())
    }) { a -> scrollTo(a, "Trending") }

    fun signedOut() = ytm("ytm-signed-out", { OnlineFakes.install(account = AccountState.SignedOut) })

    fun loading() = ytm("ytm-loading", { OnlineFakes.install(Feed.HANGS, account = FakeAccounts.signedIn()) })

    fun loadingCache() = ytm("ytm-loading-cache", {
        OnlineFakes.install(Feed.HANGS, kept = OnlineFakes.shelves(), account = FakeAccounts.signedIn())
    })

    fun offlineCache() = ytm("ytm-offline-cache", {
        OnlineFakes.install(Feed.FAILS, kept = OnlineFakes.shelves(), account = FakeAccounts.signedIn(), offline = true)
    })

    fun offline() = ytm("ytm-offline", { OnlineFakes.install(Feed.FAILS, account = FakeAccounts.signedIn(), offline = true) })

    // Offline (D1 chunk c).

    /**
     * Offline with the feed kept: Ready offline first (an album downloaded whole, songs played lately that play offline), then the
     * kept shelves with what needs the network dimmed.
     */
    fun offlineReady() = ytm("ytm_offline_ready", {
        OnlineFakes.install(Feed.FAILS, kept = OnlineFakes.shelves(), account = FakeAccounts.signedIn(), offline = true)
        val ids = (1..6).map { "vid%08d".format(it) }
        val album = com.fahadali.onemusic.engine.download.DownloadCollection(
            "MPREb_fake00001", "Harbour Lights", "Marlow Fen", "https://lh3.googleusercontent.com/fake-album-1=w226-h226",
            com.fahadali.onemusic.engine.download.DownloadCollection.KIND_ALBUM, songIds = ids.take(2), addedAt = 2,
        )
        fun done(id: String) = com.fahadali.onemusic.engine.download.DownloadedSong(
            com.fahadali.onemusic.engine.download.SongMeta(id, "Song", "Marlow Fen"), uri = "file:///s/$id.m4a", mime = "audio/mp4", sizeBytes = 5_000_000,
        )
        val snapshot = com.fahadali.onemusic.engine.download.DownloadSnapshot(
            songs = (ids.take(2) + ids[3]).associateWith(::done), collections = mapOf(album.id to album), loaded = true,
        )
        DownloadsScreens.install(DownloadsScreens.FakePort(snapshot))
        val quick = OnlineFakes.shelves().first().items
        fun song(i: Int) = com.fahadali.onemusic.engine.model.Song(quick[i].videoId!!, quick[i].title, (quick[i].subtitle ?: "").substringBefore(" •"), quick[i].thumbnailUrl)
        OfflineFakes.install(cached = listOf(song(5)), recent = listOf(song(3), song(5), song(0)))
    })

    /** Offline with nothing kept and nothing on the phone: "You're offline" with Go to Downloads. */
    fun offlineEmpty() = ytm("ytm_offline_empty", { OnlineFakes.install(Feed.FAILS, account = FakeAccounts.signedIn(), offline = true) })

    /** Offline mode on with nothing kept: the empty state with Turn off Offline mode, "Offline mode" under the app's name. */
    fun offlineMode() = ytm("ytm_offline_mode", {
        OnlineFakes.install(Feed.FAILS, account = FakeAccounts.signedIn(), offline = true)
        val graph = Screens.app().graph
        graph.device[com.fahadali.onemusic.engine.settings.DeviceKeys.OFFLINE_MODE] = true
        Screens.settle(300)
        graph.runtime[com.fahadali.onemusic.engine.runtime.OFFLINE_REASON] = com.fahadali.onemusic.engine.runtime.OfflineReason.OFFLINE_MODE
        graph.runtime[com.fahadali.onemusic.engine.runtime.NETWORK_STATE] = com.fahadali.onemusic.engine.runtime.NetworkState.OFFLINE
    })

    /** The Downloads tab, turned on in Manage tabs. */
    fun downloadsTab() = ShellScreens.main("downloads_tab", MainTab.DOWNLOADS, seed = {
        DownloadsScreens.install(DownloadsScreens.donePort())
        val settings = Screens.app().graph.settings
        settings[Keys.TAB_ORDER] = MainTab.entries.map { it.id }
        settings[Keys.HIDDEN_TABS] = emptyList()
    })

    /** Manage tabs with the Downloads row (off until turned on). */
    fun manageTabsDownloads() = ShellScreens.manageTabs("manage_tabs_downloads")

    fun error() = ytm("ytm-error", { OnlineFakes.install(Feed.FAILS, account = FakeAccounts.signedIn()) })

    fun empty() = ytm("ytm-empty", { OnlineFakes.install(Feed.EMPTY, account = FakeAccounts.signedIn()) })

    fun expired() = ytm("ytm-expired", { OnlineFakes.install(account = FakeAccounts.expired()) })

    /** A card long-pressed: its menu. */
    fun cardMenu() = ytm("ytm-card-menu", { OnlineFakes.install(account = FakeAccounts.signedIn()) }) { a ->
        scrollTo(a, "Mixed for you")
        val card = firstSquareCard(a)
        assertTrue("a card takes the long press", card.performLongClick())
        Screens.settle(600)
    }

    /** Show all of the albums shelf: every card in a grid. */
    fun showAll() {
        Screens.watchdog("show-all-${Screens.mode()}")
        Screens.prepare()
        OnlineFakes.install(account = FakeAccounts.signedIn())
        Pages.on<BrowsePageFragment>(BrowsePageFragment.page(BrowseKind.SHELF, "Albums for you")) { a, page ->
            Screens.systemBars(a)
            Screens.settle(1500)
            println("SCREENS show-all: ${Screens.texts(page.requireView())}")
            Screens.shot(a, "show-all")
        }
    }

    /** The Explore tab, turned on in Manage tabs, filled. */
    fun exploreTab() = ShellScreens.main("main-explore-tab", MainTab.EXPLORE, seed = {
        OnlineFakes.install(account = FakeAccounts.signedIn())
        // Explore's own blocks: new releases, the Charts block, trending videos, the moods.
        OnlinePageScreens.installExplore()
        val settings = Screens.app().graph.settings
        settings[Keys.TAB_ORDER] = MainTab.entries.map { it.id }
        settings[Keys.HIDDEN_TABS] = emptyList()
    })

    private fun shelvesList(a: MainActivity): RecyclerView {
        val page = a.supportFragmentManager.fragments.first { it.view?.findViewById<View>(R.id.shelves_list) != null }
        return page.requireView().findViewById(R.id.shelves_list)
    }

    /** The bar collapsed and the page scrolled to the shelf [title]. */
    private fun scrollTo(a: MainActivity, title: String) {
        val list = shelvesList(a)
        val adapter = list.adapter as ShelfPageAdapter
        val at = adapter.currentList.indexOfFirst { it is PageItem.Header && it.title == title }
        assertTrue("the shelf $title is on the page", at >= 0)
        (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(at, 0)
        Screens.settle(800)
    }

    /** The first square card on the YouTube Music page. */
    private fun firstSquareCard(a: MainActivity): View {
        val list = shelvesList(a)
        for (i in 0 until list.childCount) {
            val holder = list.getChildViewHolder(list.getChildAt(i)) as? CarouselRowHolder ?: continue
            if (holder.kind != CardKind.SQUARE) continue
            val row = holder.list
            if (row.childCount > 0) return (row.getChildAt(0) as ViewGroup)
        }
        error("no square card on screen")
    }
}
