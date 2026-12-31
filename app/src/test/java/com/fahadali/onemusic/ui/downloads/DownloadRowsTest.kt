package com.fahadali.onemusic.ui.downloads

import com.fahadali.onemusic.engine.download.DownloadFailure
import com.fahadali.onemusic.engine.download.DownloadJob
import com.fahadali.onemusic.engine.download.DownloadOrigin
import com.fahadali.onemusic.engine.download.DownloadProgress
import com.fahadali.onemusic.engine.download.DownloadStatus
import com.fahadali.onemusic.engine.download.PartialInfo
import com.fahadali.onemusic.engine.download.SongMeta
import com.fahadali.onemusic.engine.download.WaitReason
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.OfflineReason
import com.fahadali.onemusic.ui.library.list.LibraryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An unfinished download as the Downloads page lists it: its state, its line ("45% · 3.2 of 7.1 MB", "Waiting for Wi-Fi", "Paused",
 * "Couldn't download · Tap to retry"), its ring and its place; and the badge a song row shows elsewhere.
 */
class DownloadRowsTest {

    private val text = object : DownloadText {}
    private val mb = 1024L * 1024

    private fun job(n: Int, state: String = DownloadJob.STATE_QUEUED, failure: String? = null, partial: PartialInfo? = null, metered: Boolean = false) =
        DownloadJob(SongMeta.of(Song("v$n", "Song $n", "Artist", null)), state = state, failure = failure, sequence = n.toLong(), partial = partial, allowMetered = metered)

    private fun status(job: DownloadJob, progress: DownloadProgress? = null, network: NetworkState = NetworkState.UNMETERED, reason: OfflineReason = OfflineReason.NONE, wifiOnly: Boolean = true, stopped: WaitReason? = null) =
        DownloadRows.statusOf(job, progress, network, reason, wifiOnly, stopped)

    @Test
    fun aRunningDownloadSaysHowFarItIs() {
        val s = status(job(1), DownloadProgress((3.2 * mb).toLong(), (7.1 * mb).toLong()))
        assertEquals("45% · 3.2 of 7.1 MB", DownloadRows.lineOf(s, text))
        assertEquals(DownloadMark.RUNNING, DownloadRows.markOf(s))
        assertEquals(0.45f, DownloadRows.fractionOf(job(1), s)!!, 0.01f)
        // Its length not known yet: "Downloading…" and the dotted ring.
        val unknown = status(job(1), DownloadProgress(0, 0))
        assertEquals("Downloading…", DownloadRows.lineOf(unknown, text))
        assertNull(DownloadRows.fractionOf(job(1), unknown))
    }

    @Test
    fun whatHoldsADownloadUpIsSaid() {
        assertEquals("Waiting for Wi-Fi", DownloadRows.lineOf(status(job(1), network = NetworkState.METERED), text))
        // Allowed on mobile data this once: it waits its turn instead.
        assertEquals(DownloadStatus.Queued, status(job(1, metered = true), network = NetworkState.METERED))
        assertEquals(DownloadStatus.Queued, status(job(1), network = NetworkState.METERED, wifiOnly = false))
        assertEquals("Waiting for network", DownloadRows.lineOf(status(job(1), network = NetworkState.OFFLINE), text))
        assertEquals("Paused in Offline mode", DownloadRows.lineOf(status(job(1), reason = OfflineReason.OFFLINE_MODE), text))
        assertEquals("Not enough storage · Free up space", DownloadRows.lineOf(status(job(1), stopped = WaitReason.STORAGE), text))
        assertEquals("Paused · Continues later", DownloadRows.lineOf(status(job(1), stopped = WaitReason.TIME_LIMIT), text))
        assertEquals("Waiting", DownloadRows.lineOf(status(job(1)), text))
    }

    @Test
    fun aSmartDownloadsSongWaitsForWiFiAndChargingAndACachedSongForNothing() {
        val smart = job(1).copy(origin = DownloadOrigin.SMART)
        assertEquals("Waits for Wi-Fi and charging", DownloadRows.lineOf(status(smart), text))
        // Whole in the song cache: made from that copy, so neither mobile data nor no network holds it.
        val cached = setOf("v2")
        assertEquals(DownloadStatus.Queued, DownloadRows.statusOf(job(2), null, NetworkState.METERED, OfflineReason.NONE, true, null, cached))
        assertEquals(DownloadStatus.Queued, DownloadRows.statusOf(job(2), null, NetworkState.OFFLINE, OfflineReason.NO_NETWORK, true, null, cached))
    }

    @Test
    fun anAlbumWithNothingArrivingIsWaitingNotUnderWay() {
        val album = com.fahadali.onemusic.engine.download.DownloadCollection("MPREb_a", "Album", songIds = listOf("v1", "v2"))
        val snapshot = com.fahadali.onemusic.engine.download.DownloadSnapshot(
            jobs = listOf(job(1), job(2)).associateBy { it.videoId },
            collections = mapOf(album.id to album),
            loaded = true,
        )
        val waiting = DownloadMarks.stateOf(album, snapshot, emptyMap()) as CollectionDownload.Running
        assertTrue(waiting.waiting)
        val moving = DownloadMarks.stateOf(album, snapshot, mapOf("v1" to DownloadProgress(1, 10))) as CollectionDownload.Running
        assertFalse(moving.waiting)
    }

    @Test
    fun pausedAndFailedDownloadsSaySo() {
        val partial = PartialInfo("v1.140.part", bytes = 25, length = 100)
        val paused = job(1, DownloadJob.STATE_PAUSED, partial = partial)
        val s = status(paused, network = NetworkState.OFFLINE)
        assertEquals(DownloadStatus.Paused, s)
        assertEquals("Paused", DownloadRows.lineOf(s, text))
        assertEquals(0.25f, DownloadRows.fractionOf(paused, s)!!, 0.001f)
        assertEquals("Couldn't download · Tap to retry", DownloadRows.lineOf(status(job(2, DownloadJob.STATE_FAILED, "NETWORK")), text))
        assertEquals("Not enough storage · Free up space", DownloadRows.lineOf(DownloadStatus.Failed(DownloadFailure.NO_SPACE), text))
        assertEquals("Can't be downloaded", DownloadRows.lineOf(DownloadStatus.Failed(DownloadFailure.UNAVAILABLE), text))
        assertEquals(DownloadMark.FAILED, DownloadRows.markOf(status(job(2, DownloadJob.STATE_FAILED, "nonsense"))))
    }

    @Test
    fun runningComeFirstThenWaitingPausedAndFailedInTheOrderAsked() {
        val jobs = listOf(
            job(1, DownloadJob.STATE_FAILED),
            job(2, DownloadJob.STATE_PAUSED),
            job(3),
            job(4),
            job(5),
        )
        val rows = DownloadRows.rows(jobs, mapOf("v5" to DownloadProgress(1, 10)), NetworkState.UNMETERED, OfflineReason.NONE, true, null, text)
        assertEquals(listOf("v5", "v3", "v4", "v2", "v1"), rows.map { it.job.videoId })
    }

    @Test
    fun aRowsBadgeIsItsOwnOnTheDownloadsPageAndTheFollowedOneElsewhere() {
        val song = Song("v1", "Song 1", "Artist", null)
        val marks = DownloadMarks(songs = mapOf("v1" to RowBadge.DONE), local = emptyMap(), collections = emptyMap())
        val row = LibraryItem.SongRow(song, "Artist", 0, 1L)
        assertEquals(RowBadge.DONE, DownloadMarks.badgeOf(row, marks))
        val own = row.copy(download = DownloadMark.RUNNING, fraction = 0.5f)
        assertEquals(RowBadge(DownloadMark.RUNNING, 0.5f), DownloadMarks.badgeOf(own, marks))
        val playlist = LibraryItem.PlaylistRow("pl_1", "Mine", "3 songs", emptyList(), 2L, playlistId = "pl_1")
        assertEquals(DownloadMarks.localPlaylistId("pl_1"), DownloadMarks.collectionOf(playlist))
        val done = DownloadMarks(emptyMap(), emptyMap(), mapOf(DownloadMarks.localPlaylistId("pl_1") to CollectionDownload.Done))
        assertEquals(RowBadge.DONE, DownloadMarks.badgeOf(playlist, done))
    }

    @Test
    fun aFileOnThePhoneIsFoundByItsMediaStoreRow() {
        assertEquals(42L, DownloadMarks.mediaStoreId("content://media/external/audio/media/42"))
        assertNull(DownloadMarks.mediaStoreId("file:///data/v1.m4a"))
    }
}
