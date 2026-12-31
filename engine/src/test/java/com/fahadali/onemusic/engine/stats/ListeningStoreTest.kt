package com.fahadali.onemusic.engine.stats

import com.fahadali.onemusic.engine.library.LibraryGroups
import com.fahadali.onemusic.engine.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.YearMonth
import java.time.ZoneOffset

class ListeningStoreTest {

    @get:Rule val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var now = 1_796_342_400_000L // 2026-12-04 00:00 UTC
    private val directory get() = File(folder.root, ListeningStore.DIRECTORY)

    @After
    fun tearDown() = scope.cancel()

    private fun store() = ListeningStore(directory, scope, clock = { now }, zone = { ZoneOffset.UTC })

    private fun song(id: String, artist: String = "Queen & David Bowie", album: String? = "Hot Space") = Song(
        videoId = "content://media/external/audio/media/$id",
        title = "Song $id",
        artist = artist,
        thumbnailUrl = "art:$id",
        albumName = album,
        localUri = "content://media/external/audio/media/$id",
    )

    @Test
    fun aMonthFoldsTracksLeadArtistsAlbumsHoursAndDays() = runBlocking {
        val store = store()
        store.record(song("1"), 5_000L, countsAsPlay = false)
        now += 3_600_000L // 01:00
        store.record(song("1"), 5_000L, countsAsPlay = true)
        store.record(song("2", artist = "Queen"), 2_000L, countsAsPlay = false)
        store.flushAndAwait()

        val month = store.read(YearMonth.of(2026, 12))!!
        assertEquals("2026-12", month.month)
        assertEquals(ListeningStore.SCHEMA_VERSION, month.schemaVersion)
        val track = month.tracks.first { it.id.endsWith("/1") }
        assertEquals(10_000L, track.ms)
        assertEquals(1, track.plays)
        assertEquals(10_000L, track.days["2026-12-04"]!!.ms)
        assertEquals(LibraryGroups.albumKey("Hot Space", "Queen"), track.albumKey)
        // "Queen & David Bowie" is filed under Queen, with Queen's own song.
        val artist = month.artists.single()
        assertEquals("Queen", artist.name)
        assertEquals(LibraryGroups.artistKey("Queen"), artist.key)
        assertEquals(12_000L, artist.ms)
        assertEquals(1, artist.plays)
        assertEquals(12_000L, month.albums.single().ms)
        assertEquals(5_000L, month.hours[0])
        assertEquals(7_000L, month.hours[1])
        assertEquals(12_000L, month.days[4])
        assertTrue(File(directory, "2026-12.json").readText().contains("\"schemaVersion\":1"))
    }

    @Test
    fun aNewMonthGoesToItsOwnFile() = runBlocking {
        val store = store()
        store.record(song("1"), 1_000L, false)
        now += 31L * 24 * 3_600_000L
        store.record(song("1"), 2_000L, false)
        store.flushAndAwait()
        // The month before was written when this one opened.
        var waited = 0
        while (store.months().size < 2 && waited < 5_000) {
            Thread.sleep(20)
            waited += 20
        }
        assertEquals(listOf(YearMonth.of(2026, 12), YearMonth.of(2027, 1)), store.months())
        assertEquals(1_000L, store.read(YearMonth.of(2026, 12))!!.tracks.single().ms)
        assertEquals(2_000L, store.read(YearMonth.of(2027, 1))!!.tracks.single().ms)
    }

    @Test
    fun monthsAndEntriesArePrunedToTheirLimits() = runBlocking {
        val old = (0 until 40).map { YearMonth.of(2023, 1).plusMonths(it.toLong()) }
        val tracks = (0 until 650).map { TrackEntry(id = "t$it", ms = it.toLong() + 1) }
        val store = store()
        assertTrue(store.importAll(old.map { StoredBucket(month = it.toString()) } + StoredBucket(month = "2026-12", tracks = tracks)))
        store.record(song("new"), 10_000L, false)
        store.flushAndAwait()
        val months = store.months()
        assertEquals(ListeningStore.KEEP_MONTHS, months.size)
        assertEquals(YearMonth.of(2026, 12), months.last())
        val kept = store.read(YearMonth.of(2026, 12))!!.tracks
        // The 600 most heard were kept before the new song came in.
        assertEquals(ListeningStore.MAX_TRACKS + 1, kept.size)
        assertFalse(kept.any { it.id == "t0" })
        assertTrue(kept.any { it.id == "t649" })
    }

    @Test
    fun exportThenImportGivesTheSameMonthsAndReplacesRatherThanAdds() = runBlocking {
        val store = store()
        store.record(song("1"), 4_000L, true)
        val exported = store.exportAll()
        assertEquals(1, exported.size)
        store.record(song("2"), 9_000L, false)
        store.flushAndAwait()

        assertTrue(store.importAll(exported))
        val month = store.read(YearMonth.of(2026, 12))!!
        assertEquals(exported.single(), month)
        // Importing again does not double anything.
        store.importAll(exported)
        assertEquals(4_000L, store.read(YearMonth.of(2026, 12))!!.tracks.single().ms)
        // A month name that is not one is skipped.
        store.importAll(listOf(StoredBucket(month = "not-a-month")))
        assertTrue(store.months().isEmpty())
    }

    /** The phone has no room for a restored month: what was there before stays, all of it. */
    @Test
    fun aRestoreThatCannotBeWrittenLeavesTheOldListening() = runBlocking {
        val store = store()
        store.record(song("one"), 60_000, countsAsPlay = true)
        store.flushAndAwait()
        val before = store.exportAll()
        // A folder in the way of one of the months: it can't be written.
        File(directory, "2020-02.new").mkdirs()
        assertFalse(store.importAll(listOf(StoredBucket(month = "2020-01"), StoredBucket(month = "2020-02"))))
        assertEquals(before, store.exportAll())
        assertFalse(File(directory, "2020-01.new").exists())
    }

    @Test
    fun clearForgetsEverything() = runBlocking {
        val store = store()
        store.record(song("1"), 4_000L, true)
        store.flushAndAwait()
        store.clear()
        assertTrue(store.months().isEmpty())
        store.record(song("1"), 1_000L, false)
        store.flushAndAwait()
        assertEquals(1_000L, store.read(YearMonth.of(2026, 12))!!.tracks.single().ms)
    }

    @Test
    fun aNewerVersionsMonthIsNeverWrittenOver() = runBlocking {
        directory.mkdirs()
        val file = File(directory, "2026-12.json")
        val newer = """{"schemaVersion":99,"month":"2026-12","tracks":[{"id":"x","plays":7}],"future":true}"""
        file.writeText(newer)
        val store = store()
        store.record(song("1"), 5_000L, countsAsPlay = true)
        store.flushAndAwait()
        assertEquals(newer, file.readText())
    }

    @Test
    fun anUnreadableMonthIsKeptAsideBeforeStartingAgain() = runBlocking {
        directory.mkdirs()
        val file = File(directory, "2026-12.json")
        file.writeText("{\"month\":\"2026-12\",\"tracks\":[{\"id\"")
        val store = store()
        store.record(song("1"), 5_000L, countsAsPlay = true)
        store.flushAndAwait()
        val aside = directory.listFiles()!!.single { it.name.startsWith("2026-12.json.bad-") }
        assertTrue(aside.readText().startsWith("{\"month\""))
        assertEquals(1, store.read(YearMonth.of(2026, 12))!!.tracks.single().plays)
        assertEquals(listOf(YearMonth.of(2026, 12)), store.months())
    }
}
