package com.fahadali.onemusic.engine.library

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.MemoryPrefs
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class LocalLibraryTest {

    @get:Rule val folder = TemporaryFolder()

    private class FakeReader : LocalLibrary.Reader {
        var access = true
        var generation: String? = "v1;g=1"
        var songs: List<Song> = emptyList()
        var reads = 0
        val optionsSeen = mutableListOf<LocalTracks.Options>()
        var listener: (() -> Unit)? = null

        override fun hasAccess() = access
        override fun generation() = generation
        override suspend fun read(options: LocalTracks.Options): List<Song> {
            reads++
            optionsSeen += options
            return songs
        }
        override suspend fun present(ids: Collection<Long>) = ids.toSet()
        override fun observe(onChange: () -> Unit): AutoCloseable {
            listener = onChange
            return AutoCloseable { listener = null }
        }
    }

    private fun song(id: Long, title: String = "Song $id", folder: String = "Music") = Song(
        videoId = "content://media/external/audio/media/$id",
        title = title,
        artist = "Artist",
        thumbnailUrl = LocalTracks.artworkUri("content://media/external/audio/media/$id"),
        albumName = "Album",
        localUri = "content://media/external/audio/media/$id",
        localPath = "/storage/emulated/0/$folder/$id.mp3",
        localId = id,
    )

    private val reader = FakeReader()
    private val settings = SettingsStore(MemoryPrefs())
    private val snapshot get() = File(folder.root, LibrarySnapshot.FILE_NAME)

    private val scopes = mutableListOf<CoroutineScope>()

    @After
    fun tearDown() = scopes.forEach { it.cancel() }

    /** On the test's scheduler but not in its background scope, so advanceUntilIdle runs the library's work. */
    private fun TestScope.library(): LocalLibrary {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher).also { scopes += it }
        return LocalLibrary(reader, settings, scope, snapshot, io = dispatcher, compute = dispatcher, locale = { Locale.ENGLISH })
    }

    private fun LocalLibrary.ready() = state.value as LibraryState.Ready

    @Test
    fun aFirstStartReadsMediaStoreAndKeepsASnapshot() = runTest {
        reader.songs = listOf(song(1), song(2))
        val library = library()
        library.start()
        advanceUntilIdle()
        val ready = library.ready()
        assertEquals(2, ready.songs.size)
        assertFalse(ready.fromCache)
        assertEquals(1, ready.albums.size)
        assertEquals(listOf("Music"), ready.folders.map { it.title })
        assertEquals(song(2), ready.byId[song(2).videoId])
        assertEquals(song(1), ready.byPath["/storage/emulated/0/Music/1.mp3"])
        assertEquals(listOf(song(1), song(2)), LibrarySnapshot.read(snapshot)!!.toSongs())
    }

    @Test
    fun aWarmStartShowsTheSnapshotThenTheNewRead() = runTest {
        LibrarySnapshot.write(snapshot, LibrarySnapshot.of(listOf(song(1)), "v1;g=1", true))
        reader.generation = "v1;g=2"
        reader.songs = listOf(song(1), song(3))
        val library = library()
        val seen = mutableListOf<LibraryState>()
        backgroundScope.launchCollect(library, seen)
        library.start()
        advanceUntilIdle()
        val ready = seen.filterIsInstance<LibraryState.Ready>()
        assertTrue(ready.first().fromCache)
        assertEquals(1, ready.first().songs.size)
        assertEquals(2, ready.last().songs.size)
        assertFalse(ready.last().fromCache)
        assertEquals("v1;g=2", LibrarySnapshot.read(snapshot)!!.generation)
    }

    @Test
    fun anUnchangedGenerationSkipsTheRead() = runTest {
        LibrarySnapshot.write(snapshot, LibrarySnapshot.of(listOf(song(1)), "v1;g=1", true))
        reader.songs = listOf(song(1), song(3))
        val library = library()
        library.start()
        advanceUntilIdle()
        assertEquals(0, reader.reads)
        assertEquals(1, library.ready().songs.size)
        assertFalse(library.ready().fromCache)
    }

    @Test
    fun changesCloseTogetherAreReadOnce() = runTest {
        reader.songs = listOf(song(1))
        val library = library()
        library.start()
        advanceUntilIdle()
        assertEquals(1, reader.reads)
        reader.songs = listOf(song(1), song(2))
        reader.generation = "v1;g=2"
        repeat(5) {
            reader.listener!!.invoke()
            advanceTimeBy(100)
        }
        runCurrent()
        assertEquals(1, reader.reads)
        advanceTimeBy(LocalLibrary.CHANGE_SETTLE_MS + 1)
        advanceUntilIdle()
        assertEquals(2, reader.reads)
        assertEquals(2, library.ready().songs.size)
    }

    @Test
    fun aChangeReportThatDidNotMoveTheCounterIsNotRead() = runTest {
        reader.songs = listOf(song(1))
        val library = library()
        library.start()
        advanceUntilIdle()
        assertEquals(1, reader.reads)
        val written = snapshot.lastModified()
        reader.listener!!.invoke()
        advanceTimeBy(LocalLibrary.CHANGE_SETTLE_MS + 1)
        advanceUntilIdle()
        assertEquals(1, reader.reads)
        // The counter moved for a file the library does not list (a voice note): read, but the snapshot is not written again.
        snapshot.setLastModified(written - 10_000)
        reader.generation = "v1;g=2"
        reader.listener!!.invoke()
        advanceTimeBy(LocalLibrary.CHANGE_SETTLE_MS + 1)
        advanceUntilIdle()
        assertEquals(2, reader.reads)
        assertEquals("v1;g=1", LibrarySnapshot.read(snapshot)!!.generation)
    }

    @Test
    fun hiddenFoldersFilterWithoutAskingMediaStoreAgain() = runTest {
        reader.songs = listOf(song(1, folder = "Music"), song(2, folder = "Podcasts"), song(3, folder = "Podcasts/Old"))
        val library = library()
        library.start()
        advanceUntilIdle()
        settings[Keys.HIDDEN_FOLDERS] = listOf("/storage/emulated/0/Podcasts")
        advanceUntilIdle()
        assertEquals(listOf(song(1)), library.ready().songs)
        assertEquals(listOf("Music"), library.ready().folders.map { it.title })
        assertEquals(1, reader.reads)
    }

    @Test
    fun hideShortAudioReadsAgainWithTheNewFilter() = runTest {
        reader.songs = listOf(song(1))
        val library = library()
        library.start()
        advanceUntilIdle()
        settings[Keys.FILTER_SHORT_AUDIO] = false
        advanceUntilIdle()
        assertEquals(listOf(true, false), reader.optionsSeen.map { it.filterShortAudio })
        assertFalse(LibrarySnapshot.read(snapshot)!!.filterShortAudio)
    }

    @Test
    fun withoutThePermissionThereIsNothingUntilARefreshFindsIt() = runTest {
        LibrarySnapshot.write(snapshot, LibrarySnapshot.of(listOf(song(1)), "v1;g=1", true))
        reader.access = false
        reader.songs = listOf(song(1), song(2))
        val library = library()
        library.start()
        advanceUntilIdle()
        assertEquals(LibraryState.NoAccess, library.state.value)
        reader.access = true
        library.refresh()
        advanceUntilIdle()
        assertEquals(2, library.ready().songs.size)
    }

    @Test
    fun groupsAreFoundByKey() = runTest {
        reader.songs = listOf(song(1), song(2, folder = "Rock"))
        val library = library()
        library.start()
        advanceUntilIdle()
        val ready = library.ready()
        val rock = ready.folders.first { it.title == "Rock" }
        assertEquals(rock, ready.group(rock.key))
        assertEquals(listOf(song(2, folder = "Rock")), ready.songsOf(rock))
    }

    private fun CoroutineScope.launchCollect(library: LocalLibrary, into: MutableList<LibraryState>) =
        launch(Dispatchers.Unconfined) { library.state.collect { into += it } }
}
