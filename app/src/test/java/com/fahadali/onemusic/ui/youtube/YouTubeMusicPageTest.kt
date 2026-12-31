package com.fahadali.onemusic.ui.youtube

import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.account.AccountSummary
import com.fahadali.onemusic.engine.account.YouTubeProfile
import com.fahadali.onemusic.engine.library.Pin
import com.fahadali.onemusic.engine.youtube.home.HomeState
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import com.fahadali.onemusic.engine.youtube.model.ShelfLayout
import com.fahadali.onemusic.ui.shelf.CardKind
import com.fahadali.onemusic.ui.shelf.CardTarget
import com.fahadali.onemusic.ui.shelf.PageItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** The YouTube Music tab's states table ([YouTubeMusicPage]): one test a row, and how shelves become rows of cards. */
class YouTubeMusicPageTest {

    private val text = object : YouTubeMusicText {
        override fun showAll(title: String) = "Show all $title"
        override fun moreFor(title: String) = "More for $title"
        override val expired = "Signed out by YouTube"
    }
    private val art = ArtSizes(card = 432, wide = 720, row = 144)

    private val alex = AccountSummary("a-1", "Alex Rivera", "alex@example.com", null)
    private val signedIn = AccountState.SignedIn(alex, YouTubeProfile("p-1", "Alex Rivera"), emptyList(), listOf(alex))
    private val expired = AccountState.Expired(alex, listOf(alex))

    private fun song(i: Int) = ShelfItem("Song $i", "Artist $i • Album", "https://img.test/s$i", "v$i", null)
    private fun album(i: Int) = ShelfItem("Album $i", "Album • Artist $i", "https://img.test/a$i", null, "MPREb_$i")
    private fun artist(i: Int) = ShelfItem("Artist $i", "Artist", "https://img.test/r$i", null, "UC$i")
    private fun video(i: Int) = ShelfItem("Video $i", "Artist $i", "https://img.test/v$i", "mv$i", null, isVideo = true)

    private val quickPicks = HomeShelf("Quick picks", (1..8).map(::song), layout = ShelfLayout.LIST)
    private val albums = HomeShelf("Albums for you", (1..4).map(::album), moreBrowseId = "FEmore")
    private val artists = HomeShelf("Artists", (1..9).map(::artist))
    private val videos = HomeShelf("Music videos", (1..3).map(::video), layout = ShelfLayout.VIDEO)
    private val feed = listOf(quickPicks, albums, artists, videos)

    private fun build(
        home: HomeState,
        account: AccountState = signedIn,
        offline: Boolean = false,
        showVideos: Boolean = true,
    ) = YouTubeMusicPage.build(YouTubeMusicInput(home, account, offline, showVideos), text, art)

    private fun loaded(shelves: List<HomeShelf> = feed) = HomeState(shelves = shelves, savedAt = 1L)

    private fun List<PageItem>.shelves() = filterIsInstance<PageItem.Shelf>()

    @Test
    fun yourListeningStandsOverTheShelvesAndNotInAMood() {
        val listening = PageItem.Listening("You listened for 3 h this week.", listOf(0f, 1f), 1)
        fun items(home: HomeState) = YouTubeMusicPage.build(YouTubeMusicInput(home, signedIn, offline = false, showVideos = true, listening = listening), text, art).items
        val items = items(loaded())
        assertEquals("under the chips", items.indexOfFirst { it is PageItem.Chips } + 1, items.indexOf(listening))
        assertTrue("over the shelves", items.indexOf(listening) < items.indexOfFirst { it is PageItem.Header })
        val mood = com.fahadali.onemusic.engine.youtube.model.MoodGenre("Relax", "FEmoods", "p")
        assertFalse(listening in items(loaded().copy(moods = listOf(mood), mood = mood, moodShelves = feed)))
        assertFalse("nothing heard, no card", build(loaded()).items.any { it is PageItem.Listening })
    }

    @Test
    fun loadingWithNothingKeptShowsTheChipsAndASpinner() {
        val ui = build(HomeState(loading = true))
        assertNull(ui.message)
        assertEquals(2, ui.items.size)
        assertTrue(ui.items[0] is PageItem.Chips)
        assertEquals(PageItem.Loading, ui.items[1])
        assertFalse("no pull spinner over the page spinner", ui.refreshing)
    }

    @Test
    fun neverAskedYetIsDrawnAsLoading() {
        val ui = build(HomeState())
        assertNull(ui.message)
        assertEquals(PageItem.Loading, ui.items.last())
    }

    @Test
    fun loadingWithAKeptCopyShowsItTakingTapsUnderTheRefreshSpinner() {
        val ui = build(HomeState(shelves = feed, fromCache = true, savedAt = 1L, loading = true))
        assertTrue(ui.refreshing)
        assertTrue(ui.items.shelves().isNotEmpty())
        assertTrue(ui.items.shelves().all { it.interactive })
        assertFalse(ui.canLoadMore)
    }

    @Test
    fun loadedShowsHeaderAndShelfRowsInFeedOrder() {
        val ui = build(loaded())
        assertNull(ui.message)
        assertFalse(ui.refreshing)
        val headers = ui.items.filterIsInstance<PageItem.Header>().map { it.title }
        assertEquals(feed.map { it.title }, headers)
        assertTrue(ui.items.shelves().all { it.interactive })
        // Each heading sits right above its shelf.
        ui.items.forEachIndexed { i, item -> if (item is PageItem.Header) assertTrue(ui.items[i + 1] is PageItem.Shelf) }
    }

    @Test
    fun cardKindsFollowTheShelf() {
        val kinds = build(loaded()).items.shelves().map { it.kind }
        assertEquals(listOf(CardKind.ROW, CardKind.SQUARE, CardKind.CIRCLE, CardKind.WIDE), kinds)
    }

    @Test
    fun showAllForAMorePageOrALongShelfOnly() {
        val headers = build(loaded()).items.filterIsInstance<PageItem.Header>().associateBy { it.title }
        assertTrue("a shelf with a more page", headers.getValue("Albums for you").showAll)
        assertTrue("more than six cards", headers.getValue("Artists").showAll)
        assertFalse("three videos", headers.getValue("Music videos").showAll)
        assertFalse("eight rows of quick picks", headers.getValue("Quick picks").showAll)
        assertEquals("Show all Albums for you", headers.getValue("Albums for you").showAllDescription)
    }

    @Test
    fun aFailedNextPartShowsTryAgainAndIsNotAskedForByTheListsEnd() {
        val failed = build(loaded().copy(canLoadMore = true, moreFailed = true))
        assertEquals(PageItem.MoreFailed, failed.items.last())
        assertFalse(failed.canLoadMore)
        val fine = build(loaded().copy(canLoadMore = true))
        assertTrue(fine.canLoadMore)
        assertFalse(fine.items.contains(PageItem.MoreFailed))
        // The Show all of a shelf with a page of its own carries that page.
        val header = fine.items.filterIsInstance<PageItem.Header>().first { it.title == "Albums for you" }
        assertEquals("FEmore", header.moreBrowseId)
    }

    @Test
    fun songsPlayAndAlbumsOpenTheirPage() {
        val shelves = build(loaded()).items.shelves()
        val quick = shelves.first { it.kind == CardKind.ROW }.cards.first()
        assertTrue(quick.target is CardTarget.Play)
        assertEquals("v1", (quick.target as CardTarget.Play).song.videoId)
        val albumCard = shelves.first { it.kind == CardKind.SQUARE }.cards.first()
        assertTrue(albumCard.target is CardTarget.Page)
    }

    @Test
    fun showMusicVideosOffDropsTheVideoShelf() {
        val ui = build(loaded(), showVideos = false)
        val headers = ui.items.filterIsInstance<PageItem.Header>().map { it.title }
        assertFalse("Music videos" in headers)
        assertTrue(ui.items.shelves().none { it.kind == CardKind.WIDE })
    }

    @Test
    fun offlineWithAKeptCopyDimsTheCardsAndSwapsTheChipsForTheOfflineRow() {
        val ui = build(HomeState(shelves = feed, fromCache = true, savedAt = 1L), offline = true)
        assertNull(ui.message)
        assertTrue(PageItem.OfflineRow in ui.items)
        assertTrue(ui.items.none { it is PageItem.Chips })
        assertTrue(ui.items.shelves().flatMap { it.cards }.all { it.unavailable })
        assertFalse(ui.refreshing)
        assertFalse(ui.canLoadMore)
    }

    @Test
    fun offlineWithNothingKeptIsTheOfflineMessage() {
        val ui = build(HomeState(loading = true), offline = true)
        assertEquals(PageMessage.OFFLINE, ui.message)
        assertTrue(ui.items.isEmpty())
    }

    @Test
    fun signedOutShowsTheSignInCardThenTheFeed() {
        val ui = build(loaded(), account = AccountState.SignedOut)
        assertEquals(PageItem.SignIn, ui.items.first())
        assertTrue(ui.items[1] is PageItem.Chips)
        assertTrue(ui.items.shelves().isNotEmpty())
    }

    @Test
    fun errorWithNothingKeptIsTheErrorMessage() {
        val ui = build(HomeState(failure = IOException("down")))
        assertEquals(PageMessage.ERROR, ui.message)
    }

    @Test
    fun errorWithAKeptCopyKeepsTheShelvesAndSaysTheRefreshFailed() {
        val ui = build(HomeState(shelves = feed, fromCache = true, savedAt = 1L, failure = IOException("down")))
        assertNull(ui.message)
        assertTrue(ui.refreshFailed)
        assertTrue(ui.items.shelves().isNotEmpty())
    }

    @Test
    fun loadedWithNothingIsTheEmptyMessage() {
        assertEquals(PageMessage.EMPTY, build(loaded(emptyList())).message)
        // Shelves with no cards count as nothing.
        assertEquals(PageMessage.EMPTY, build(loaded(listOf(HomeShelf("Nothing", emptyList())))).message)
    }

    @Test
    fun expiredShowsTheExpiredRowThenTheFeed() {
        val ui = build(loaded(), account = expired)
        val head = ui.items.first()
        assertTrue(head is PageItem.Expired)
        assertEquals("Alex Rivera", (head as PageItem.Expired).name)
        assertEquals("Signed out by YouTube", head.line)
        assertTrue(ui.items.shelves().isNotEmpty())
    }

    @Test
    fun signedInTheTabOpensOnMusic() {
        val ui = build(loaded())
        assertTrue(ui.items[0] is PageItem.Chips)
        assertTrue(ui.items[1] is PageItem.Header)
    }

    @Test
    fun theAccountStillBeingReadShowsNoHeadRow() {
        val ui = build(HomeState(loading = true), account = AccountState.Restoring)
        assertTrue(ui.items.first() is PageItem.Chips)
    }

    @Test
    fun moreSpinnerAndLoadMoreFollowTheFeed() {
        val more = build(HomeState(shelves = feed, savedAt = 1L, canLoadMore = true))
        assertTrue(more.canLoadMore)
        assertTrue(PageItem.More !in more.items)
        val fetching = build(HomeState(shelves = feed, savedAt = 1L, canLoadMore = true, loadingMore = true))
        assertFalse(fetching.canLoadMore)
        assertEquals(PageItem.More, fetching.items.last())
    }

    @Test
    fun rowIdsStayTheSameAcrossBuilds() {
        val first = build(loaded()).items.map { it.id }
        val again = build(HomeState(shelves = feed, savedAt = 2L, loading = true, fromCache = true)).items.map { it.id }
        assertEquals("stable ids: a reload rebinds rows, never remakes them", first, again)
        assertEquals(first.size, first.toSet().size)
    }

    @Test
    fun pinsComeFirstAndOfflineOnlyThePhonesOwnTakeTaps() {
        val pins = listOf(Pin("VLPL1", "Road trip", "Playlist", online = true), Pin("lib:folder:%2FMusic", "Music", "/Music"))
        val online = YouTubeMusicPage.build(YouTubeMusicInput(loaded(), signedIn, offline = false, showVideos = true, pins = pins), text, art)
        val first = online.items.shelves().first()
        assertEquals(listOf("Road trip", "Music"), first.cards.map { it.title })
        assertEquals(CardTarget.Kept("lib:folder:%2FMusic", folder = true), first.cards[1].target)
        assertTrue(first.cards.none { it.unavailable })
        // Offline with nothing else to show they still are.
        val offline = YouTubeMusicPage.build(YouTubeMusicInput(HomeState(), signedIn, offline = true, showVideos = true, pins = pins), text, art)
        assertNull(offline.message)
        assertEquals(listOf(true, false), offline.items.shelves().single().cards.map { it.unavailable })
    }
}
