package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.OfflineReason
import com.fahadali.onemusic.engine.settings.DownloadQualities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The decisions before a byte moves: which job runs next, whether the network lets it, and where a partial carries on from. */
class DownloadPlannerTest {

    private fun job(id: String, sequence: Long, state: String = DownloadJob.STATE_QUEUED, allowMetered: Boolean = false) =
        DownloadJob(SongMeta(id, id, "Artist"), sequence = sequence, state = state, allowMetered = allowMetered)

    @Test
    fun `quality picks the rung ceiling`() {
        assertEquals(128, DownloadPlanner.maxKbps(DownloadQualities.NORMAL))
        assertEquals(160, DownloadPlanner.maxKbps(DownloadQualities.HIGH))
        assertEquals(128, DownloadPlanner.maxKbps("anything else"))
    }

    @Test
    fun `offline mode holds before anything else, then no network, then Wi-Fi only`() {
        assertEquals(WaitReason.OFFLINE_MODE, DownloadPlanner.waitReason(NetworkState.OFFLINE, OfflineReason.OFFLINE_MODE, wifiOnly = true))
        assertEquals(WaitReason.NETWORK, DownloadPlanner.waitReason(NetworkState.OFFLINE, OfflineReason.NO_NETWORK, wifiOnly = true))
        assertEquals(WaitReason.NETWORK, DownloadPlanner.waitReason(NetworkState.OFFLINE, OfflineReason.NO_INTERNET, wifiOnly = false))
        assertEquals(WaitReason.WIFI, DownloadPlanner.waitReason(NetworkState.METERED, OfflineReason.NONE, wifiOnly = true))
    }

    @Test
    fun `a song whole in the song cache waits for nothing`() {
        assertNull(DownloadPlanner.waitReason(NetworkState.METERED, OfflineReason.NONE, wifiOnly = true, fromCache = true))
        assertNull(DownloadPlanner.waitReason(NetworkState.OFFLINE, OfflineReason.NO_NETWORK, wifiOnly = true, fromCache = true))
        assertNull(DownloadPlanner.waitReason(NetworkState.OFFLINE, OfflineReason.OFFLINE_MODE, wifiOnly = true, fromCache = true))
        assertNull(DownloadPlanner.waitReason(NetworkState.UNMETERED, OfflineReason.NONE, wifiOnly = true, smart = true, fromCache = true))
    }

    @Test
    fun `Smart downloads songs are held but for its own job, and never on mobile data`() {
        // The foreground service and the resume job: held, whatever the network.
        assertEquals(WaitReason.SMART, DownloadPlanner.waitReason(NetworkState.UNMETERED, OfflineReason.NONE, wifiOnly = false, smart = true))
        // Its own job: on Wi-Fi it runs; on mobile data it does not, even with Wi-Fi only off or "Download now".
        assertNull(DownloadPlanner.waitReason(NetworkState.UNMETERED, OfflineReason.NONE, wifiOnly = true, smart = true, smartHost = true))
        assertEquals(
            WaitReason.SMART,
            DownloadPlanner.waitReason(NetworkState.METERED, OfflineReason.NONE, wifiOnly = false, allowMetered = true, smart = true, smartHost = true),
        )
        assertEquals(WaitReason.NETWORK, DownloadPlanner.waitReason(NetworkState.OFFLINE, OfflineReason.NO_NETWORK, wifiOnly = true, smart = true, smartHost = true))
        // Offline mode still says so first.
        assertEquals(WaitReason.OFFLINE_MODE, DownloadPlanner.waitReason(NetworkState.UNMETERED, OfflineReason.OFFLINE_MODE, wifiOnly = true, smart = true))
    }

    @Test
    fun `wifi only refuses mobile data and nothing else`() {
        assertNull(DownloadPlanner.waitReason(NetworkState.UNMETERED, OfflineReason.NONE, wifiOnly = true))
        assertNull(DownloadPlanner.waitReason(NetworkState.METERED, OfflineReason.NONE, wifiOnly = false))
        // "Download now" over mobile data, for that download only.
        assertNull(DownloadPlanner.waitReason(NetworkState.METERED, OfflineReason.NONE, wifiOnly = true, allowMetered = true))
    }

    @Test
    fun `the next jobs are the oldest queued ones not running and not held`() {
        val jobs = listOf(
            job("d", 4),
            job("a", 1),
            job("b", 2, state = DownloadJob.STATE_PAUSED),
            job("c", 3),
            job("e", 5),
        )
        val picks = DownloadPlanner.next(jobs, running = setOf("c"), slots = 2) { if (it.videoId == "d") WaitReason.WIFI else null }
        assertEquals(listOf("a", "e"), picks.map { it.videoId })
        assertEquals(emptyList<DownloadJob>(), DownloadPlanner.next(jobs, emptySet(), slots = 0) { null })
    }

    @Test
    fun `a partial of the same rung and length carries on from the bytes on disk`() {
        val partial = PartialInfo("a.140.part", bytes = 4_000_000, length = 9_000_000, itag = 140)
        assertEquals(DownloadPlanner.Resume(4_200_000, discard = false), DownloadPlanner.resume(partial, 4_200_000, 140, 9_000_000))
    }

    @Test
    fun `another rung or another length starts again and deletes the partial`() {
        val partial = PartialInfo("a.140.part", bytes = 4_000_000, length = 9_000_000, itag = 140)
        assertEquals(DownloadPlanner.Resume(0, discard = true), DownloadPlanner.resume(partial, 4_000_000, 251, 9_000_000))
        assertEquals(DownloadPlanner.Resume(0, discard = true), DownloadPlanner.resume(partial, 4_000_000, 140, 9_100_000))
    }

    @Test
    fun `bytes the journal never recorded, or more than the stream holds, are not trusted`() {
        assertEquals(DownloadPlanner.Resume(0, discard = true), DownloadPlanner.resume(null, 1_000, 140, 9_000_000))
        val partial = PartialInfo("a.140.part", bytes = 4_000_000, length = 9_000_000, itag = 140)
        assertEquals(DownloadPlanner.Resume(0, discard = true), DownloadPlanner.resume(partial, 9_000_001, 140, 9_000_000))
        assertEquals(DownloadPlanner.Resume(0, discard = false), DownloadPlanner.resume(partial, 0, 140, 9_000_000))
    }

    @Test
    fun `size estimates follow the bitrate`() {
        assertEquals(3_840_000L, DownloadPlanner.estimatedBytes(128, 240))
        assertEquals(0L, DownloadPlanner.estimatedBytes(0, 240))
    }
}
