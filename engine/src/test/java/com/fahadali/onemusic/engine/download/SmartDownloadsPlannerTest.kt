package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.stats.DayStats
import com.fahadali.onemusic.engine.stats.StoredBucket
import com.fahadali.onemusic.engine.stats.TrackEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * What Smart downloads keeps: Favourites first, then On repeat, within the cap; it removes only what it downloaded itself once that
 * has left every source, never what the listener downloaded, and never a song of a downloaded album or playlist.
 */
class SmartDownloadsPlannerTest {

    private val mb = 1024L * 1024

    /** Eleven-character ids, as YouTube's are. */
    private fun id(n: Int) = "smart%06d".format(n)

    private fun song(n: Int) = Song(videoId = id(n), title = "Song $n", artist = "Artist", thumbnailUrl = null)

    private fun record(n: Int, origin: String, size: Long = 5 * mb, missing: Boolean = false) =
        DownloadedSong(SongMeta.of(song(n)), uri = "file:///d/${id(n)}.m4a", mime = "audio/mp4", sizeBytes = size, origin = origin, missing = missing)

    private fun job(n: Int, origin: String, collection: String? = null) =
        DownloadJob(SongMeta.of(song(n)), collectionId = collection, origin = origin, sequence = n.toLong())

    private fun snapshot(
        songs: List<DownloadedSong> = emptyList(),
        jobs: List<DownloadJob> = emptyList(),
        collections: List<DownloadCollection> = emptyList(),
    ) = DownloadSnapshot(songs.associateBy { it.videoId }, collections.associateBy { it.id }, jobs.associateBy { it.videoId }, loaded = true)

    private val fiveMb: (Song) -> Long = { 5 * mb }

    @Test
    fun `favourites come first, then on repeat, without the ones already here or queued`() {
        val plan = SmartDownloadsPlanner.plan(
            favourites = listOf(song(1), song(2), song(3)),
            onRepeat = listOf(song(3), song(4), song(5)),
            snapshot = snapshot(songs = listOf(record(2, DownloadOrigin.USER)), jobs = listOf(job(5, DownloadOrigin.QUEUE))),
            capBytes = 100 * mb,
            estimate = fiveMb,
        )
        assertEquals(listOf(id(1), id(3), id(4)), plan.add.map { it.videoId })
        assertTrue(plan.remove.isEmpty())
    }

    @Test
    fun `the cap counts what smart downloads holds, and a song that does not fit is passed over`() {
        val plan = SmartDownloadsPlanner.plan(
            favourites = listOf(song(1), song(2), song(3), song(4)),
            onRepeat = emptyList(),
            // 12 MB held by Smart downloads already; the listener's own 50 MB costs it nothing.
            snapshot = snapshot(songs = listOf(record(1, DownloadOrigin.SMART, 12 * mb), record(9, DownloadOrigin.USER, 50 * mb))),
            capBytes = 25 * mb,
            estimate = { s -> if (s.videoId == id(3)) 20 * mb else 5 * mb },
        )
        assertEquals(listOf(id(2), id(4)), plan.add.map { it.videoId })
        assertEquals(22 * mb, plan.usedBytes)
    }

    @Test
    fun `smart songs that left every source go, the listener's never do`() {
        val album = DownloadCollection("MPREb_x", "Album", songIds = listOf(id(7)))
        val plan = SmartDownloadsPlanner.plan(
            favourites = listOf(song(1)),
            onRepeat = listOf(song(2)),
            snapshot = snapshot(
                songs = listOf(
                    record(1, DownloadOrigin.SMART),
                    record(2, DownloadOrigin.SMART),
                    record(3, DownloadOrigin.SMART), // left both lists: goes
                    record(4, DownloadOrigin.USER), // the listener's: stays
                    record(5, DownloadOrigin.QUEUE), // asked for with the queue: stays
                    record(7, DownloadOrigin.SMART), // in a downloaded album: stays
                ),
                jobs = listOf(job(8, DownloadOrigin.SMART), job(9, DownloadOrigin.USER)),
                collections = listOf(album),
            ),
            capBytes = 100 * mb,
            estimate = fiveMb,
        )
        assertEquals(setOf(id(3), id(8)), plan.remove)
        assertTrue(plan.add.isEmpty())
    }

    @Test
    fun `a lower cap stops new downloads but deletes nothing still wanted`() {
        val plan = SmartDownloadsPlanner.plan(
            favourites = listOf(song(1), song(2), song(3)),
            onRepeat = emptyList(),
            snapshot = snapshot(songs = listOf(record(1, DownloadOrigin.SMART, 30 * mb), record(2, DownloadOrigin.SMART, 30 * mb))),
            capBytes = 20 * mb,
            estimate = fiveMb,
        )
        assertTrue(plan.add.isEmpty())
        assertTrue(plan.remove.isEmpty())
    }

    @Test
    fun `songs it fetched for a followed playlist keep counting against the cap, run after run`() {
        // Run 1 left 15 MB of Favourites and 10 MB of a followed playlist's new songs, all Smart downloads' own, under a 25 MB cap.
        val playlist = DownloadCollection("VLPLfollowed", "Playlist", kind = DownloadCollection.KIND_PLAYLIST, songIds = listOf(id(4), id(5)))
        val afterFirst = snapshot(
            songs = listOf(
                record(1, DownloadOrigin.SMART),
                record(2, DownloadOrigin.SMART),
                record(3, DownloadOrigin.SMART),
                record(4, DownloadOrigin.SMART),
                record(5, DownloadOrigin.SMART),
            ),
            collections = listOf(playlist),
        )
        // Run 2: the cap is full, so nothing more comes, and the playlist's songs (still in it) are not removed.
        val plan = SmartDownloadsPlanner.plan(
            favourites = listOf(song(1), song(2), song(3), song(6)),
            onRepeat = listOf(song(7)),
            snapshot = afterFirst,
            capBytes = 25 * mb,
            estimate = fiveMb,
        )
        assertTrue(plan.add.isEmpty())
        assertTrue(plan.remove.isEmpty())
        assertEquals(25 * mb, plan.usedBytes)
    }

    @Test
    fun `songs on the phone are never smart downloads`() {
        val local = Song(videoId = "content://media/external/audio/media/4", title = "Local", artist = "A", thumbnailUrl = null, localUri = "content://media/external/audio/media/4")
        val plan = SmartDownloadsPlanner.plan(listOf(local), emptyList(), snapshot(), 100 * mb, fiveMb)
        assertTrue(plan.add.isEmpty())
    }

    @Test
    fun `on repeat is the most played in the last thirty days`() {
        val today = LocalDate.of(2026, 12, 16)
        fun entry(n: Int, last: Long, vararg days: Pair<String, Int>) = TrackEntry(
            id = id(n), title = "Song $n", artist = "Artist", plays = days.sumOf { it.second }, last = last,
            days = days.associate { (day, plays) -> day to DayStats(ms = plays * 200_000L, plays = plays) }.toMutableMap(),
        )
        val december = StoredBucket(
            month = "2026-12",
            tracks = listOf(
                entry(1, last = 10, "2026-12-15" to 3),
                entry(2, last = 20, "2026-12-14" to 5),
                entry(3, last = 30, "2026-12-01" to 3),
                // A file on the phone: not a YouTube Music song.
                TrackEntry(id = "content://media/external/audio/media/9", title = "Local", plays = 40, days = mutableMapOf("2026-12-15" to DayStats(1, 40))),
            ),
        )
        val november = StoredBucket(
            month = "2026-11",
            tracks = listOf(
                entry(1, last = 5, "2026-11-20" to 4), // inside the 30 days: counts with December's plays
                entry(4, last = 1, "2026-11-01" to 50), // older than 30 days: does not count
            ),
        )
        val songs = SmartDownloadsPlanner.onRepeat(listOf(december, november), today)
        assertEquals(listOf(id(1), id(2), id(3)), songs.map { it.videoId })
        assertEquals(listOf(id(1)), SmartDownloadsPlanner.onRepeat(listOf(december, november), today, limit = 1).map { it.videoId })
    }

    @Test
    fun `the estimate follows a song's length`() {
        val song = Song(videoId = id(1), title = "T", artist = "A", thumbnailUrl = null, durationText = "4:00")
        assertEquals(128L * 1000 / 8 * 240, SmartDownloadsPlanner.estimate(song, 128))
        assertEquals(SmartDownloadsPlanner.estimate(song, 128), SmartDownloadsPlanner.estimate(song.copy(durationText = null), 128))
    }
}
