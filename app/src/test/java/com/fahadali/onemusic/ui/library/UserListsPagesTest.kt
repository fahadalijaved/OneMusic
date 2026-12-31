package com.fahadali.onemusic.ui.library

import com.fahadali.onemusic.engine.library.AddResult
import com.fahadali.onemusic.engine.library.Favourite
import com.fahadali.onemusic.engine.library.LibraryGroups
import com.fahadali.onemusic.engine.library.LibrarySort
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.library.PlainLetters
import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.engine.library.PlaylistEntry
import com.fahadali.onemusic.engine.library.PlaylistSort
import com.fahadali.onemusic.engine.library.FavouriteSort
import com.fahadali.onemusic.engine.library.StoredSong
import com.fahadali.onemusic.engine.library.storeKey
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.client.BulkQueueResult
import com.fahadali.onemusic.engine.playback.client.QueueAddResult
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.stats.StoredBucket
import com.fahadali.onemusic.engine.stats.TrackEntry
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.LibraryListViewModel
import com.fahadali.onemusic.ui.library.list.LibraryListViewModel.Event
import com.fahadali.onemusic.ui.library.list.LibraryListViewModel.SelectionAction
import com.fahadali.onemusic.ui.library.list.LibraryLists
import com.fahadali.onemusic.ui.library.list.ListModel
import com.fahadali.onemusic.ui.library.list.ListPlayback
import com.fahadali.onemusic.ui.library.list.ListTarget
import com.fahadali.onemusic.ui.library.list.ListUi
import com.fahadali.onemusic.ui.library.list.PageArt
import com.fahadali.onemusic.ui.library.list.SmartList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Locale

/**
 * The pages of what the user keeps: the Favourites and Playlists tabs, a playlist's and a smart playlist's page, an album's and an
 * artist's page, and what selection mode does on them.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UserListsPagesTest {

    private val main = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(main)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val now = ZonedDateTime.of(2026, 12, 15, 12, 0, 0, 0, ZoneOffset.UTC).toEpochSecond()

    private fun song(
        n: Int,
        title: String = "Song $n",
        album: String? = "Album",
        artist: String = "Artist",
        track: Int? = null,
        disc: Int? = null,
        added: Long? = null,
    ) = Song(
        videoId = "content://media/external/audio/media/$n",
        title = title,
        artist = artist,
        thumbnailUrl = "content://art/$n",
        durationText = "3:00",
        albumName = album,
        localUri = "content://media/external/audio/media/$n",
        localPath = "/storage/emulated/0/Music/$artist/$title.mp3",
        localId = n.toLong(),
        trackNumber = track,
        discNumber = disc,
        localDateAddedSeconds = added,
    )

    private fun ready(songs: List<Song>, revision: Long = 1): LibraryState.Ready {
        val sorted = songs.sortedBy { it.title }
        val albums = LibraryGroups.albumsOf(sorted, Locale.ENGLISH)
        return LibraryState.Ready(
            sorted, albums, LibraryGroups.artistsOf(sorted, albums, Locale.ENGLISH), LibraryGroups.foldersOf(sorted, Locale.ENGLISH),
            revision, fromCache = false,
        )
    }

    private class FakeSource(initial: LibraryState) : LibrarySource {
        val flow = MutableStateFlow(initial)
        override val state: Flow<LibraryState> = flow
        override suspend fun current(): LibraryState = flow.first { it !is LibraryState.Loading }
        override fun refresh() = Unit
    }

    private class Plays : ListPlayback {
        val all = ArrayList<List<Song>>()
        val queued = ArrayList<Pair<List<Song>, Boolean>>()
        override suspend fun play(songs: List<Song>, index: Int, source: QueueSource) = QueueAddResult.PLAYING
        override suspend fun playAll(songs: List<Song>, start: Int, shuffle: Boolean, source: QueueSource): Boolean {
            all += songs
            return true
        }
        override suspend fun addToQueue(song: Song, next: Boolean, source: QueueSource) = QueueAddResult.PLAYING
        override suspend fun addAllToQueue(songs: List<Song>, next: Boolean, source: QueueSource): BulkQueueResult {
            queued += songs to next
            return BulkQueueResult(added = songs.size, alreadyQueued = 0)
        }
    }

    /** The stores in memory. */
    private class Kept : UserLists {
        override val favourites = MutableStateFlow<List<Favourite>?>(null)
        override val favouriteKeys = MutableStateFlow<Set<String>>(emptySet())
        override val playlists = MutableStateFlow<List<Playlist>?>(null)
        var history: List<StoredBucket> = emptyList()
        var clock = 1_000L
        private var nextEntry = 0
        private var nextList = 0

        private fun favs(list: List<Favourite>) {
            favourites.value = list
            favouriteKeys.value = list.mapTo(HashSet()) { it.key }
        }

        fun like(song: Song, addedMs: Long) = favs(favourites.value.orEmpty() + Favourite(addedMs, StoredSong.of(song)))

        fun entry(song: Song) = PlaylistEntry("e${nextEntry++}", clock, StoredSong.of(song))

        fun playlist(title: String, songs: List<Song>, modified: Long = clock++): String {
            val id = "pl_${nextList++}"
            playlists.value = playlists.value.orEmpty() + Playlist(id, title, modified, modified, songs.map(::entry))
            return id
        }

        override suspend fun load() {
            if (favourites.value == null) favs(emptyList())
            if (playlists.value == null) playlists.value = emptyList()
        }

        override suspend fun listening() = history

        override suspend fun toggleFavourite(song: Song): Boolean {
            val list = favourites.value.orEmpty()
            val on = list.none { it.key == song.storeKey }
            favs(if (on) listOf(Favourite(clock++, StoredSong.of(song))) + list else list.filter { it.key != song.storeKey })
            return on
        }

        override suspend fun addFavourites(songs: List<Song>): Int {
            val list = favourites.value.orEmpty()
            val new = songs.filter { s -> list.none { it.key == s.storeKey } }
            favs(new.map { Favourite(clock++, StoredSong.of(it)) } + list)
            return new.size
        }

        override suspend fun removeFavourites(keys: Collection<String>): List<IndexedValue<Favourite>> {
            val list = favourites.value.orEmpty()
            val removed = list.withIndex().filter { it.value.key in keys }
            favs(list.filter { it.key !in keys })
            return removed
        }

        override suspend fun restoreFavourites(removed: List<IndexedValue<Favourite>>) {
            val list = favourites.value.orEmpty().toMutableList()
            removed.sortedBy { it.index }.forEach { list.add(it.index.coerceAtMost(list.size), it.value) }
            favs(list)
        }

        override suspend fun createPlaylist(title: String, songs: List<Song>) = playlist(title, songs)

        override suspend fun renamePlaylist(id: String, title: String): Boolean {
            edit(id) { it.copy(title = title) }
            return true
        }

        override suspend fun deletePlaylists(ids: Collection<String>): List<IndexedValue<Playlist>> {
            val list = playlists.value.orEmpty()
            playlists.value = list.filter { it.id !in ids }
            return list.withIndex().filter { it.value.id in ids }
        }

        override suspend fun restorePlaylists(removed: List<IndexedValue<Playlist>>) {
            val list = playlists.value.orEmpty().toMutableList()
            removed.sortedBy { it.index }.forEach { list.add(it.index, it.value) }
            playlists.value = list
        }

        override suspend fun addToPlaylist(id: String, songs: List<Song>): AddResult {
            edit(id) { p -> p.copy(entries = p.entries + songs.map(::entry)) }
            return AddResult(songs.size, 0)
        }

        override suspend fun removeEntries(id: String, entryIds: Collection<String>): List<IndexedValue<PlaylistEntry>> {
            val p = playlists.value.orEmpty().first { it.id == id }
            edit(id) { it.copy(entries = it.entries.filter { e -> e.entryId !in entryIds }) }
            return p.entries.withIndex().filter { it.value.entryId in entryIds }
        }

        override suspend fun restoreEntries(id: String, removed: List<IndexedValue<PlaylistEntry>>) {
            edit(id) { p ->
                val list = p.entries.toMutableList()
                removed.sortedBy { it.index }.forEach { list.add(it.index, it.value) }
                p.copy(entries = list)
            }
        }

        override suspend fun reorderEntries(id: String, entryIds: List<String>): Boolean {
            edit(id) { p -> p.copy(entries = entryIds.map { e -> p.entries.first { it.entryId == e } }) }
            return true
        }

        override suspend fun reorderPlaylists(ids: List<String>) {
            val list = playlists.value.orEmpty()
            playlists.value = ids.map { id -> list.first { it.id == id } }
        }

        private fun edit(id: String, change: (Playlist) -> Playlist) {
            playlists.value = playlists.value.orEmpty().map { if (it.id == id) change(it) else it }
        }
    }

    private val settings = SettingsStore(MemoryPrefs())

    private fun model(
        target: ListTarget,
        library: LibraryState,
        kept: Kept,
        plays: ListPlayback = Plays(),
        pulled: com.fahadali.onemusic.ui.library.list.PulledLibrary = com.fahadali.onemusic.ui.library.list.PulledLibrary(),
        unlike: (Song) -> Unit = {},
        compute: kotlinx.coroutines.CoroutineDispatcher = main,
    ) = LibraryListViewModel(
        target, FakeSource(library), settings, { LibraryLists(LibraryListsTest.Words, PlainLetters, LibrarySort(Locale.ENGLISH)) },
        plays, sourceTitle = { it ?: "Tab" }, userLists = kept, compute = compute, nowSeconds = { now },
        pulled = kotlinx.coroutines.flow.flowOf(pulled), unlike = unlike,
    ).also { it.setAccess(true) }

    private fun LibraryListViewModel.ready() = ui.value as ListUi.Ready

    private fun ListModel.rows() = items.filterIsInstance<LibraryItem.SongRow>()

    private fun TestScope.events(vm: LibraryListViewModel): List<Event> {
        val seen = ArrayList<Event>()
        // Unconfined: an event is taken as it is sent (a background coroutine waiting to run does not keep the test going).
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.eventFlow.collect { seen += it } }
        return seen
    }

    private fun ms(year: Int, month: Int) = ZonedDateTime.of(year, month, 10, 0, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()

    // Favourites.

    @Test
    fun favouritesNewestFirstUnderTheirMonth() = runTest(main) {
        val a = song(1, "Alpha")
        val b = song(2, "Bravo")
        val kept = Kept().apply {
            like(b, ms(2026, 12))
            like(a, ms(2026, 11))
        }
        val vm = model(ListTarget.OfTab(ListTarget.Tab.FAVOURITES), ready(listOf(a, b)), kept)
        advanceUntilIdle()
        val model = vm.ready().model
        assertEquals(listOf("Bravo", "Alpha"), model.rows().map { it.song.title })
        assertEquals(2, model.items.count { it is LibraryItem.Section })
        assertEquals(2, model.songs.size)
    }

    @Test
    fun favouritesByNameAndOnlyOnThisPhone() = runTest(main) {
        val here = song(1, "Bravo")
        val gone = song(2, "Alpha")
        val kept = Kept().apply {
            like(here, ms(2026, 12))
            like(gone, ms(2026, 12))
        }
        val vm = model(ListTarget.OfTab(ListTarget.Tab.FAVOURITES), ready(listOf(here)), kept)
        vm.setSort(FavouriteSort.NAME.word)
        advanceUntilIdle()
        val rows = vm.ready().model.rows()
        assertEquals(listOf("Alpha", "Bravo"), rows.map { it.song.title })
        assertTrue("a favourite no longer on the phone is listed greyed", rows[0].missing)
        assertEquals(listOf(here), vm.ready().model.songs)
        vm.setPhoneOnly(true)
        advanceUntilIdle()
        assertEquals(listOf("Bravo"), vm.ready().model.rows().map { it.song.title })
    }

    @Test
    fun aYouTubeMusicFavouriteIsItselfAndHasItsOwnFilter() = runTest(main) {
        val here = song(1, "Bravo")
        val track = Song(videoId = "dQw4w9WgXcQ", title = "Charlie", artist = "Band", thumbnailUrl = "https://lh3.example.test/c")
        val kept = Kept().apply {
            like(here, ms(2026, 12))
            like(track, ms(2026, 12))
        }
        // The YouTube Music filter is offered signed in (signed out it is not, and the tab shows all).
        val vm = model(
            ListTarget.OfTab(ListTarget.Tab.FAVOURITES), ready(listOf(here)), kept,
            pulled = com.fahadali.onemusic.ui.library.list.PulledLibrary(signedIn = true),
        )
        vm.setSort(FavouriteSort.NAME.word)
        advanceUntilIdle()
        assertTrue(vm.signedInNow)
        val rows = vm.ready().model.rows()
        assertEquals(listOf("Bravo", "Charlie"), rows.map { it.song.title })
        assertFalse("never listed as not on this phone", rows[1].missing)
        assertEquals("it plays", 2, vm.ready().model.songs.size)
        assertEquals("https://lh3.example.test/c", rows[1].song.thumbnailUrl)
        vm.setYouTubeOnly(true)
        advanceUntilIdle()
        assertEquals(listOf("Charlie"), vm.ready().model.rows().map { it.song.title })
        vm.setPhoneOnly(true)
        advanceUntilIdle()
        assertEquals(listOf("Bravo"), vm.ready().model.rows().map { it.song.title })
    }

    @Test
    fun aLikeOfTheAccountsIsUnlikedNotKeptAndNotFromTheKeptCopy() = runTest(main) {
        val like = Song(videoId = "dQw4w9WgXcQ", title = "Delta", artist = "Band", thumbnailUrl = null)
        val unliked = ArrayList<String>()
        val cold = com.fahadali.onemusic.ui.library.list.PulledLibrary(signedIn = true, likes = listOf(like), fromCache = true)
        val kept = Kept().apply { favourites.value = emptyList() }
        val first = model(ListTarget.OfTab(ListTarget.Tab.FAVOURITES), ready(emptyList()), kept, pulled = cold, unlike = { unliked += it.videoId })
        val seenFirst = events(first)
        advanceUntilIdle()
        val row = first.ready().model.rows().single()
        assertTrue(row.liked)
        assertTrue(first.isFavourite(row))
        first.toggleFavourite(row)
        advanceUntilIdle()
        assertEquals("not while the kept copy shows", Event.LibraryNotReady, seenFirst.last())
        assertTrue(unliked.isEmpty())
        val fresh = model(
            ListTarget.OfTab(ListTarget.Tab.FAVOURITES), ready(emptyList()), kept, pulled = cold.copy(fromCache = false), unlike = { unliked += it.videoId },
        )
        val seen = events(fresh)
        advanceUntilIdle()
        fresh.toggleFavourite(fresh.ready().model.rows().single())
        advanceUntilIdle()
        assertEquals(listOf("dQw4w9WgXcQ"), unliked)
        assertEquals(Event.Unliked, seen.last())
        assertTrue("never copied into the favourites", kept.favourites.value.orEmpty().isEmpty())
    }

    @Test
    fun takenOutOfFavouritesOnItsTabWithUndo() = runTest(main) {
        val a = song(1)
        val kept = Kept().apply { like(a, ms(2026, 12)) }
        val vm = model(ListTarget.OfTab(ListTarget.Tab.FAVOURITES), ready(listOf(a)), kept)
        val seen = events(vm)
        advanceUntilIdle()
        vm.toggleFavourite(vm.ready().model.rows().single())
        advanceUntilIdle()
        assertTrue(vm.ready().model.isEmpty)
        val removed = seen.single() as Event.FavouritesRemoved
        vm.undoFavourites(removed.removed)
        advanceUntilIdle()
        assertEquals(1, vm.ready().model.rows().size)
    }

    @Test
    fun aFavouriteFoundUnderANewUriIsTakenOutByItsKeptKeys() = runTest(main) {
        // Kept as row 1; MediaStore has since renumbered the same file to 901, and a second favourite was kept under 901 too.
        val before = song(1)
        val now = before.copy(videoId = "content://media/external/audio/media/901", localUri = "content://media/external/audio/media/901", localId = 901)
        val kept = Kept().apply {
            like(before, ms(2026, 11))
            like(now, ms(2026, 12))
        }
        val vm = model(ListTarget.OfTab(ListTarget.Tab.FAVOURITES), ready(listOf(now)), kept)
        advanceUntilIdle()
        val row = vm.ready().model.rows().single()
        assertTrue(vm.isFavourite(row))
        vm.toggleFavourite(row)
        advanceUntilIdle()
        assertTrue("both kept favourites are gone, none added", kept.favourites.value.orEmpty().isEmpty())
        assertTrue(vm.ready().model.isEmpty)
    }

    @Test
    fun theHeartElsewhereTogglesAndSaysSo() = runTest(main) {
        val a = song(1)
        val kept = Kept()
        val vm = model(ListTarget.OfTab(ListTarget.Tab.TRACKS), ready(listOf(a)), kept)
        val seen = events(vm)
        advanceUntilIdle()
        assertFalse(vm.isFavourite(a))
        vm.toggleFavourite(vm.ready().model.rows().single())
        advanceUntilIdle()
        assertTrue(vm.isFavourite(a))
        assertEquals(Event.FavouriteToggled(true), seen.single())
    }

    @Test
    fun aSongNoLongerOnThePhoneDoesNotPlay() = runTest(main) {
        val gone = song(2)
        val kept = Kept().apply { like(gone, ms(2026, 12)) }
        val plays = Plays()
        val vm = model(ListTarget.OfTab(ListTarget.Tab.FAVOURITES), ready(emptyList()), kept, plays)
        val seen = events(vm)
        advanceUntilIdle()
        vm.play(vm.ready().model.rows().single())
        advanceUntilIdle()
        assertEquals(listOf<Event>(Event.NotOnPhone), seen)
    }

    // Playlists tab.

    @Test
    fun playlistsTabHasTheSmartOnesAsCardsThenYours() = runTest(main) {
        val fresh = song(1, "Fresh", added = now - 86_400)
        val old = song(2, "Old", added = now - 400 * 86_400L)
        val kept = Kept().apply {
            playlist("Road trip", listOf(old), modified = 10)
            playlist("Gym", listOf(fresh, old), modified = 20)
        }
        val vm = model(ListTarget.OfTab(ListTarget.Tab.PLAYLISTS), ready(listOf(fresh, old)), kept)
        advanceUntilIdle()
        val items = vm.ready().model.items
        assertTrue(items[0] is LibraryItem.Header)
        // No listening yet: only Recently added of the smart playlists.
        val card = (items[1] as LibraryItem.Cards).rows.single()
        assertEquals(SmartList.RECENTLY_ADDED, card.smart)
        assertEquals("1 songs", card.count)
        // Then the user's, changed last first, with how many songs each has at the end of its line.
        val rows = items.filterIsInstance<LibraryItem.PlaylistRow>()
        assertEquals(listOf("Gym" to "2 songs", "Road trip" to "1 songs"), rows.map { it.title to it.count })
        assertTrue("no headings between them", items.none { it is LibraryItem.Section || it is LibraryItem.Nothing })
        vm.setSort(PlaylistSort.NAME.word)
        advanceUntilIdle()
        assertEquals(listOf("Gym", "Road trip"), vm.ready().model.items.filterIsInstance<LibraryItem.PlaylistRow>().map { it.title })
    }

    @Test
    fun withNoPlaylistOfYourOwnTheTabSaysSoUnderTheCards() = runTest(main) {
        val vm = model(ListTarget.OfTab(ListTarget.Tab.PLAYLISTS), ready(listOf(song(1))), Kept())
        advanceUntilIdle()
        val items = vm.ready().model.items
        assertTrue(items[1] is LibraryItem.Cards)
        assertTrue(items[2] is LibraryItem.Nothing)
        assertEquals(LibraryItem.End, items[3])
    }

    @Test
    fun mostAndRecentlyPlayedComeFromTheListening() = runTest(main) {
        val a = song(1, "A")
        val b = song(2, "B")
        val kept = Kept().apply {
            history = listOf(
                StoredBucket(month = "2026-12", tracks = listOf(TrackEntry(a.storeKey, plays = 1, last = 50), TrackEntry(b.storeKey, plays = 3, last = 40))),
                StoredBucket(month = "2026-11", tracks = listOf(TrackEntry(a.storeKey, plays = 1, last = 10))),
            )
        }
        val vm = model(ListTarget.OfSmart(SmartList.MOST_PLAYED), ready(listOf(a, b)), kept)
        advanceUntilIdle()
        assertEquals(listOf("B", "A"), vm.ready().model.songs.map { it.title })
        val page = vm.ready().page
        assertEquals("no header: the name and how many songs, in the bar", PageArt.NONE, page?.art)
        assertEquals("2 songs", page?.line)
        assertNull("nothing says whose they are: no cards", vm.ready().model.items.firstOrNull { it is LibraryItem.TopCards })
        val recent = model(ListTarget.OfSmart(SmartList.RECENTLY_PLAYED), ready(listOf(a, b)), kept)
        advanceUntilIdle()
        assertEquals(listOf("A", "B"), recent.ready().model.songs.map { it.title })
    }

    @Test
    fun customOrderAloneAllowsDraggingPlaylists() = runTest(main) {
        val kept = Kept().apply {
            playlist("One", emptyList())
            playlist("Two", emptyList())
        }
        val vm = model(ListTarget.OfTab(ListTarget.Tab.PLAYLISTS), ready(emptyList()), kept)
        advanceUntilIdle()
        assertFalse(vm.canReorder)
        vm.setSort(PlaylistSort.CUSTOM.word)
        advanceUntilIdle()
        assertTrue(vm.canReorder)
        val rows = vm.ready().model.items.filterIsInstance<LibraryItem.PlaylistRow>().filter { it.playlistId != null }
        vm.saveOrder(rows.reversed())
        advanceUntilIdle()
        assertEquals(listOf("Two", "One"), kept.playlists.value!!.map { it.title })
    }

    @Test
    fun deletingPlaylistsBySelectionWithUndo() = runTest(main) {
        val kept = Kept().apply {
            playlist("One", emptyList())
            playlist("Two", emptyList())
        }
        val vm = model(ListTarget.OfTab(ListTarget.Tab.PLAYLISTS), ready(emptyList()), kept)
        val seen = events(vm)
        advanceUntilIdle()
        val one = vm.ready().model.items.filterIsInstance<LibraryItem.PlaylistRow>().first { it.title == "One" }
        val smart = vm.ready().model.items.filterIsInstance<LibraryItem.Cards>().single().rows.first()
        assertFalse("smart playlists are not selected", LibraryItem.selectable(smart))
        vm.startSelection(one.id)
        vm.onSelection(SelectionAction.REMOVE)
        advanceUntilIdle()
        assertFalse(vm.selection.value.active)
        assertEquals(listOf("Two"), kept.playlists.value!!.map { it.title })
        vm.undoPlaylists((seen.single() as Event.PlaylistsDeleted).removed)
        advanceUntilIdle()
        assertEquals(listOf("One", "Two"), kept.playlists.value!!.map { it.title })
    }

    // A playlist's page.

    @Test
    fun aPlaylistPageGreysWhatIsGoneAndRemovesIt() = runTest(main) {
        val a = song(1, "A")
        val gone = song(2, "Gone")
        val kept = Kept()
        val id = kept.playlist("Mix", listOf(a, gone, a))
        val vm = model(ListTarget.OfPlaylist(id), ready(listOf(a)), kept)
        val seen = events(vm)
        advanceUntilIdle()
        val ready = vm.ready()
        assertEquals("Mix", ready.page?.title)
        assertEquals(listOf(false, true, false), ready.model.rows().map { it.missing })
        assertEquals("the same song twice is two rows", 3, ready.model.rows().map { it.id }.distinct().size)
        assertEquals(listOf(a, a), ready.model.songs)
        assertTrue(vm.hasMissing)
        vm.removeMissing()
        advanceUntilIdle()
        assertEquals(2, vm.ready().model.rows().size)
        assertTrue(seen.single() is Event.EntriesRemoved)
    }

    @Test
    fun aDraggedPlaylistKeepsItsNewOrder() = runTest(main) {
        val a = song(1, "A")
        val b = song(2, "B")
        val kept = Kept()
        val id = kept.playlist("Mix", listOf(a, b))
        val vm = model(ListTarget.OfPlaylist(id), ready(listOf(a, b)), kept)
        advanceUntilIdle()
        assertTrue(vm.canReorder)
        vm.saveOrder(vm.ready().model.items.reversed())
        advanceUntilIdle()
        assertEquals(listOf("B", "A"), vm.ready().model.rows().map { it.song.title })
    }

    @Test
    fun aPlaylistSortedAnotherWayKeepsItsOwnOrder() {
        // As on a phone, where the page's list is asked for while its view model is still being made.
        val main = UnconfinedTestDispatcher()
        Dispatchers.setMain(main)
        runTest(main) {
            val a = song(1, "A")
            val b = song(2, "B")
            val kept = Kept()
            val id = kept.playlist("Mix", listOf(b, a))
            val vm = model(ListTarget.OfPlaylist(id), ready(listOf(a, b)), kept, compute = main)
            advanceUntilIdle()
            assertEquals(listOf("B", "A"), vm.ready().model.rows().map { it.song.title })
            vm.setSort(com.fahadali.onemusic.engine.library.TrackSort.NAME.word)
            advanceUntilIdle()
            assertEquals(listOf("A", "B"), vm.ready().model.rows().map { it.song.title })
            assertFalse("nothing to drag there", vm.canReorder)
            vm.saveOrder(vm.ready().model.items)
            vm.setSort("")
            advanceUntilIdle()
            assertEquals(listOf("B", "A"), vm.ready().model.rows().map { it.song.title })
        }
    }

    @Test
    fun aDeletedPlaylistsPageIsGone() = runTest(main) {
        val kept = Kept()
        val id = kept.playlist("Mix", emptyList())
        val vm = model(ListTarget.OfPlaylist(id), ready(emptyList()), kept)
        advanceUntilIdle()
        kept.deletePlaylists(listOf(id))
        advanceUntilIdle()
        assertEquals(ListUi.Gone, vm.ui.value)
    }

    // An album's and an artist's page.

    @Test
    fun anAlbumPageByDiscWithTrackNumbersAndMoreByTheArtist() = runTest(main) {
        val songs = listOf(
            song(1, "One", album = "Double", track = 1, disc = 1),
            song(2, "Two", album = "Double", track = 2, disc = 1),
            song(3, "Three", album = "Double", track = 1, disc = 2),
            song(4, "Other", album = "Single"),
        )
        val library = ready(songs)
        val album = library.albums.first { it.title == "Double" }
        val vm = model(ListTarget.OfGroup(album.key), library, Kept())
        advanceUntilIdle()
        val ready = vm.ready()
        val items = ready.model.items
        assertEquals(listOf("Disc 1", "Disc 2"), items.filterIsInstance<LibraryItem.Section>().map { it.label })
        assertEquals(listOf("More by Artist"), items.filterIsInstance<LibraryItem.ShelfTitle>().map { it.label })
        assertEquals(listOf("1", "2", "1"), ready.model.rows().map { it.number })
        assertEquals(listOf("Single"), items.filterIsInstance<LibraryItem.Shelf>().single().cards.map { it.title })
        assertEquals(PageArt.COVER, ready.page?.art)
        assertEquals(LibraryGroups.artistKey("Artist"), ready.page?.subtitleKey)
        // How long it is, in the header; nothing over the songs or under them.
        assertEquals("9:00", ready.page?.line)
        // One artist throughout: a song's row says its length at the end and nothing under its name.
        assertTrue(ready.model.rows().all { it.subtitle.isEmpty() && !it.length.isNullOrEmpty() })
        assertTrue(items.first() is LibraryItem.Header)
        assertTrue(items.none { it is LibraryItem.Caption })
    }

    @Test
    fun anArtistPageShowsTheirSongsByAlbumAndTheAlbumsInATabOfTheirOwn() = runTest(main) {
        val songs = listOf(
            song(1, "One", album = "First", track = 2), song(2, "Two", album = "Second"), song(3, "Three", album = "First", track = 1),
            song(4, "Guest", album = "First", artist = "Other").copy(albumArtist = "Artist"),
        )
        val library = ready(songs)
        val artist = library.artists.first { it.title == "Artist" }
        val vm = model(ListTarget.OfGroup(artist.key), library, Kept())
        advanceUntilIdle()
        val ready = vm.ready()
        assertEquals("only their name, in the bar", PageArt.NONE, ready.page?.art)
        assertEquals(listOf("First", "Second"), ready.model.items.filterIsInstance<LibraryItem.AlbumHead>().map { it.album.title })
        assertEquals("their own songs, in the album's order", listOf("Three", "One", "Two"), ready.model.rows().map { it.song.title })
        assertEquals("a dash where the file names no number", listOf("1", "2", "-"), ready.model.rows().map { it.number })
        assertFalse("no other order", vm.canSort)
        val albums = model(ListTarget.OfArtistAlbums(artist.key), library, Kept())
        advanceUntilIdle()
        assertTrue(albums.ready().model.grid)
        assertEquals(setOf("First", "Second"), albums.ready().model.items.filterIsInstance<LibraryItem.Tile>().map { it.group.title }.toSet())
    }

    @Test
    fun mostPlayedLeadsWithTheArtistAndTheAlbumPlayedMost() = runTest(main) {
        val a = song(1, "A", artist = "Lena", album = "Harbour")
        val b = song(2, "B", artist = "Lena", album = "Atlas")
        val c = song(3, "C", artist = "Milo", album = "Grass")
        fun heard(song: Song, plays: Int) = TrackEntry(song.storeKey, title = song.title, artist = song.artist, album = song.albumName, plays = plays, last = 1)
        val kept = Kept().apply { history = listOf(StoredBucket(month = "2026-12", tracks = listOf(heard(a, 3), heard(b, 4), heard(c, 5)))) }
        val vm = model(ListTarget.OfSmart(SmartList.MOST_PLAYED), ready(listOf(a, b, c)), kept)
        advanceUntilIdle()
        val items = vm.ready().model.items
        val cards = (items.first() as LibraryItem.TopCards).cards
        assertEquals("two songs of hers together, one album of his", listOf("Lena", "Grass"), cards.map { it.name })
        assertEquals("known by the one played most", listOf("B", "C"), cards.map { it.song.title })
        assertTrue("then the line with Shuffle and Play", items[1] is LibraryItem.Header)
        assertEquals(listOf("C", "B", "A"), vm.ready().model.songs.map { it.title })
    }

    @Test
    fun aPlaylistsPageHasOneCoverAndSaysHowManySongs() = runTest(main) {
        val songs = listOf(song(1), song(2))
        val kept = Kept()
        val id = kept.playlist("Mix", songs)
        val vm = model(ListTarget.OfPlaylist(id), ready(songs), kept)
        advanceUntilIdle()
        val page = vm.ready().page!!
        assertEquals(PageArt.COVER, page.art)
        assertEquals(1, page.arts.size)
        assertEquals("2 songs", page.line)
        assertNull(page.subtitle)
    }

    @Test
    fun aRemovedAlbumIsGone() = runTest(main) {
        val vm = model(ListTarget.OfGroup(LibraryGroups.albumKey("Artist", "Nothing")), ready(listOf(song(1))), Kept())
        advanceUntilIdle()
        assertEquals(ListUi.Gone, vm.ui.value)
    }

    // Selection actions.

    @Test
    fun selectionPlaysAndQueuesInListOrderThenEnds() = runTest(main) {
        val songs = listOf(song(1, "Alpha"), song(2, "Bravo"), song(3, "Charlie"))
        val plays = Plays()
        val vm = model(ListTarget.OfTab(ListTarget.Tab.TRACKS), ready(songs), Kept(), plays)
        advanceUntilIdle()
        val rows = vm.ready().model.rows()
        vm.startSelection(rows[2].id)
        vm.toggleSelected(rows[0].id)
        assertEquals(2, vm.selection.value.count)
        vm.onSelection(SelectionAction.PLAY)
        advanceUntilIdle()
        assertEquals(listOf("Alpha", "Charlie"), plays.all.single().map { it.title })
        assertFalse(vm.selection.value.active)
        vm.startSelection()
        vm.selectAll(true)
        vm.onSelection(SelectionAction.PLAY_NEXT)
        advanceUntilIdle()
        assertEquals(3, plays.queued.single().first.size)
        assertTrue(plays.queued.single().second)
    }

    @Test
    fun selectedAlbumsStandForTheirSongs() = runTest(main) {
        val songs = listOf(song(1, "A", album = "X"), song(2, "B", album = "X"), song(3, "C", album = "Y"))
        val vm = model(ListTarget.OfTab(ListTarget.Tab.ALBUMS), ready(songs), Kept())
        val seen = events(vm)
        advanceUntilIdle()
        val x = vm.ready().model.items.first {
            (it as? LibraryItem.GroupRow)?.group?.title == "X" || (it as? LibraryItem.Tile)?.group?.title == "X"
        }
        vm.startSelection(x.id)
        vm.onSelection(SelectionAction.ADD_TO_PLAYLIST)
        advanceUntilIdle()
        assertEquals(2, (seen.single() as Event.AddToPlaylist).songs.size)
    }

    @Test
    fun selectedSongsGoToFavouritesAndDeletionAsksThePage() = runTest(main) {
        val songs = listOf(song(1), song(2))
        val kept = Kept()
        val vm = model(ListTarget.OfTab(ListTarget.Tab.TRACKS), ready(songs), kept)
        val seen = events(vm)
        advanceUntilIdle()
        vm.startSelection()
        vm.selectAll(true)
        vm.onSelection(SelectionAction.FAVOURITE)
        advanceUntilIdle()
        assertEquals(Event.FavouritesAdded(2, 2), seen.last())
        assertEquals(2, kept.favourites.value!!.size)
        vm.startSelection()
        vm.selectAll(true)
        vm.onSelection(SelectionAction.DELETE)
        advanceUntilIdle()
        assertEquals(2, (seen.last() as Event.Delete).songs.size)
    }

    @Test
    fun rowsThatGoAwayLeaveTheSelection() = runTest(main) {
        val a = song(1)
        val b = song(2)
        val source = FakeSource(ready(listOf(a, b)))
        val vm = LibraryListViewModel(
            ListTarget.OfTab(ListTarget.Tab.TRACKS), source, settings,
            { LibraryLists(LibraryListsTest.Words, PlainLetters, LibrarySort(Locale.ENGLISH)) }, Plays(),
            sourceTitle = { it ?: "Tab" }, compute = main,
        ).also { it.setAccess(true) }
        advanceUntilIdle()
        vm.startSelection()
        vm.selectAll(true)
        source.flow.value = ready(listOf(a), revision = 2)
        advanceUntilIdle()
        assertEquals(1, vm.selection.value.count)
        assertNull(vm.ready().model.rows().firstOrNull { it.song == b })
    }
}
