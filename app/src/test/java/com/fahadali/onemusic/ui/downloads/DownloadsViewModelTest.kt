package com.fahadali.onemusic.ui.downloads

import com.fahadali.onemusic.engine.download.DownloadCollection
import com.fahadali.onemusic.engine.download.DownloadJob
import com.fahadali.onemusic.engine.download.DownloadProgress
import com.fahadali.onemusic.engine.download.DownloadSnapshot
import com.fahadali.onemusic.engine.download.DownloadUsage
import com.fahadali.onemusic.engine.download.DownloadedSong
import com.fahadali.onemusic.engine.download.SongMeta
import com.fahadali.onemusic.engine.download.WaitReason
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.client.BulkQueueResult
import com.fahadali.onemusic.engine.playback.client.QueueAddResult
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.OfflineReason
import com.fahadali.onemusic.engine.settings.DownloadSorts
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.ListPlayback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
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

/**
 * The Downloads page's state: its groups in order, what its hints and buttons do, and what plays. Only the state the page settles in
 * is looked at, never the steps on the way.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DownloadsViewModelTest {

    private val main = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(main)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val mb = 1024L * 1024
    private val gb = 1024 * mb

    private fun song(n: Int) = Song("v$n", "Song $n", "Artist $n", null, durationText = "3:00")

    private fun done(n: Int, at: Long = n.toLong(), size: Long = n * mb, missing: Boolean = false, single: Boolean = true) =
        DownloadedSong(SongMeta.of(song(n)), uri = "file:///d/v$n.m4a", mime = "audio/mp4", sizeBytes = size, addedAt = at, missing = missing, single = single)

    private fun job(n: Int, state: String = DownloadJob.STATE_QUEUED) = DownloadJob(SongMeta.of(song(n)), state = state, sequence = n.toLong())

    private class Port : DownloadsViewModel.DownloadsPort {
        override val snapshot = MutableStateFlow(DownloadSnapshot())
        override val progress = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
        override val stoppedFor = MutableStateFlow<WaitReason?>(null)
        var usage = DownloadUsage(downloadBytes = 0, count = 0, freeBytes = 22 * 1024L * 1024 * 1024, totalBytes = 128 * 1024L * 1024 * 1024)
        val calls = ArrayList<String>()
        override suspend fun usage() = usage
        override fun pause(ids: Set<String>) {
            calls += "pause $ids"
        }
        override fun resume(ids: Set<String>) {
            calls += "resume $ids"
        }
        override suspend fun pauseAll() {
            calls += "pauseAll"
        }
        override fun resumeAll() {
            calls += "resumeAll"
        }
        override fun retry(ids: Set<String>) {
            calls += "retry $ids"
        }
        override fun cancel(ids: Set<String>) {
            calls += "cancel $ids"
        }
    }

    private class Plays : ListPlayback {
        val played = ArrayList<Pair<List<String>, Int>>()
        val all = ArrayList<Pair<List<String>, Boolean>>()
        override suspend fun play(songs: List<Song>, index: Int, source: QueueSource): QueueAddResult {
            played += songs.map { it.videoId } to index
            return QueueAddResult.PLAYING
        }
        override suspend fun playAll(songs: List<Song>, start: Int, shuffle: Boolean, source: QueueSource): Boolean {
            all += songs.map { it.videoId } to shuffle
            return true
        }
        override suspend fun addToQueue(song: Song, next: Boolean, source: QueueSource) = QueueAddResult.PLAYING
        override suspend fun addAllToQueue(songs: List<Song>, next: Boolean, source: QueueSource) = BulkQueueResult(songs.size, 0)
    }

    private val port = Port()
    private val plays = Plays()
    private val network = MutableStateFlow(NetworkState.UNMETERED)
    private val offline = MutableStateFlow(OfflineReason.NONE)
    private val wifiOnly = MutableStateFlow(true)
    private val sort = MutableStateFlow(DownloadSorts.DATE)
    private var mobileData = 0

    private fun TestScope.model(): DownloadsViewModel {
        val vm = DownloadsViewModel(
            downloads = port,
            playback = plays,
            text = object : DownloadText {},
            network = network,
            offlineReason = offline,
            wifiOnly = wifiOnly,
            sortKey = sort,
            songCache = MutableStateFlow(640 * mb),
            worker = main,
            allowMetered = { mobileData++ },
        )
        backgroundScope.launch { vm.page.collect {} }
        return vm
    }

    @Test
    fun itLoadsThenSaysWhenThereIsNothing() = runTest(main) {
        val vm = model()
        advanceUntilIdle()
        assertTrue(vm.page.value.loading)
        port.snapshot.value = DownloadSnapshot(loaded = true)
        advanceUntilIdle()
        assertTrue(vm.page.value.empty)
        assertNull(vm.page.value.summary)
    }

    @Test
    fun thePageListsInProgressThenDownloadedAlbumsBeforeSongsThenStorage() = runTest(main) {
        val vm = model()
        port.snapshot.value = DownloadSnapshot(
            songs = mapOf("v1" to done(1), "v2" to done(2, single = false), "v3" to done(3, single = false)),
            collections = mapOf("MPREb_1" to DownloadCollection("MPREb_1", "Harbour Lights", songIds = listOf("v2", "v3"), addedAt = 5)),
            jobs = mapOf("v4" to job(4), "v5" to job(5, DownloadJob.STATE_PAUSED)),
            loaded = true,
        )
        port.progress.value = mapOf("v4" to DownloadProgress(45, 100))
        advanceUntilIdle()
        val page = vm.page.value
        val items = page.model.items
        val storage = (items[items.lastIndex - 1] as LibraryItem.Storage).card
        assertEquals(640 * mb, storage.numbers.songCache)
        assertEquals("In progress (2)", (items[0] as LibraryItem.SectionAction).label)
        assertEquals("Pause all", (items[0] as LibraryItem.SectionAction).action)
        val transfers = items.filterIsInstance<LibraryItem.SongRow>().filter { it.transfer }
        assertEquals(listOf("v4", "v5"), transfers.map { it.song.videoId })
        assertTrue(transfers[0].subtitle.startsWith("45% · "))
        assertEquals(DownloadMark.PAUSED, transfers[1].download)
        val downloadedAt = items.indexOfFirst { it is LibraryItem.Section && it.label == "Downloaded" }
        assertTrue(items[downloadedAt + 1] is LibraryItem.Header)
        val album = items[downloadedAt + 2] as LibraryItem.PlaylistRow
        assertEquals("Album · 2 songs · 5.0 MB", album.subtitle)
        val loose = items.filterIsInstance<LibraryItem.SongRow>().filter { !it.transfer }
        assertEquals(listOf("v1"), loose.map { it.song.videoId })
        assertEquals("Artist 1 · 1.0 MB", loose.single().subtitle)
        assertEquals(LibraryItem.End, items.last())
        // Play takes every downloaded song: the loose ones, then the album's.
        assertEquals(listOf("v1", "v2", "v3"), page.model.songs.map { it.videoId })
        assertEquals("3 songs · 6.0 MB", page.summary)
    }

    @Test
    fun theRingPausesResumesAndRetries() = runTest(main) {
        val vm = model()
        port.snapshot.value = DownloadSnapshot(
            jobs = mapOf("v1" to job(1), "v2" to job(2, DownloadJob.STATE_PAUSED), "v3" to job(3, DownloadJob.STATE_FAILED)),
            loaded = true,
        )
        advanceUntilIdle()
        val rows = vm.page.value.rows.values.associateBy { it.job.videoId }
        vm.toggle(rows.getValue("v1"))
        vm.toggle(rows.getValue("v2"))
        vm.toggle(rows.getValue("v3"))
        vm.cancel(rows.getValue("v1"))
        vm.retryFailed()
        advanceUntilIdle()
        assertEquals(listOf("pause [v1]", "resume [v2]", "retry [v3]", "cancel [v1]", "retry [v3]"), port.calls)
    }

    @Test
    fun inProgressOffersResumeAllOnceAllArePausedAndRetryOnceOnlyFailedAreLeft() = runTest(main) {
        val vm = model()
        port.snapshot.value = DownloadSnapshot(jobs = mapOf("v1" to job(1, DownloadJob.STATE_PAUSED)), loaded = true)
        advanceUntilIdle()
        assertEquals(DownloadsPage.Bulk.RESUME_ALL, vm.page.value.bulk)
        port.snapshot.value = DownloadSnapshot(jobs = mapOf("v1" to job(1, DownloadJob.STATE_FAILED)), loaded = true)
        advanceUntilIdle()
        assertEquals(DownloadsPage.Bulk.RETRY_FAILED, vm.page.value.bulk)
        vm.bulk(DownloadsPage.Bulk.RETRY_FAILED)
        vm.bulk(DownloadsPage.Bulk.PAUSE_ALL)
        advanceUntilIdle()
        assertEquals(listOf("retry [v1]", "pauseAll"), port.calls)
    }

    @Test
    fun theHintsSayWhatHoldsTheDownloadsUp() = runTest(main) {
        val vm = model()
        port.snapshot.value = DownloadSnapshot(jobs = mapOf("v1" to job(1)), loaded = true)
        network.value = NetworkState.METERED
        vm.setNotificationsOff(true)
        advanceUntilIdle()
        assertEquals(listOf(DownloadsPage.Hint.WIFI, DownloadsPage.Hint.NOTIFICATIONS), vm.page.value.hints.values.toList())
        vm.useMobileData()
        assertEquals(1, mobileData)
        offline.value = OfflineReason.OFFLINE_MODE
        advanceUntilIdle()
        assertEquals(DownloadsPage.Hint.OFFLINE_MODE, vm.page.value.hints.values.first())
        // Nothing running: no notifications hint.
        port.snapshot.value = DownloadSnapshot(songs = mapOf("v2" to done(2)), loaded = true)
        advanceUntilIdle()
        assertTrue(vm.page.value.hints.isEmpty())
    }

    @Test
    fun storageFullIsSaidOnTheCard() = runTest(main) {
        val vm = model()
        port.stoppedFor.value = WaitReason.STORAGE
        port.snapshot.value = DownloadSnapshot(jobs = mapOf("v1" to job(1)), loaded = true)
        advanceUntilIdle()
        val card = (vm.page.value.model.items.first() as LibraryItem.Storage).card
        assertTrue(card.full)
        assertEquals("Not enough storage · Free up space", vm.page.value.model.items.filterIsInstance<LibraryItem.SongRow>().single().subtitle)
    }

    @Test
    fun aMissingFileSaysSoAndDoesNotPlay() = runTest(main) {
        val vm = model()
        port.snapshot.value = DownloadSnapshot(songs = mapOf("v1" to done(1, missing = true), "v2" to done(2)), loaded = true)
        advanceUntilIdle()
        val rows = vm.page.value.model.items.filterIsInstance<LibraryItem.SongRow>()
        val missing = rows.single { it.song.videoId == "v1" }
        assertTrue(missing.missing)
        assertEquals("File missing · Download again", missing.subtitle)
        assertEquals(listOf("v2"), vm.page.value.model.songs.map { it.videoId })
    }

    @Test
    fun theSortOrdersTheSongs() = runTest(main) {
        val vm = model()
        port.snapshot.value = DownloadSnapshot(
            songs = mapOf("v1" to done(1, at = 30, size = 5 * mb), "v2" to done(2, at = 10, size = 9 * mb), "v3" to done(3, at = 20, size = 1 * mb)),
            loaded = true,
        )
        advanceUntilIdle()
        fun order() = vm.page.value.model.items.filterIsInstance<LibraryItem.SongRow>().map { it.song.videoId }
        assertEquals(listOf("v1", "v3", "v2"), order())
        vm.setSort(DownloadSorts.SIZE)
        advanceUntilIdle()
        assertEquals(listOf("v2", "v1", "v3"), order())
        vm.setSort(DownloadSorts.NAME)
        advanceUntilIdle()
        assertEquals(listOf("v1", "v2", "v3"), order())
        assertEquals("Name", (vm.page.value.model.items.first { it is LibraryItem.Header } as LibraryItem.Header).sortLabel)
    }

    @Test
    fun selectionPlaysAndSumsTheSelectedSongs() = runTest(main) {
        val vm = model()
        port.snapshot.value = DownloadSnapshot(songs = mapOf("v1" to done(1, at = 2), "v2" to done(2, at = 1)), loaded = true)
        advanceUntilIdle()
        val rows = vm.page.value.model.items.filterIsInstance<LibraryItem.SongRow>()
        vm.selection.start(rows[1].id)
        assertEquals(setOf("v2"), vm.selectedIds())
        assertEquals(2 * mb, vm.selectedBytes())
        vm.playSelected()
        vm.play(rows[0])
        vm.playAll(shuffle = true)
        advanceUntilIdle()
        assertFalse(vm.selection.value.active)
        assertEquals(listOf(listOf("v2") to false, listOf("v1", "v2") to true), plays.all)
        assertEquals(listOf(listOf("v1", "v2") to 0), plays.played)
    }
}
