package com.fahadali.onemusic.ui.offline

import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.download.DownloadCollection
import com.fahadali.onemusic.engine.download.DownloadSnapshot
import com.fahadali.onemusic.engine.library.Favourite
import com.fahadali.onemusic.engine.library.FavouriteSort
import com.fahadali.onemusic.engine.library.LibrarySort
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.library.PlainLetters
import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.engine.library.PlaylistEntry
import com.fahadali.onemusic.engine.library.StoredSong
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.settings.FavouriteFilters
import com.fahadali.onemusic.engine.stats.StoredBucket
import com.fahadali.onemusic.engine.stats.TrackEntry
import com.fahadali.onemusic.engine.youtube.home.HomeState
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import com.fahadali.onemusic.ui.downloads.AlsoReady
import com.fahadali.onemusic.ui.downloads.DownloadText
import com.fahadali.onemusic.ui.downloads.DownloadsPage
import com.fahadali.onemusic.ui.downloads.OfflineLists
import com.fahadali.onemusic.ui.library.LibraryListsTest
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.LibraryLists
import com.fahadali.onemusic.ui.player.queue.QueueItem
import com.fahadali.onemusic.ui.player.queue.queueItems
import com.fahadali.onemusic.ui.player.queue.splitQueue
import com.fahadali.onemusic.ui.search.OnlineSide
import com.fahadali.onemusic.ui.search.SearchFilter
import com.fahadali.onemusic.ui.search.SearchInput
import com.fahadali.onemusic.ui.search.SearchLists
import com.fahadali.onemusic.ui.search.SearchViewModelTest
import com.fahadali.onemusic.ui.shelf.CardTarget
import com.fahadali.onemusic.ui.shelf.PageItem
import com.fahadali.onemusic.ui.shell.OfflineNotice
import com.fahadali.onemusic.ui.youtube.ArtSizes
import com.fahadali.onemusic.ui.youtube.OfflineView
import com.fahadali.onemusic.ui.youtube.PageMessage
import com.fahadali.onemusic.ui.youtube.YouTubeMusicInput
import com.fahadali.onemusic.ui.youtube.YouTubeMusicPage
import com.fahadali.onemusic.ui.youtube.YouTubeMusicText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * What the screens show offline (ledger 6.5): the YouTube Music tab (Ready offline first, cards that need the network dimmed, the
 * empty state by reason), Favourites, a playlist, search (only the phone and the downloads), the queue, "Also ready offline" and the
 * once-per-process "You're offline" notice.
 */
class OfflineStatesTest {

    private val text = object : YouTubeMusicText {
        override fun showAll(title: String) = "Show all $title"
        override fun moreFor(title: String) = "More for $title"
        override val expired = "Signed out by YouTube"
    }
    private val art = ArtSizes(card = 432, wide = 720, row = 144)

    private fun id(n: Int) = "vid" + n.toString().padStart(8, '0')
    private fun shelfSong(n: Int) = ShelfItem("Song $n", "Artist $n", "https://img.test/s$n", id(n), null)
    private fun album(n: Int) = ShelfItem("Album $n", "Album • Artist $n", "https://img.test/a$n", null, "MPREb_$n")
    private fun song(n: Int, title: String = "Song $n") = Song(id(n), title, "Artist $n", null, durationText = "3:00")

    private val feed = listOf(
        HomeShelf("Quick picks", (1..4).map(::shelfSong)),
        HomeShelf("Albums for you", (1..3).map(::album)),
    )
    private val downloadedAlbum = DownloadCollection("MPREb_2", "Album 2", "Artist 2", null, DownloadCollection.KIND_ALBUM, listOf(id(20)))

    private fun yt(home: HomeState, offline: Boolean, off: OfflineView = OfflineView()) =
        YouTubeMusicPage.build(YouTubeMusicInput(home, AccountState.SignedOut, offline, showVideos = true, off = off), text, art)

    // The YouTube Music tab.

    @Test
    fun offlineWithAKeptCopyPutsReadyOfflineFirstAndDimsOnlyWhatNeedsTheNetwork() {
        val off = OfflineView(ready = setOf(id(2), downloadedAlbum.id), collections = listOf(downloadedAlbum), recent = listOf(song(2)))
        val ui = yt(HomeState(shelves = feed, fromCache = true, savedAt = 1L), offline = true, off)
        assertNull(ui.message)
        val offlineRow = ui.items.indexOf(PageItem.OfflineRow)
        assertTrue(offlineRow >= 0)
        assertTrue(ui.items.none { it is PageItem.Chips })
        val ready = ui.items[offlineRow + 1] as PageItem.Header
        assertEquals("Ready offline", ready.title)
        val readyCards = (ui.items[offlineRow + 2] as PageItem.Shelf).cards
        assertEquals(listOf("Album 2", "Song 2"), readyCards.map { it.title })
        assertTrue(readyCards.none { it.unavailable })
        val kept = ui.items.drop(offlineRow + 3).filterIsInstance<PageItem.Shelf>().flatMap { it.cards }
        assertEquals("a ready song stays", listOf("Song 2", "Album 2"), kept.filter { !it.unavailable }.map { it.title })
        assertTrue(kept.filter { it.title != "Song 2" && it.title != "Album 2" }.all { it.unavailable })
    }

    @Test
    fun offlineWithNothingKeptShowsReadyOfflineOrTheEmptyStateByReason() {
        val nothing = yt(HomeState(), offline = true)
        assertEquals(PageMessage.OFFLINE, nothing.message)
        assertEquals(PageMessage.OFFLINE_MODE, yt(HomeState(), offline = true, OfflineView(manual = true)).message)
        val withDownloads = yt(HomeState(), offline = true, OfflineView(ready = setOf(downloadedAlbum.id), collections = listOf(downloadedAlbum)))
        assertNull(withDownloads.message)
        assertTrue(PageItem.OfflineRow in withDownloads.items)
        assertEquals(1, withDownloads.items.filterIsInstance<PageItem.Shelf>().size)
    }

    @Test
    fun onlineThereIsNoReadyOfflineShelf() {
        val ui = yt(HomeState(shelves = feed, savedAt = 1L), offline = false, OfflineView(recent = listOf(song(2))))
        assertTrue(ui.items.filterIsInstance<PageItem.Header>().none { it.title == "Ready offline" })
        assertTrue(ui.items.filterIsInstance<PageItem.Shelf>().flatMap { it.cards }.none { it.unavailable })
    }

    @Test
    fun aCardIsReadyWhenItsSongOrCollectionIs() {
        val off = OfflineView(ready = setOf(id(1), "MPREb_9"))
        assertTrue(YouTubeMusicPage.readyTarget(CardTarget.Play(song(1)), off))
        assertFalse(YouTubeMusicPage.readyTarget(CardTarget.Play(song(3)), off))
        assertFalse(YouTubeMusicPage.readyTarget(CardTarget.None, off))
    }

    // Favourites and playlists.

    private val lists = LibraryLists(LibraryListsTest.Words, PlainLetters, LibrarySort(Locale.ENGLISH))
    private val phoneSong = Song(
        "content://media/external/audio/media/1", "Harbour", "Lena Marsh", null,
        localUri = "content://media/external/audio/media/1", localId = 1L, durationText = "3:00",
    )

    @Test
    fun favouritesOfflineDimTheSongsNotOnThePhoneWithTheirLine() {
        val favourites = listOf(
            Favourite(3, StoredSong.of(phoneSong)) to phoneSong,
            Favourite(2, StoredSong.of(song(1))) to song(1),
            Favourite(1, StoredSong.of(song(2))) to song(2),
        )
        val model = lists.favourites(
            favourites, FavouriteSort.DATE_ADDED, FavouriteFilters.ALL, 1,
            unavailable = { it.videoId == id(2) }, offline = true,
        )
        val dimmed = model.items.filterIsInstance<LibraryItem.SongRow>().single { it.song.videoId == id(2) }
        assertTrue(dimmed.unavailable)
        assertEquals("Not available offline", dimmed.subtitle)
        assertEquals("Play and Shuffle: what plays", listOf("Harbour", "Song 1"), model.songs.map { it.title })
        assertTrue(model.items.none { it is LibraryItem.Caption })
    }

    @Test
    fun favouritesOfflineWithNoOnlineSongReadyKeepTheirOwnAndSaySo() {
        val favourites = listOf(
            Favourite(3, StoredSong.of(phoneSong)) to phoneSong,
            Favourite(2, StoredSong.of(song(1))) to song(1),
        )
        val model = lists.favourites(favourites, FavouriteSort.DATE_ADDED, FavouriteFilters.ALL, 1, unavailable = { it.videoId == id(1) }, offline = true)
        val caption = model.items.filterIsInstance<LibraryItem.Caption>().single()
        assertEquals("Online favourites need a connection", caption.text)
        assertEquals(listOf("Harbour"), model.items.filterIsInstance<LibraryItem.SongRow>().map { it.song.title })
        assertEquals(listOf("Harbour"), model.songs.map { it.title })
    }

    @Test
    fun aPlaylistOfflineDimsItsSongsNotOnThePhone() {
        val entries = listOf(PlaylistEntry("e1", 1, StoredSong.of(song(1))), PlaylistEntry("e2", 1, StoredSong.of(song(2))))
        val playlist = Playlist("p", "Mix", 1, 1, entries)
        val model = lists.playlistPage(playlist, listOf(song(1), song(2)), 1, unavailable = { it.videoId == id(2) })
        val rows = model.items.filterIsInstance<LibraryItem.SongRow>()
        assertFalse(rows[0].unavailable)
        assertTrue(rows[1].unavailable)
        assertEquals(-1, rows[1].index)
        assertEquals(listOf(song(1)), model.songs)
    }

    // Search.

    @Test
    fun searchOfflineShowsOnlyThePhoneAndTheDownloads() {
        val search = SearchLists(lists, SearchViewModelTest.Words)
        val library = LibraryState.Ready(listOf(phoneSong.copy(title = "Blue Harbour")), emptyList(), emptyList(), emptyList(), 1, fromCache = false)
        val (model, summary) = search.results(
            SearchInput("blue", SearchFilter.ALL, submitted = true), library, emptyList(), 1,
            side = OnlineSide(available = true, connected = false, signedIn = true),
            downloaded = listOf(song(5, "Blue Lanterns"), song(6, "Red Sky")),
        )
        assertEquals("only the phone's tabs", listOf(SearchFilter.ALL, SearchFilter.PHONE), summary.filters)
        assertTrue(summary.disabled.isEmpty())
        assertTrue(model.items.first() is LibraryItem.Caption)
        val rows = model.items.filterIsInstance<LibraryItem.SongRow>()
        assertEquals(listOf("Blue Harbour", "Blue Lanterns"), rows.map { it.song.title })
        assertTrue(rows.last().online)
        assertEquals(listOf("Blue Lanterns"), model.onlineSongs.map { it.title })
    }

    // The queue.

    @Test
    fun theQueueOfflineDimsTheSongsAheadThatAreNotOnThePhone() {
        val queue = (1..4).map { song(it) }
        val items = queueItems(splitQueue(queue, 0), unavailable = { it.videoId == id(3) })
        val rows = items.filterIsInstance<QueueItem.Row>()
        assertEquals(listOf(false, false, true, false), rows.map { it.unavailable })
        val now = queueItems(splitQueue(queue, 2), unavailable = { it.videoId == id(3) }).filterIsInstance<QueueItem.Row>()
        assertFalse("the current song is never dimmed", now.single { it.track.song.videoId == id(3) }.unavailable)
    }

    // Also ready offline.

    @Test
    fun alsoReadyIsClosedAtFirstAndListsItsSongsWhenOpen() {
        val songs = listOf(song(1), song(2))
        val text = object : com.fahadali.onemusic.ui.downloads.AlsoReadyText {}
        val closed = AlsoReady.items(songs, open = false, text)
        assertEquals(2, closed.size)
        assertEquals("Also ready offline", (closed[0] as LibraryItem.SectionAction).label)
        assertEquals("2 songs · from your listening", (closed[1] as LibraryItem.Status).text)
        val open = AlsoReady.items(songs, open = true, text)
        val rows = open.filterIsInstance<LibraryItem.SongRow>()
        assertEquals(listOf(0, 1), rows.map { it.index })
        assertTrue(rows.all { it.online })
        assertEquals("Artist 1", rows[0].subtitle)
        assertTrue(AlsoReady.items(emptyList(), open = true, text).isEmpty())
    }

    @Test
    fun theDownloadsPageWithOnlyCachedSongsIsNotEmpty() {
        val page = DownloadsPage.build(
            DownloadsPage.Input(DownloadSnapshot(loaded = true), alsoReady = listOf(song(1))), object : DownloadText {}, 1,
        )
        assertTrue(page.model.items.any { it.id == AlsoReady.HEADING_ID })
        assertEquals(listOf(song(1)), page.model.onlineSongs)
        assertTrue(page.model.songs.isEmpty())
    }

    @Test
    fun alsoReadyAndRecentReadyComeFromTheListeningHistoryLatestFirst() {
        val months = listOf(
            StoredBucket(month = "2026-12", tracks = listOf(TrackEntry(id(1), "One", "A", last = 50), TrackEntry(id(2), "Two", "B", last = 90))),
            StoredBucket(month = "2026-11", tracks = listOf(TrackEntry(id(3), "Three", "C", last = 10), TrackEntry("content://x", "Local", "D", last = 99))),
        )
        val also = OfflineLists.alsoReadyOf(setOf(id(1), id(2), id(4)), named = listOf(song(4, "Four")), months)
        assertEquals("unplayed by the history last, by title", listOf("Two", "One", "Four"), also.map { it.title })
        val recent = OfflineLists.recentOf(setOf(id(1), id(3)), months)
        assertEquals(listOf("One", "Three"), recent.map { it.title })
    }

    // The "You're offline" notice.

    @Test
    fun theOfflineNoticeComesOnceAfterOnlineAndNeverAtAnOfflineStart() {
        val coldOffline = OfflineNotice()
        assertFalse("an offline start is no news", coldOffline.onNetwork(true))
        assertFalse(coldOffline.pending.value)

        val notice = OfflineNotice()
        assertFalse(notice.onNetwork(false))
        assertTrue(notice.onNetwork(true))
        assertTrue(notice.pending.value)
        assertTrue("the main screen takes it", notice.take())
        assertFalse("only once", notice.take())
        assertFalse("back online says nothing", notice.onNetwork(false))
        assertFalse("once per process", notice.onNetwork(true))
        assertFalse(notice.pending.value)
    }
}
