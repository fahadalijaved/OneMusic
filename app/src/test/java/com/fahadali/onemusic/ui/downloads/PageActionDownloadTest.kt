package com.fahadali.onemusic.ui.downloads

import com.fahadali.onemusic.engine.download.DownloadCollection
import com.fahadali.onemusic.engine.download.DownloadJob
import com.fahadali.onemusic.engine.download.DownloadProgress
import com.fahadali.onemusic.engine.download.DownloadSnapshot
import com.fahadali.onemusic.engine.download.DownloadedSong
import com.fahadali.onemusic.engine.download.SongMeta
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.model.DetailPage
import com.fahadali.onemusic.engine.youtube.model.UiState
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.PageAction
import com.fahadali.onemusic.ui.youtube.ArtSizes
import com.fahadali.onemusic.ui.youtube.OnlinePageInput
import com.fahadali.onemusic.ui.youtube.OnlinePageItems
import com.fahadali.onemusic.ui.youtube.OnlinePageText
import com.fahadali.onemusic.ui.youtube.ShelfText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An album's or playlist's Download action: it is offered with the page's songs and its id, and says Download, "Downloading 4 of 12"
 * (with the ring's fraction), Downloaded, or "Download 3 more" as the downloads stand.
 */
class PageActionDownloadTest {

    private val text = object : OnlinePageText {
        override val album = "Album"
        override val playlist = "Playlist"
        override val artist = "Artist"
        override fun songCount(count: Int) = "$count songs"
        override fun disc(number: Int) = "Disc $number"
        override val topSongs = "Top songs"
        override val onThisPhone = "Songs on this phone"
        override val notCached = "Not available offline"
        override val nothingMatches = "No songs match"
    }
    private val shelfText = object : ShelfText {
        override fun showAll(title: String) = "Show all $title"
        override fun moreFor(title: String) = "More for $title"
    }

    private fun song(n: Int) = Song("v$n", "Song $n", "Marlow Fen", null, durationText = "3:00")

    private fun meta(n: Int) = SongMeta.of(song(n))

    private fun done(n: Int) = DownloadedSong(meta(n), uri = "file:///d/v$n.m4a", mime = "audio/mp4", sizeBytes = 1000L * n, addedAt = n.toLong())

    private fun job(n: Int, state: String = DownloadJob.STATE_QUEUED, collection: String? = "MPREb_1") =
        DownloadJob(meta(n), collectionId = collection, state = state, sequence = n.toLong())

    private fun album(ids: List<Int>) = DownloadCollection("MPREb_1", "Harbour Lights", songIds = ids.map { "v$it" })

    private fun actionOf(songs: List<Song>, type: BrowseType = BrowseType.ALBUM): PageAction? {
        val page = DetailPage("MPREb_1", "Harbour Lights", "Album • Marlow Fen • 2024", "art", UiState.Success(songs), type = type)
        val model = OnlinePageItems.build(OnlinePageInput(page, type), text, shelfText, ArtSizes(144, 240, 48), 1)
        val actions = model.list.items.first() as LibraryItem.PageActions
        return actions.actions.firstOrNull { it.kind == PageAction.Kind.DOWNLOAD }
    }

    @Test
    fun anAlbumOffersDownloadWithItsIdAndSongs() {
        val action = actionOf((1..3).map(::song))!!
        assertEquals("MPREb_1", action.collection)
        assertEquals(listOf("v1", "v2", "v3"), action.songs)
    }

    @Test
    fun aPageWithoutSongsOffersNoDownload() {
        assertNull(actionOf(emptyList()))
    }

    private fun state(snapshot: DownloadSnapshot, progress: Map<String, DownloadProgress> = emptyMap(), ids: List<Int> = (1..4).toList()) =
        DownloadMarks.page(DownloadMarks.of(snapshot, progress), "MPREb_1", ids.map { "v$it" })

    @Test
    fun nothingDownloadedSaysDownload() {
        assertEquals(CollectionDownload.Off, state(DownloadSnapshot(loaded = true)))
    }

    @Test
    fun whileTheSongsComeInItCountsThemAndFillsTheRing() {
        val snapshot = DownloadSnapshot(
            songs = mapOf("v1" to done(1)),
            collections = mapOf("MPREb_1" to album(listOf(1, 2, 3, 4))),
            jobs = mapOf("v2" to job(2), "v3" to job(3), "v4" to job(4)),
            loaded = true,
        )
        val running = state(snapshot, mapOf("v2" to DownloadProgress(50, 100))) as CollectionDownload.Running
        assertEquals(1, running.done)
        assertEquals(4, running.total)
        assertEquals(2, PageDownloads.current(running))
        assertEquals((1 + 0.5f) / 4, running.fraction, 0.001f)
    }

    @Test
    fun allHereSaysDownloaded() {
        val snapshot = DownloadSnapshot(
            songs = (1..4).associate { "v$it" to done(it) },
            collections = mapOf("MPREb_1" to album(listOf(1, 2, 3, 4))),
            loaded = true,
        )
        assertEquals(CollectionDownload.Done, state(snapshot))
    }

    @Test
    fun songsAddedSinceSayDownloadMore() {
        val snapshot = DownloadSnapshot(
            songs = (1..2).associate { "v$it" to done(it) },
            collections = mapOf("MPREb_1" to album(listOf(1, 2))),
            loaded = true,
        )
        assertEquals(CollectionDownload.Partial(2), state(snapshot))
    }

    @Test
    fun songsDownloadedOneByOneCountForThePage() {
        val snapshot = DownloadSnapshot(songs = mapOf("v1" to done(1).copy(single = true)), loaded = true)
        assertEquals(CollectionDownload.Partial(3), state(snapshot))
        val all = DownloadSnapshot(songs = (1..4).associate { "v$it" to done(it).copy(single = true) }, loaded = true)
        assertEquals(CollectionDownload.Done, state(all))
    }

    @Test
    fun aPausedCollectionShowsPaused() {
        val snapshot = DownloadSnapshot(
            collections = mapOf("MPREb_1" to album(listOf(1, 2))),
            jobs = mapOf("v1" to job(1, DownloadJob.STATE_PAUSED), "v2" to job(2, DownloadJob.STATE_PAUSED)),
            loaded = true,
        )
        val running = state(snapshot, ids = listOf(1, 2)) as CollectionDownload.Running
        assertTrue(running.paused)
    }
}
