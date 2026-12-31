package com.fahadali.onemusic.ui.search

import com.fahadali.onemusic.engine.library.GroupKind
import com.fahadali.onemusic.engine.library.LibraryGroups
import com.fahadali.onemusic.engine.library.LibrarySort
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.library.PlainLetters
import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.client.BulkQueueResult
import com.fahadali.onemusic.engine.playback.client.QueueAddResult
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.search.SearchEntry
import com.fahadali.onemusic.engine.search.SearchKind
import com.fahadali.onemusic.engine.search.toSong
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.youtube.model.BrowseItem
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.model.SearchResult
import com.fahadali.onemusic.ui.library.LibraryListsTest
import com.fahadali.onemusic.ui.library.LibrarySource
import com.fahadali.onemusic.ui.library.MemoryPrefs
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.LibraryListViewModel
import com.fahadali.onemusic.ui.library.list.LibraryLists
import com.fahadali.onemusic.ui.library.list.ListPlayback
import com.fahadali.onemusic.ui.library.list.ListTarget
import com.fahadali.onemusic.ui.library.list.ListUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale

/**
 * The search page: recent searches while nothing is typed, results by kind a moment after the last key (best matches first, a few of
 * each with See all, filters), what goes into the recent searches, and what tapping one does. Built off the main thread like every list.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

    private val main = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(main)

    @After
    fun tearDown() = Dispatchers.resetMain()

    object Words : SearchText {
        override fun heading(filter: SearchFilter) = filter.name
        override fun seeAll(filter: SearchFilter, count: Int) = "See all $count"
        override val recentHeading = "Recent"
        override val clearAll = "Clear all"
        override val recentsEmpty = "Nothing yet"
        override val recentsOff = "Off"
        override fun kind(kind: SearchKind) = kind.name
        override val videoWord = "Video"
        override val topHeading = "Top"
        override val phoneHeading = "Phone"
        override val suggestionsHeading = "Suggestions"
        override val browseHeading = "Browse"
        override fun browseLink(link: SearchLink) = link.name
        override fun showAll(heading: String) = "Show all $heading"
        override val offlineCaption = "Offline caption"
        override val onlineFailed = "Failed"
        override val moreFailed = "More failed"
        override val retry = "Retry"
        override fun moreFor(title: String) = "More $title"
    }

    private fun song(n: Int, title: String, artist: String = "Artist", album: String? = "Album") = Song(
        videoId = "content://media/external/audio/media/$n",
        title = title,
        artist = artist,
        thumbnailUrl = null,
        albumName = album,
        localUri = "content://media/external/audio/media/$n",
        localPath = "/storage/emulated/0/Music/$artist/$title.mp3",
        localId = n.toLong(),
        durationText = "3:00",
    )

    private val songs = listOf(
        song(1, "Blue Hour", "Lena Marsh", "Harbour Songs"),
        song(2, "Midnight Blue", "Ada Ferreira", "Lanterns"),
        song(3, "Bluebird", "Milo Reyes", "Long Grass"),
        song(4, "Feeling Blue", "Lena Marsh", "Harbour Songs"),
        song(5, "Café Noir", "Ada Ferreira", "Lanterns"),
        song(6, "Driftwood", "Blue Lagoon Band", "Tides"),
    )

    private fun ready(list: List<Song>): LibraryState.Ready {
        val sorted = list.sortedBy { it.title }
        val albums = LibraryGroups.albumsOf(sorted, Locale.ENGLISH)
        return LibraryState.Ready(
            sorted, albums, LibraryGroups.artistsOf(sorted, albums, Locale.ENGLISH), LibraryGroups.foldersOf(sorted, Locale.ENGLISH),
            1, fromCache = false,
        )
    }

    private class FakeSource(initial: LibraryState) : LibrarySource {
        val flow = MutableStateFlow(initial)
        override val state: Flow<LibraryState> = flow
        override suspend fun current(): LibraryState = flow.first { it !is LibraryState.Loading }
        override fun refresh() = Unit
    }

    private class Recents : SearchRecents {
        val list = MutableStateFlow<List<SearchEntry>>(emptyList())
        val on = MutableStateFlow(true)
        override val entries: StateFlow<List<SearchEntry>> = list
        override val enabled: Flow<Boolean> = on
        override suspend fun load() = Unit
        override suspend fun record(entry: SearchEntry) {
            if (!on.value) return
            list.value = listOf(entry) + list.value.filterNot { it.kind == entry.kind && it.key.equals(entry.key, ignoreCase = true) }
        }

        override suspend fun recordQuery(text: String) = record(SearchEntry(SearchKind.QUERY, text, text))
        override suspend fun remove(entry: SearchEntry) {
            list.value = list.value.filterNot { it.kind == entry.kind && it.key == entry.key }
        }

        override suspend fun clear() {
            list.value = emptyList()
        }
    }

    private class Plays : ListPlayback {
        val tapped = ArrayList<Pair<List<Song>, Int>>()
        val sources = ArrayList<QueueSource>()
        override suspend fun play(songs: List<Song>, index: Int, source: QueueSource): QueueAddResult {
            tapped += songs to index
            sources += source
            return QueueAddResult.PLAYING
        }

        override suspend fun playAll(songs: List<Song>, start: Int, shuffle: Boolean, source: QueueSource) = true
        override suspend fun addToQueue(song: Song, next: Boolean, source: QueueSource) = QueueAddResult.ADDED
        override suspend fun addAllToQueue(songs: List<Song>, next: Boolean, source: QueueSource) = BulkQueueResult(songs.size, 0)
    }

    private val recents = Recents()
    private val plays = Plays()
    private val source = FakeSource(ready(songs))

    private fun model() = LibraryListViewModel(
        ListTarget.OfSearch, source, SettingsStore(MemoryPrefs()),
        { LibraryLists(LibraryListsTest.Words, PlainLetters, LibrarySort(Locale.ENGLISH)) }, plays,
        sourceTitle = { it ?: "Search" }, compute = main, recents = recents, searchText = { Words },
    )

    private val connected = MutableStateFlow(true)
    private val account = MutableStateFlow(false)
    private val asked = ArrayList<String>()
    private val typed = ArrayList<String>()
    private var answer: (String) -> Result<List<Song>> = { q -> Result.success(List(3) { online("${q}track$it", "$q online $it") }) }

    private fun online(id: String, title: String) =
        Song(videoId = id.filter { it.isLetterOrDigit() }.padEnd(11, 'x').take(11), title = title, artist = "Band", thumbnailUrl = null)

    /** YouTube Music as the tests see it: songs (All's first row its top result), suggestions and one suggested album. */
    private val search = object : OnlineSongSearch {
        override suspend fun songs(query: String): Result<List<Song>> {
            asked += query
            return answer(query)
        }

        override suspend fun suggestions(input: String): Result<List<String>> {
            typed += input
            return Result.success(listOf(input, "$input lyrics", "${input.uppercase()} LYRICS", "$input remix"))
        }

        override suspend fun typeahead(input: String): Result<List<SearchResult>> =
            Result.success(listOf(SearchResult.Browse(BrowseItem("MPREb_$input", "$input album", "Album • Band", null, BrowseType.ALBUM))))
    }

    private fun onlineModel(settings: SettingsStore = SettingsStore(MemoryPrefs())) = LibraryListViewModel(
        ListTarget.OfSearch, source, settings,
        { LibraryLists(LibraryListsTest.Words, PlainLetters, LibrarySort(Locale.ENGLISH)) }, plays,
        sourceTitle = { it ?: "Search" }, compute = main, recents = recents, searchText = { Words },
        onlineSearch = search, online = connected, signedIn = account,
    )

    private fun LibraryListViewModel.ready() = ui.value as ListUi.Ready

    private fun LibraryListViewModel.titles(): List<String> = ready().model.items.mapNotNull {
        when (it) {
            is LibraryItem.SongRow -> it.song.title
            is LibraryItem.GroupRow -> it.group.title
            is LibraryItem.Section -> "[${it.label}]"
            is LibraryItem.SectionAction -> "[${it.label}]"
            is LibraryItem.TopResult -> "*${it.title}"
            is LibraryItem.Suggestion -> "?${it.text}"
            is LibraryItem.OnlineRow -> it.page.title
            is LibraryItem.Spinner -> "~"
            is LibraryItem.Caption -> "{${it.text}}"
            is LibraryItem.Status -> "!${it.text}"
            else -> null
        }
    }

    @Test
    fun nothingTypedShowsTheRecentSearchesOrAHint() = runTest(main) {
        val vm = model()
        advanceUntilIdle()
        val hint = vm.ready().model.items.single() as LibraryItem.Caption
        assertEquals("Nothing yet", hint.text)
        assertTrue("in the middle of the page", hint.alone)
        recents.on.value = false
        advanceUntilIdle()
        assertEquals("Off", (vm.ready().model.items.single() as LibraryItem.Caption).text)
        recents.on.value = true
        recents.list.value = listOf(SearchEntry(SearchKind.QUERY, "blue", "blue"), SearchEntry(SearchKind.ALBUM, "k", "Lanterns", "Ada"))
        advanceUntilIdle()
        val items = vm.ready().model.items
        assertTrue(items.first() is LibraryItem.SectionAction)
        val rows = items.filterIsInstance<LibraryItem.Recent>()
        assertEquals(listOf("blue", "Lanterns"), rows.map { it.entry.title })
        assertEquals(listOf(null, "ALBUM · Ada"), rows.map { it.subtitle })
        assertEquals(items.last(), LibraryItem.End)
    }

    @Test
    fun resultsComeAMomentAfterTheLastKeyBestMatchesFirst() = runTest(main) {
        val vm = model()
        advanceUntilIdle()
        vm.setQuery("b")
        vm.setQuery("bl")
        vm.setQuery("blue")
        runCurrent()
        advanceTimeBy(LibraryListViewModel.SEARCH_SETTLE_MS - 10)
        runCurrent()
        assertEquals("not before the words settle", "", vm.ready().search?.query)
        advanceUntilIdle()
        assertEquals("blue", vm.ready().search?.query)
        // Names starting with the words first, then a word starting with them, then the rest (an artist's name).
        val found = vm.ready().model.songs.map { it.title }
        assertEquals(listOf("Blue Hour", "Bluebird", "Feeling Blue", "Midnight Blue", "Driftwood"), found)
        // "All": the first three songs, then each other kind that found something (an album by its artist's name too).
        val titles = vm.titles()
        assertEquals(listOf("[SONGS]", "Blue Hour", "Bluebird", "Feeling Blue", "[ALBUMS]", "Tides", "[ARTISTS]", "Blue Lagoon Band"), titles.take(8))
        // An arrow only where there is more than is shown.
        val more = vm.ready().model.items.filterIsInstance<LibraryItem.SectionAction>().single()
        assertEquals(LibraryItem.SectionAction("SONGS", "See all 5", more.id, SearchFilter.PHONE), more)
        assertEquals(
            mapOf(SearchFilter.SONGS to 5, SearchFilter.ALBUMS to 1, SearchFilter.ARTISTS to 1, SearchFilter.FOLDERS to 1, SearchFilter.PLAYLISTS to 0),
            vm.ready().search?.counts,
        )
        assertEquals(LibraryItem.End, vm.ready().model.items.last())
    }

    @Test
    fun accentsCaseAndWordOrderAreSetAside() = runTest(main) {
        val vm = model()
        vm.setQuery("noir CAFE")
        advanceUntilIdle()
        assertEquals(listOf("Café Noir"), vm.ready().model.songs.map { it.title })
        vm.setQuery("lena harbour")
        advanceUntilIdle()
        assertTrue("an album by name and artist", vm.titles().contains("Harbour Songs"))
        assertEquals(setOf("Blue Hour", "Feeling Blue"), vm.ready().model.songs.map { it.title }.toSet())
        val line = vm.ready().model.items.filterIsInstance<LibraryItem.SongRow>().first { it.song.title == "Blue Hour" }.subtitle
        assertEquals("the line names the artist and the album", "Lena Marsh · Harbour Songs", line)
    }

    @Test
    fun onThisPhoneShowsEveryResultAndTheTabIsKeptForNewWords() = runTest(main) {
        val vm = model()
        vm.setQuery("blue")
        advanceUntilIdle()
        // Without YouTube Music the tabs are the phone's own.
        assertEquals(listOf(SearchFilter.ALL, SearchFilter.PHONE, SearchFilter.FOLDERS), vm.ready().search?.filters)
        vm.setFilter(SearchFilter.PHONE)
        advanceUntilIdle()
        assertEquals(5, vm.ready().model.items.count { it is LibraryItem.SongRow })
        assertFalse("nothing more to show", vm.ready().model.items.any { it is LibraryItem.SectionAction })
        assertEquals(5, vm.ready().model.songs.size)
        vm.setFilter(SearchFilter.FOLDERS)
        advanceUntilIdle()
        assertTrue("no songs to play under folders", vm.ready().model.songs.isEmpty())
        vm.setQuery("bluebird")
        advanceUntilIdle()
        assertEquals("no folder found: All", SearchFilter.ALL, vm.ready().search?.shown)
        vm.setFilter(SearchFilter.PHONE)
        vm.setQuery("lena")
        advanceUntilIdle()
        assertEquals("kept for new words", SearchFilter.PHONE, vm.ready().search?.shown)
    }

    @Test
    fun youTubeMusicTabsGoOfflineAndOnlySongsOnThePhoneAreSearched() = runTest(main) {
        connected.value = false
        val vm = onlineModel()
        vm.setQuery("blue")
        advanceUntilIdle()
        val summary = vm.ready().search!!
        assertFalse("offline: results as typed", summary.typing)
        assertTrue("the YouTube Music tabs are not there", summary.filters.none { it in SearchFilter.ONLINE_ONLY })
        assertTrue(summary.disabled.isEmpty())
        assertEquals("{Offline caption}", vm.titles().first())
        assertTrue(vm.titles().contains("Blue Hour"))
        assertTrue(asked.isEmpty())
        vm.setFilter(SearchFilter.SONGS)
        advanceUntilIdle()
        assertEquals("a greyed tab is not shown", SearchFilter.ALL, vm.ready().search?.shown)
    }

    @Test
    fun nothingFoundIsAnEmptyList() = runTest(main) {
        val vm = model()
        vm.setQuery("zzz")
        advanceUntilIdle()
        assertTrue(vm.ready().model.items.isEmpty())
        assertFalse(vm.ready().search!!.hasResults)
        vm.setQuery("")
        advanceUntilIdle()
        assertTrue("cleared: recent searches at once", vm.ready().model.items.single() is LibraryItem.Caption)
    }

    @Test
    fun aTappedResultAndSearchedWordsGoIntoTheRecentSearches() = runTest(main) {
        val vm = model()
        vm.setQuery("bluebird")
        advanceUntilIdle()
        val row = vm.ready().model.items.filterIsInstance<LibraryItem.SongRow>().single()
        vm.recordResult(row)
        vm.play(row)
        advanceUntilIdle()
        assertEquals(SearchEntry(SearchKind.TRACK, row.song.localUri!!, "Bluebird", "Milo Reyes"), recents.list.value.single())
        assertEquals(PlaybackSourceType.SEARCH, plays.sources.single().type)
        vm.submit()
        advanceUntilIdle()
        assertEquals(SearchKind.QUERY, recents.list.value.first().kind)
        assertTrue(vm.search.value.submitted)
        val artist = model().let { other ->
            other.setQuery("lagoon")
            advanceUntilIdle()
            other.ready().model.items.filterIsInstance<LibraryItem.GroupRow>().first { it.group.kind == GroupKind.ARTIST }
        }
        vm.recordResult(artist)
        advanceUntilIdle()
        assertEquals(SearchKind.ARTIST, recents.list.value.first().kind)
        assertEquals(artist.group.key, recents.list.value.first().key)
    }

    @Test
    fun recentSearchesAreRemovedOneByOneOrAllAtOnce() = runTest(main) {
        recents.list.value = listOf(SearchEntry(SearchKind.QUERY, "a", "a"), SearchEntry(SearchKind.QUERY, "b", "b"))
        val vm = model()
        advanceUntilIdle()
        vm.removeRecent(recents.list.value.first())
        advanceUntilIdle()
        assertEquals(listOf("b"), vm.ready().model.items.filterIsInstance<LibraryItem.Recent>().map { it.entry.key })
        vm.clearRecents()
        advanceUntilIdle()
        assertTrue(vm.ready().model.items.single() is LibraryItem.Caption)
    }

    @Test
    fun aRecentSongPlaysOnlyWhileItIsOnThePhone() = runTest(main) {
        val vm = model()
        advanceUntilIdle()
        vm.playRecent(SearchEntry(SearchKind.TRACK, songs[2].localUri!!, "Bluebird"))
        advanceUntilIdle()
        assertEquals(listOf("Bluebird"), plays.tapped.single().first.map { it.title })
        vm.playRecent(SearchEntry(SearchKind.TRACK, "content://media/external/audio/media/99", "Gone"))
        advanceUntilIdle()
        assertEquals(LibraryListViewModel.Event.NotOnPhone, vm.eventFlow.first())
        assertEquals("nothing more played", 1, plays.tapped.size)
    }

    @Test
    fun recentSearchesShowWhileTheLibraryIsStillBeingRead() = runTest(main) {
        source.flow.value = LibraryState.Loading
        recents.list.value = listOf(SearchEntry(SearchKind.QUERY, "a", "a"))
        val vm = model()
        advanceUntilIdle()
        assertEquals(1, vm.ready().model.items.count { it is LibraryItem.Recent })
    }

    @Test
    fun typingShowsThePhonesBestThenSuggestionsAndSearchesNothing() = runTest(main) {
        val vm = onlineModel()
        vm.setQuery("blue")
        advanceUntilIdle()
        assertTrue(vm.ready().search!!.typing)
        assertEquals(
            listOf(
                "[Phone]", "Blue Hour", "Bluebird", "Blue Lagoon Band",
                "[Suggestions]", "?blue", "blue album", "?blue lyrics", "?blue remix",
            ),
            vm.titles(),
        )
        assertEquals("the suggested album's line starts with its kind", "ALBUM · Band", vm.ready().model.items.filterIsInstance<LibraryItem.OnlineRow>().single().subtitle)
        assertTrue("nothing searched for while typing", asked.isEmpty())
        assertEquals(listOf("blue"), typed)
    }

    @Test
    fun suggestionsWaitForTheLastKeyAndNeverComeOffline() = runTest(main) {
        val vm = onlineModel()
        vm.setQuery("bl")
        runCurrent()
        advanceTimeBy(200)
        vm.setQuery("blu")
        runCurrent()
        advanceTimeBy(200)
        vm.setQuery("blue")
        advanceUntilIdle()
        assertEquals(listOf("blue"), typed)
        connected.value = false
        vm.setQuery("blues")
        advanceUntilIdle()
        assertEquals(listOf("blue"), typed)
        assertFalse(vm.titles().any { it.startsWith("?") })
    }

    @Test
    fun searchingShowsTheTopResultThenThePhonesBestThenEachKind() = runTest(main) {
        val vm = onlineModel()
        vm.setQuery("blue")
        advanceUntilIdle()
        vm.submit()
        advanceUntilIdle()
        assertEquals(listOf("blue"), asked)
        assertEquals(
            // IA 4.18: the top result, the phone's best, then each kind.
            listOf("[Top]", "*blue online 0", "[Phone]", "Blue Hour", "Bluebird", "Blue Lagoon Band", "[SONGS]", "blue online 1", "blue online 2"),
            vm.titles(),
        )
        val phone = vm.ready().model.items.filterIsInstance<LibraryItem.SectionAction>().single { it.filter == SearchFilter.PHONE }
        val items = vm.ready().model.items
        val songs = items.filterIsInstance<LibraryItem.SectionAction>().single { it.filter == SearchFilter.SONGS }
        assertTrue("the phone part comes before the songs", items.indexOf(phone) in 0 until items.indexOf(songs))
        assertFalse(vm.ready().model.items.any { it is LibraryItem.Spinner })
        assertEquals(LibraryItem.End, vm.ready().model.items.last())
        assertEquals(SearchKind.QUERY, recents.list.value.first().kind)
    }

    @Test
    fun aTapPlaysTheYouTubeMusicResultsFromThatRowAndKeepsIt() = runTest(main) {
        val vm = onlineModel()
        vm.setQuery("blue")
        vm.submit()
        advanceUntilIdle()
        val row = vm.ready().model.items.filterIsInstance<LibraryItem.SongRow>().first { it.online && it.index == 1 }
        vm.play(row)
        advanceUntilIdle()
        assertEquals(listOf("blue online 1", "blue online 2"), plays.tapped.single().first.map { it.title })
        assertEquals(1, plays.tapped.single().second)
        assertEquals(PlaybackSourceType.SEARCH, plays.sources.single().type)
        vm.recordResult(row)
        advanceUntilIdle()
        val kept = recents.list.value.first()
        assertEquals(SearchKind.TRACK, kept.kind)
        assertEquals("the song comes back from the entry", row.song.videoId, kept.toSong()?.videoId)
        val top = vm.ready().model.items.filterIsInstance<LibraryItem.TopResult>().single()
        vm.playOne(top.song!!)
        advanceUntilIdle()
        assertEquals(listOf("blue online 0"), plays.tapped.last().first.map { it.title })
    }

    @Test
    fun oneCharacterAsksNothing() = runTest(main) {
        val vm = onlineModel()
        vm.setQuery("b")
        vm.submit()
        advanceUntilIdle()
        assertTrue(asked.isEmpty())
        assertTrue(typed.isEmpty())
        assertFalse(vm.titles().contains("[Top]"))
    }

    @Test
    fun aFailureOffersTryAgain() = runTest(main) {
        answer = { Result.failure(java.io.IOException("refused")) }
        val vm = onlineModel()
        vm.setQuery("zzz")
        vm.submit()
        advanceUntilIdle()
        val failed = vm.ready().model.items.filterIsInstance<LibraryItem.Status>().single()
        assertEquals("Failed", failed.text)
        assertEquals("Retry", failed.action)
        assertTrue("the status row alone is something to show", vm.ready().search!!.hasResults)

        answer = { q -> Result.success(listOf(online("again", "$q again"), online("again2", "$q again 2"))) }
        vm.retryOnline()
        advanceUntilIdle()
        assertTrue(vm.titles().contains("zzz again 2"))
        assertEquals(2, asked.size)
    }
}
