package com.fahadali.onemusic.ui.browse

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.youtube.explore.ChartsPage
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.OnlineFakes
import com.fahadali.onemusic.screens.Pages
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.screens.find
import com.fahadali.onemusic.screens.opened
import com.fahadali.onemusic.ui.shelf.PageItem
import com.fahadali.onemusic.ui.youtube.YouTubeMusicViewModel
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * A page of cards made again (exit check 3): opened from its extras alone, it loads the same page, and Charts comes back on the tab
 * it was left on: the screen recreated, and a fresh view model from the extras and the saved state (as after the process was gone).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class BrowsePageRestoreTest {

    private fun row(n: Int, title: String) = ShelfItem(title, "Marlow Fen", null, "vchart%04d".format(n), null)

    private val chart = ChartsPage(
        shelves = listOf(
            HomeShelf("Top songs", listOf(row(1, "Low Tide"), row(2, "Glasshouse"))),
            HomeShelf("Top music videos", listOf(ShelfItem("Ember", "Ottoline", null, "vfk00000001", null, isVideo = true))),
        ),
        countries = emptyList(),
        country = "ZZ",
    )

    private fun ranks(items: List<PageItem>) = items.filterIsInstance<PageItem.Rank>().map { it.card.title }

    @Test
    fun chartsComesBackOnItsTabWhenRecreated() {
        Screens.prepare()
        OnlineFakes.install()
        val graph = Screens.app().graph
        graph.onlineCharts = { Result.success(chart) }
        Pages.launch(BrowsePageFragment.page(BrowseKind.CHARTS, "Charts")).use { scenario ->
            var tabs = 0
            Screens.settleUntil(10_000) {
                scenario.onActivity { tabs = it.opened<BrowsePageFragment>().find<TabLayout>(R.id.browse_tabs).tabCount }
                tabs == 2
            }
            scenario.onActivity { it.opened<BrowsePageFragment>().find<TabLayout>(R.id.browse_tabs).getTabAt(1)!!.select() }
            Screens.settle(300)
            scenario.recreate()
            var selected = -1
            Screens.settleUntil(10_000) {
                scenario.onActivity { selected = it.opened<BrowsePageFragment>().find<TabLayout>(R.id.browse_tabs).selectedTabPosition }
                selected == 1
            }
            assertEquals(1, selected)
        }
    }

    /** Mixes are made for an account: without one the page says so, and offers to sign in. */
    @Test
    fun mixesWithoutAnAccountOfferToSignIn() {
        Screens.prepare()
        OnlineFakes.install()
        Pages.launch(BrowsePageFragment.page(BrowseKind.MIXES, "Mixes")).use { scenario ->
            var words = emptyList<String>()
            Screens.settleUntil(10_000) {
                scenario.onActivity { words = Screens.texts(it.opened<BrowsePageFragment>().requireView()) }
                words.any { it == Screens.app().getString(R.string.account_sign_in) }
            }
            assertTrue("$words", Screens.app().getString(R.string.empty_youtube_music_text) in words)
            scenario.onActivity { Screens.shot(it, "mixes-signed-out") }
        }
    }

    @Test
    fun aFreshViewModelFromTheExtrasLoadsTheSamePage() = runBlocking {
        Screens.prepare()
        val app = Screens.app()
        val handle = SavedStateHandle(
            mapOf(BrowsePageViewModel.KEY_KIND to BrowseKind.CHARTS.name, BrowsePageViewModel.KEY_TITLE to "Charts", BrowsePageViewModel.KEY_TAB to 1),
        )
        var started: Pair<List<String>, Int>? = null
        var alone: String? = null
        val model = BrowsePageViewModel(
            handle = handle,
            home = OnlineFakes.home(OnlineFakes.Feed.SHELVES),
            explore = OnlineFakes.explore(),
            charts = { Result.success(chart) },
            country = MutableStateFlow("ZZ"),
            setCountry = {},
            network = MutableStateFlow(NetworkState.UNMETERED),
            text = ResourceBrowseText(app),
            art = YouTubeMusicViewModel.artSizes(app.resources),
            play = { song, _ -> alone = song.title; true },
            playFrom = { songs, at, _ -> started = songs.map { it.title } to at; true },
            shelfMore = { _, _ -> error("no Show all here") },
            mapping = Dispatchers.Unconfined,
        )
        assertEquals(BrowseKind.CHARTS, model.kind)
        assertEquals("Charts", model.title)
        val ready = withTimeout(5_000) { model.ui.first { it is BrowseUi.Ready } } as BrowseUi.Ready
        assertEquals(listOf("Top songs", "Top music videos"), ready.tabs)
        assertEquals(1, ready.tab)
        assertEquals(listOf("Ember"), ranks(ready.items))
        // The ranks line up from 1.
        assertEquals(listOf("1"), ready.items.filterIsInstance<PageItem.Rank>().map { it.rank })
        // Back to the first tab: the songs.
        model.selectTab(0)
        val first = withTimeout(5_000) { model.ui.first { it is BrowseUi.Ready && it.tab == 0 } } as BrowseUi.Ready
        // The second one plays on from there.
        model.play((first.items.filterIsInstance<PageItem.Rank>()[1].card.target as com.fahadali.onemusic.ui.shelf.CardTarget.Play).song, ranked = true)
        Screens.settleUntil(5_000) { started != null }
        assertEquals(listOf("Low Tide", "Glasshouse") to 1, started)
        assertEquals(null, alone)
        // The same song on a card elsewhere (Explore's videos) plays by itself.
        model.play((first.items.filterIsInstance<PageItem.Rank>()[1].card.target as com.fahadali.onemusic.ui.shelf.CardTarget.Play).song)
        Screens.settleUntil(5_000) { alone != null }
        assertEquals("Glasshouse", alone)
        assertEquals(listOf("Low Tide", "Glasshouse"), ranks(first.items))
        assertTrue(first.countries.isNotEmpty())
    }

    private fun model(extras: Map<String, Any?>, explore: com.fahadali.onemusic.engine.youtube.explore.OnlineExplore = OnlineFakes.explore(),
                      related: suspend (String) -> Result<List<HomeShelf>> = { error("not a song's page") },
                      charts: suspend (String) -> Result<com.fahadali.onemusic.engine.youtube.explore.ChartsPage> = { error("no charts here") },
                      shelfMore: suspend (String, String?) -> Result<List<ShelfItem>>): BrowsePageViewModel {
        val app = Screens.app()
        return BrowsePageViewModel(
            handle = SavedStateHandle(extras),
            home = OnlineFakes.home(OnlineFakes.Feed.SHELVES),
            explore = explore,
            charts = charts,
            country = MutableStateFlow("ZZ"),
            setCountry = {},
            network = MutableStateFlow(NetworkState.UNMETERED),
            text = ResourceBrowseText(app),
            art = YouTubeMusicViewModel.artSizes(app.resources),
            play = { _, _ -> true },
            shelfMore = shelfMore,
            related = related,
            mapping = Dispatchers.Unconfined,
        )
    }

    private fun cells(ui: BrowseUi) = (ui as BrowseUi.Ready).items.filterIsInstance<PageItem.Cell>().map { it.card.title }

    @Test
    fun showAllOnAMoodPageShowsThatShelfsCards() = runBlocking {
        Screens.prepare()
        val playlists = (1..8).map { ShelfItem("Calm $it", "Playlist", null, null, "VLPLcalm$it") }
        val fetchers = com.fahadali.onemusic.engine.youtube.explore.ExploreFetchers(
            moods = { Result.success(emptyList()) },
            supplement = { Result.success(emptyList()) },
            artwork = { _, _ -> Result.success(null) },
            moodShelves = { id, params ->
                assertEquals("FEmusic_moods_and_genres_category" to "pchill", id to params)
                Result.success(listOf(HomeShelf("Calm playlists", playlists), HomeShelf("Other", playlists.take(2))))
            },
            mixes = { Result.success(emptyList()) },
            supplementIds = emptyList(),
        )
        val explore = com.fahadali.onemusic.engine.youtube.explore.OnlineExplore(
            fetchers, null, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Default),
        )
        val model = model(
            mapOf(
                BrowsePageViewModel.KEY_KIND to BrowseKind.SHELF.name, BrowsePageViewModel.KEY_TITLE to "Calm playlists",
                BrowsePageViewModel.KEY_FROM to BrowseKind.MOOD.name,
                BrowsePageViewModel.KEY_FROM_ID to "FEmusic_moods_and_genres_category", BrowsePageViewModel.KEY_FROM_PARAMS to "pchill",
            ),
            explore = explore,
            shelfMore = { _, _ -> error("the shelf has no page of its own") },
        )
        val ready = withTimeout(5_000) { model.ui.first { it !is BrowseUi.Loading } }
        assertEquals(playlists.map { it.title }, cells(ready))
    }

    @Test
    fun relatedListsWhatGoesWithASongAndShowAllFindsItsShelfAgain() = runBlocking {
        Screens.prepare()
        val songs = (1..12).map { ShelfItem("Like it $it", "Ada Mire", null, "vid%08d".format(it), null) }
        val lists = (1..8).map { ShelfItem("Mix $it", "Playlist", null, null, "VLPLmix$it") }
        val asked = mutableListOf<String>()
        val related: suspend (String) -> Result<List<HomeShelf>> = { id ->
            asked += id
            Result.success(listOf(HomeShelf("You might also like", songs), HomeShelf("Recommended playlists", lists)))
        }
        val page = model(
            mapOf(BrowsePageViewModel.KEY_KIND to BrowseKind.RELATED.name, BrowsePageViewModel.KEY_TITLE to "Related", BrowsePageViewModel.KEY_ID to "vid00000001"),
            related = related,
            shelfMore = { _, _ -> error("not Show all") },
        )
        val ready = withTimeout(5_000) { page.ui.first { it is BrowseUi.Ready } } as BrowseUi.Ready
        assertEquals(listOf("You might also like", "Recommended playlists"), ready.items.filterIsInstance<PageItem.Header>().map { it.title })

        val all = model(
            mapOf(
                BrowsePageViewModel.KEY_KIND to BrowseKind.SHELF.name, BrowsePageViewModel.KEY_TITLE to "Recommended playlists",
                BrowsePageViewModel.KEY_FROM to BrowseKind.RELATED.name, BrowsePageViewModel.KEY_FROM_ID to "vid00000001",
            ),
            related = related,
            shelfMore = { _, _ -> error("the shelf has no page of its own") },
        )
        assertEquals(lists.map { it.title }, cells(withTimeout(5_000) { all.ui.first { it !is BrowseUi.Loading } }))
        assertEquals(listOf("vid00000001", "vid00000001"), asked)
    }

    @Test
    fun showAllOfAShelfWithAPageOfItsOwnShowsThatPage() = runBlocking {
        Screens.prepare()
        val all = (1..20).map { ShelfItem("Album $it", "Album • Marlow Fen", null, null, "MPREb_more$it") }
        var asked: Pair<String, String?>? = null
        val model = model(
            mapOf(
                BrowsePageViewModel.KEY_KIND to BrowseKind.SHELF.name, BrowsePageViewModel.KEY_TITLE to "Albums for you",
                BrowsePageViewModel.KEY_ID to "FEmusic_fake_more", BrowsePageViewModel.KEY_PARAMS to "pmore",
            ),
            shelfMore = { id, params -> asked = id to params; Result.success(all) },
        )
        val ready = withTimeout(5_000) { model.ui.first { it !is BrowseUi.Loading } }
        assertEquals("FEmusic_fake_more" to "pmore", asked)
        assertEquals(all.map { it.title }, cells(ready))
    }

    private fun exploreWith(vararg shelves: HomeShelf) = com.fahadali.onemusic.engine.youtube.explore.OnlineExplore(
        com.fahadali.onemusic.engine.youtube.explore.ExploreFetchers(
            moods = { Result.success(emptyList()) },
            supplement = { Result.success(shelves.toList()) },
            artwork = { _, _ -> Result.success(null) },
            moodShelves = { _, _ -> error("no mood here") },
            mixes = { Result.success(emptyList()) },
            supplementIds = listOf("FEmusic_new_releases"),
        ),
        null, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Default),
    )

    /** YouTube heads the shelf "Albums & singles" on its new releases page: known by the page behind it, in any language. */
    @Test
    fun newReleasesAreTheirWholePageElseExploresShelf() = runBlocking {
        Screens.prepare()
        val extras = mapOf(BrowsePageViewModel.KEY_KIND to BrowseKind.NEW_RELEASES.name, BrowsePageViewModel.KEY_TITLE to "New releases")
        fun albums(count: Int) = (1..count).map { ShelfItem("Album $it", "Album • Marlow Fen", null, null, "MPREb_new$it") }
        var asked: String? = null
        val whole = model(extras, exploreWith()) { id, _ -> asked = id; Result.success(albums(40)) }
        assertEquals(40, cells(withTimeout(5_000) { whole.ui.first { it !is BrowseUi.Loading } }).size)
        assertEquals("FEmusic_new_releases_albums", asked)

        val shelf = HomeShelf("Alben & Singles", albums(9), moreBrowseId = "FEmusic_new_releases_albums")
        val videos = HomeShelf("Musikvideos", listOf(ShelfItem("Video", "Marlow Fen", null, "vid00000009", null, isVideo = true)), moreBrowseId = "FEmusic_new_releases_videos")
        val kept = model(extras, exploreWith(videos, shelf)) { _, _ -> Result.failure(java.io.IOException("no page")) }
        assertEquals(shelf.items.map { it.title }, cells(withTimeout(5_000) { kept.ui.first { it !is BrowseUi.Loading } }))

        val explore = model(
            mapOf(BrowsePageViewModel.KEY_KIND to BrowseKind.EXPLORE.name), exploreWith(videos, shelf),
            charts = { Result.failure(java.io.IOException("no charts")) },
        ) { _, _ -> error("not Show all") }
        val headers = withTimeout(5_000) { explore.ui.first { it is BrowseUi.Ready } as BrowseUi.Ready }.items.filterIsInstance<PageItem.Header>()
        assertEquals("New releases", headers.first().title)
    }
}
