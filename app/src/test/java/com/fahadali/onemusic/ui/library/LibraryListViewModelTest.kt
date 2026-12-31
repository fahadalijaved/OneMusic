package com.fahadali.onemusic.ui.library

import com.fahadali.onemusic.engine.library.LetterIndex
import com.fahadali.onemusic.engine.library.LibraryGroups
import com.fahadali.onemusic.engine.library.LibrarySort
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.library.PlainLetters
import com.fahadali.onemusic.engine.library.TrackSort
import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.client.BulkQueueResult
import com.fahadali.onemusic.engine.playback.client.QueueAddResult
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.LibraryListViewModel
import com.fahadali.onemusic.ui.library.list.LibraryLists
import com.fahadali.onemusic.ui.library.list.ListPlayback
import com.fahadali.onemusic.ui.library.list.ListTarget
import com.fahadali.onemusic.ui.library.list.ListUi
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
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
import java.util.Collections
import java.util.Locale
import java.util.concurrent.Executors

/** A library page's state: nothing before the permission, a build per library or sort change, off the main thread, and its taps. */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryListViewModelTest {

    private val main = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(main)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun song(n: Int, title: String = "Song $n", album: String? = "Album") = Song(
        videoId = "content://media/external/audio/media/$n",
        title = title,
        artist = "Artist",
        thumbnailUrl = null,
        albumName = album,
        localUri = "content://media/external/audio/media/$n",
        localPath = "/storage/emulated/0/Music/Folder/$title.mp3",
        localId = n.toLong(),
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
        var refreshes = 0
        override val state: Flow<LibraryState> = flow
        override suspend fun current(): LibraryState = flow.first { it !is LibraryState.Loading }
        override fun refresh() {
            refreshes++
        }
    }

    private class Plays : ListPlayback {
        var answer = QueueAddResult.PLAYING
        val tapped = ArrayList<Pair<List<Song>, Int>>()
        val all = ArrayList<Triple<List<Song>, Int, Boolean>>()
        val sources = ArrayList<QueueSource>()
        val bulk = ArrayList<List<Song>>()

        override suspend fun play(songs: List<Song>, index: Int, source: QueueSource): QueueAddResult {
            tapped += songs to index
            sources += source
            return answer
        }

        override suspend fun playAll(songs: List<Song>, start: Int, shuffle: Boolean, source: QueueSource): Boolean {
            all += Triple(songs, start, shuffle)
            sources += source
            return true
        }

        override suspend fun addToQueue(song: Song, next: Boolean, source: QueueSource) = answer

        override suspend fun addAllToQueue(songs: List<Song>, next: Boolean, source: QueueSource): BulkQueueResult {
            bulk += songs
            return BulkQueueResult(added = songs.size, alreadyQueued = 0)
        }
    }

    private val settings = SettingsStore(MemoryPrefs())

    private fun model(
        source: LibrarySource,
        target: ListTarget = ListTarget.OfTab(ListTarget.Tab.TRACKS),
        plays: ListPlayback = Plays(),
        compute: CoroutineDispatcher = main,
        letters: LetterIndex = PlainLetters,
    ) = LibraryListViewModel(
        target, source, settings, { LibraryLists(LibraryListsTest.Words, letters, LibrarySort(Locale.ENGLISH)) }, plays,
        sourceTitle = { it ?: "Tracks" }, compute = compute,
    )

    private fun LibraryListViewModel.ready() = ui.value as ListUi.Ready

    @Test
    fun nothingShowsWithoutThePermission() = runTest(main) {
        val vm = model(FakeSource(ready(listOf(song(1)))))
        advanceUntilIdle()
        assertEquals(ListUi.Waiting, vm.ui.value)
        vm.setAccess(true)
        advanceUntilIdle()
        assertEquals(1, vm.ready().model.songs.size)
        vm.setAccess(false)
        advanceUntilIdle()
        assertEquals(ListUi.Waiting, vm.ui.value)
    }

    @Test
    fun aSpinnerUntilTheFirstReadThenEveryChangeBuildsAgain() = runTest(main) {
        val source = FakeSource(LibraryState.Loading)
        val vm = model(source)
        vm.setAccess(true)
        advanceUntilIdle()
        assertEquals(ListUi.Loading, vm.ui.value)
        source.flow.value = ready(listOf(song(1), song(2)))
        advanceUntilIdle()
        val first = vm.ready().model
        assertEquals(2, first.songs.size)
        source.flow.value = ready(listOf(song(1), song(2), song(3)), revision = 2)
        advanceUntilIdle()
        val second = vm.ready().model
        assertEquals(3, second.songs.size)
        assertTrue("each build is a new revision", second.revision > first.revision)
    }

    @Test
    fun theSortAndItsDirectionComeFromSettingsAndRebuild() = runTest(main) {
        val vm = model(FakeSource(ready(listOf(song(1, "Bravo"), song(2, "Alpha"), song(3, "Charlie")))))
        vm.setAccess(true)
        advanceUntilIdle()
        fun titles() = vm.ready().model.songs.map { it.title }
        assertEquals(listOf("Alpha", "Bravo", "Charlie"), titles())
        vm.setReversed(true)
        advanceUntilIdle()
        assertEquals(listOf("Charlie", "Bravo", "Alpha"), titles())
        assertTrue(settings[Keys.TRACKS_DESCENDING])
        vm.setSort(TrackSort.DURATION.word)
        advanceUntilIdle()
        assertEquals(TrackSort.DURATION.word, settings[Keys.TRACKS_SORT])
        assertEquals("duration", (vm.ready().model.items.first() as LibraryItem.Header).sortLabel)
        assertEquals(VmPrefs(TrackSort.DURATION.word, reversed = true), vm.prefsNow.let { VmPrefs(it.sort, it.reversed) })
    }

    private data class VmPrefs(val sort: String, val reversed: Boolean)

    @Test
    fun albumsSwitchBetweenGridAndList() = runTest(main) {
        val vm = model(FakeSource(ready(listOf(song(1, album = "One"), song(2, album = "Two")))), ListTarget.OfTab(ListTarget.Tab.ALBUMS))
        vm.setAccess(true)
        advanceUntilIdle()
        assertTrue("a grid by default", vm.ready().model.grid)
        // As the bar's "View as list" does.
        settings[Keys.ALBUMS_AS_GRID] = false
        advanceUntilIdle()
        assertFalse(vm.ready().model.grid)
        assertEquals(2, vm.ready().model.items.count { it is LibraryItem.GroupRow })
    }

    @Test
    fun listsAreBuiltOffTheMainThread() = runTest(main) {
        val executor = Executors.newSingleThreadExecutor { Thread(it, "compute-test") }
        try {
            val threads = Collections.synchronizedSet(HashSet<String>())
            val letters = LetterIndex { name ->
                threads += Thread.currentThread().name
                PlainLetters.label(name)
            }
            val mainThread = Thread.currentThread().name
            val vm = model(FakeSource(ready(listOf(song(1), song(2)))), compute = executor.asCoroutineDispatcher(), letters = letters)
            vm.setAccess(true)
            repeat(200) {
                advanceUntilIdle()
                if (vm.ui.value is ListUi.Ready) return@repeat
                Thread.sleep(10)
            }
            assertTrue(vm.ui.value is ListUi.Ready)
            // (A thread's name may carry the coroutine's after it.)
            assertTrue("$threads", threads.isNotEmpty() && threads.all { it.startsWith("compute-test") })
            assertFalse(threads.any { it.startsWith(mainThread) })
        } finally {
            executor.shutdown()
        }
    }

    @Test
    fun readWithoutThePermissionAsksAgainThenShowsEmpty() = runTest(main) {
        val source = FakeSource(LibraryState.NoAccess)
        val vm = model(source)
        vm.setAccess(true)
        runCurrent()
        assertEquals(ListUi.Loading, vm.ui.value)
        assertEquals(1, source.refreshes)
        advanceTimeBy(LibraryListViewModel.NO_ACCESS_WAIT_MS + 1)
        runCurrent()
        assertTrue((vm.ui.value as ListUi.Ready).model.isEmpty)
        source.flow.value = ready(listOf(song(1)))
        advanceUntilIdle()
        assertEquals(1, vm.ready().model.songs.size)
    }

    @Test
    fun aTapPlaysThePageFromThatSongAndShuffleTakesEverything() = runTest(main) {
        val plays = Plays()
        val vm = model(FakeSource(ready(listOf(song(1, "A"), song(2, "B"), song(3, "C")))), plays = plays)
        vm.setAccess(true)
        advanceUntilIdle()
        val row = vm.ready().model.items.filterIsInstance<LibraryItem.SongRow>()[1]
        vm.play(row)
        advanceUntilIdle()
        assertEquals(listOf("A", "B", "C"), plays.tapped.single().first.map { it.title })
        assertEquals(1, plays.tapped.single().second)
        assertEquals(QueueSource("Tracks", PlaybackSourceType.LIBRARY), plays.sources.single())
        assertTrue(vm.playAll(shuffle = true))
        assertTrue(vm.playAll(shuffle = false))
        advanceUntilIdle()
        assertEquals(listOf(true, false), plays.all.map { it.third })
        assertEquals("Play starts at the top", 0, plays.all.last().second)
    }

    @Test
    fun nothingToPlayDoesNothing() = runTest(main) {
        val plays = Plays()
        val vm = model(FakeSource(ready(emptyList())), plays = plays)
        vm.setAccess(true)
        advanceUntilIdle()
        assertTrue(vm.ready().model.isEmpty)
        assertFalse(vm.playAll(shuffle = false))
        advanceUntilIdle()
        assertTrue(plays.all.isEmpty())
    }

    @Test
    fun whatTheUserIsToldAfterATap() = runTest(main) {
        val plays = Plays()
        val vm = model(FakeSource(ready(listOf(song(1)))), plays = plays)
        vm.setAccess(true)
        advanceUntilIdle()
        val row = vm.ready().model.items.filterIsInstance<LibraryItem.SongRow>().single()
        val expected = mapOf(
            QueueAddResult.FAILED to LibraryListViewModel.Event.PlayFailed,
            QueueAddResult.ADDED to LibraryListViewModel.Event.Queued(moved = false),
            QueueAddResult.PLAYS_NEXT to LibraryListViewModel.Event.Queued(moved = false),
            QueueAddResult.MOVED to LibraryListViewModel.Event.Queued(moved = true),
            QueueAddResult.ALREADY_QUEUED to LibraryListViewModel.Event.Queued(moved = true),
        )
        for ((answer, event) in expected) {
            plays.answer = answer
            vm.play(row)
            advanceUntilIdle()
            assertEquals(answer.name, event, vm.eventFlow.first())
        }
    }

    @Test
    fun aGroupPageListsItsSongsAndNamesTheQueueAfterIt() = runTest(main) {
        val plays = Plays()
        val songs = listOf(song(1, "One", album = "Harbour"), song(2, "Two", album = "Harbour"), song(3, "Three", album = "Other"))
        val key = LibraryGroups.albumKey("Harbour", "Artist")
        val vm = model(FakeSource(ready(songs)), ListTarget.OfGroup(key), plays)
        vm.setAccess(true)
        advanceUntilIdle()
        val ui = vm.ready()
        assertEquals("Harbour", ui.group?.title)
        assertEquals(listOf("One", "Two"), ui.model.songs.map { it.title }.sorted())
        vm.playAll(shuffle = false)
        advanceUntilIdle()
        assertEquals(QueueSource("Harbour", PlaybackSourceType.ALBUM, key), plays.sources.single())
    }

    @Test
    fun aGroupThatIsNoLongerThereIsGone() = runTest(main) {
        val source = FakeSource(ready(listOf(song(1, album = "Harbour"))))
        val vm = model(source, ListTarget.OfGroup(LibraryGroups.albumKey("Harbour", "Artist")))
        vm.setAccess(true)
        advanceUntilIdle()
        assertTrue(vm.ui.value is ListUi.Ready)
        source.flow.value = ready(listOf(song(2, album = "Elsewhere")), revision = 2)
        advanceUntilIdle()
        assertEquals(ListUi.Gone, vm.ui.value)
    }

    @Test
    fun hidingAFolderStoresItAndUndoPutsItBack() = runTest(main) {
        val vm = model(FakeSource(ready(listOf(song(1)))), ListTarget.OfTab(ListTarget.Tab.FOLDERS))
        vm.setAccess(true)
        advanceUntilIdle()
        vm.hideFolder("/storage/emulated/0/Music/Folder")
        advanceUntilIdle()
        assertEquals(listOf("/storage/emulated/0/Music/Folder"), settings[Keys.HIDDEN_FOLDERS])
        assertEquals(LibraryListViewModel.Event.FolderHidden("/storage/emulated/0/Music/Folder"), vm.eventFlow.first())
        vm.showFolder("/storage/emulated/0/Music/Folder")
        assertTrue(settings[Keys.HIDDEN_FOLDERS].isEmpty())
    }

    @Test
    fun aGroupGoesIntoTheQueueInOneGo() = runTest(main) {
        val plays = Plays()
        val songs = listOf(song(1, "One", album = "Harbour"), song(2, "Two", album = "Harbour"))
        val source = FakeSource(ready(songs))
        val vm = model(source, ListTarget.OfTab(ListTarget.Tab.ALBUMS), plays)
        vm.setAccess(true)
        advanceUntilIdle()
        val album = (source.flow.value as LibraryState.Ready).albums.single()
        vm.addToQueue(album, next = true)
        advanceUntilIdle()
        assertEquals(2, plays.bulk.single().size)
        assertEquals(LibraryListViewModel.Event.QueuedMany(BulkQueueResult(2, 0)), vm.eventFlow.first())
    }
}
