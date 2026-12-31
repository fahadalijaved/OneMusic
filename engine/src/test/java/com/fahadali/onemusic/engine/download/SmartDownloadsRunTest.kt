package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.download.tag.MediaTagger
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.runtime.NETWORK_STATE
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.MemoryPrefs
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.stats.StoredBucket
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Collections

/**
 * One Smart downloads run on made-up sources, with the phone offline so nothing is fetched: what it queues (as its own, with no
 * host), the ask over 50 new songs of a followed playlist and the run after the listener allowed it, and when it counts as run.
 */
class SmartDownloadsRunTest {

    @get:Rule val folder = TemporaryFolder()

    private lateinit var scope: CoroutineScope
    private val settings = SettingsStore(MemoryPrefs())
    private val device = SettingsStore(MemoryPrefs())
    private val runtime = RuntimeState().apply { this[NETWORK_STATE] = NetworkState.OFFLINE }
    private val asked = Collections.synchronizedList(mutableListOf<Pair<String, Int>>())
    private var favourites = listOf<Song>()
    private var playlist = listOf<Song>()
    private var playlistFails = false

    private val destination = object : DownloadDestination {
        override fun freeBytes(location: DownloadStore.Location) = 1L shl 34
        override fun space(location: DownloadStore.Location) = (1L shl 34) to (1L shl 35)
        override fun partialFreeBytes() = 1L shl 34
        override fun commit(partial: File, song: Song, extension: String, mime: String, location: DownloadStore.Location) = error("offline")
        override fun exists(uri: String) = true
        override fun delete(uri: String) = true
    }

    private val sources = object : SmartDownloads.Sources {
        override suspend fun favourites() = favourites
        override suspend fun listening() = emptyList<StoredBucket>()
        override suspend fun localPlaylist(id: String): List<Song>? = null
        override suspend fun firstPage(browseId: String): Result<OnlineMusic.SongPage> =
            if (playlistFails) Result.failure(IllegalStateException("offline")) else Result.success(OnlineMusic.SongPage(playlist, null, emptyList()))
        override suspend fun morePage(token: String): Result<OnlineMusic.SongPage> = error("one page")
        override fun askToFollow(collection: DownloadCollection, count: Int) {
            asked += collection.id to count
        }
    }

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @After
    fun tearDown() = scope.cancel()

    private fun song(n: Int) = Song(videoId = "smartrun%03d".format(n), title = "Song $n", artist = "A", thumbnailUrl = null, durationText = "3:00")

    private val hosted = Collections.synchronizedList(mutableListOf<Unit>())

    private val downloads by lazy {
        val root = folder.newFolder()
        Downloads(
            dir = { root },
            settings = settings,
            runtime = runtime,
            scope = scope,
            destination = destination,
            tagger = { MediaTagger(File(root, "art"), folder.root, mayFetch = { false }) },
            io = Dispatchers.IO,
        ).also { it.onWork = { hosted += Unit } }
    }

    private val smart by lazy { SmartDownloads(downloads, settings, device, sources, clock = { NOW }, pauseMs = 0) }

    @Test
    fun `off, it does nothing`() = runBlocking<Unit> {
        favourites = listOf(song(1))
        assertNull(smart.run())
        assertFalse(smart.catchUpDue())
        assertEquals(0L, device[DeviceKeys.SMART_LAST_RUN])
    }

    @Test
    fun `on, favourites are queued as its own with no host, and the run is stamped`() = runBlocking<Unit> {
        settings[Keys.SMART_DOWNLOADS] = true
        favourites = listOf(song(1), song(2))
        assertTrue(smart.catchUpDue())
        val outcome = smart.run()!!
        assertEquals(2, outcome.added)
        assertTrue(outcome.complete)
        val snapshot = withTimeout(WAIT_MS) { downloads.snapshot.first { it.jobs.size == 2 } }
        assertTrue(snapshot.jobs.values.all { it.origin == DownloadOrigin.SMART })
        assertTrue("never the foreground service from the job", hosted.isEmpty())
        assertEquals(NOW, device[DeviceKeys.SMART_LAST_RUN])
        assertFalse(smart.catchUpDue())
    }

    @Test
    fun `a followed playlist with many new songs asks first, and downloads them once allowed`() = runBlocking<Unit> {
        settings[Keys.SMART_DOWNLOADS] = true
        settings[Keys.SMART_DOWNLOADS_SOURCES] = listOf("followed")
        val record = DownloadCollection("VLPLsmart", "Evening Drive", kind = DownloadCollection.KIND_PLAYLIST, songIds = listOf(song(0).videoId))
        downloads.download(listOf(song(0)), record)
        withTimeout(WAIT_MS) { downloads.snapshot.first { "VLPLsmart" in it.collections } }
        playlist = (0..60).map(::song)

        val first = smart.run()!!
        assertEquals(listOf("VLPLsmart" to 60), asked.toList())
        assertEquals(0, first.added)
        assertEquals(1, downloads.snapshot.value.jobs.size)

        val second = smart.run(approved = "VLPLsmart")!!
        assertEquals(60, second.added)
        // The jobs and the playlist are kept apart: both have to be in.
        val snapshot = withTimeout(WAIT_MS) { downloads.snapshot.first { it.jobs.size == 61 && it.collections["VLPLsmart"]?.songIds?.size == 61 } }
        assertEquals(playlist.map { it.videoId }, snapshot.collections.getValue("VLPLsmart").songIds)
        assertTrue(snapshot.jobs.values.filter { it.videoId != song(0).videoId }.all { it.origin == DownloadOrigin.SMART })
    }

    @Test
    fun `a playlist that could not be read leaves the run to be caught up`() = runBlocking<Unit> {
        settings[Keys.SMART_DOWNLOADS] = true
        val record = DownloadCollection("VLPLsmart", "Evening Drive", kind = DownloadCollection.KIND_PLAYLIST, songIds = listOf(song(0).videoId))
        downloads.download(listOf(song(0)), record)
        withTimeout(WAIT_MS) { downloads.snapshot.first { "VLPLsmart" in it.collections } }
        playlistFails = true
        assertFalse(smart.run()!!.complete)
        assertEquals(0L, device[DeviceKeys.SMART_LAST_RUN])
    }

    companion object {
        private const val NOW = 1_800_000_000_000L
        private const val WAIT_MS = 10_000L
    }
}
