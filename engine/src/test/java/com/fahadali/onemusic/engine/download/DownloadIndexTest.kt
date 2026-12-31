package com.fahadali.onemusic.engine.download

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** `downloads.json`: what is downloaded, what each album or playlist holds, and what removing one takes with it. */
class DownloadIndexTest {

    @get:Rule val folder = TemporaryFolder()

    private lateinit var scope: CoroutineScope
    private lateinit var file: File

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        file = File(folder.root, DownloadPaths.INDEX)
    }

    @After
    fun tearDown() = scope.cancel()

    private fun index() = DownloadIndex(file, scope, clock = { 42L })

    private fun song(id: String, single: Boolean = false) = DownloadedSong(
        song = SongMeta(id, "Title $id", "Artist"),
        uri = "content://media/external/audio/media/$id",
        mime = "audio/mp4",
        sizeBytes = 1_000,
        single = single,
    )

    private fun album(id: String, vararg songs: String) = DownloadCollection(id, "Album $id", songIds = songs.toList(), addedAt = 7)

    @Test
    fun `a download is written with its schema and read back`() = runBlocking {
        val index = index()
        index.put(song("a"))
        assertTrue(index.flush())
        assertTrue(file.readText().contains("\"schemaVersion\":1"))
        val again = index().load()
        assertEquals("content://media/external/audio/media/a", again.songs.getValue("a").uri)
    }

    @Test
    fun `an unreadable index is kept aside and the downloads start empty`() = runBlocking {
        file.writeText("{ broken")
        assertTrue(index().load().songs.isEmpty())
        assertTrue(folder.root.listFiles()!!.any { it.name.startsWith(DownloadPaths.INDEX + ".bad-") })
    }

    @Test
    fun `downloading an album again merges into the entry already there`() = runBlocking {
        val index = index()
        index.putCollection(album("MPREb1", "a", "b").copy(thumbnailUrl = "https://example/cover.jpg"))
        index.putCollection(album("MPREb1", "c", "a").copy(addedAt = 99))
        val merged = index.load().collections.getValue("MPREb1")
        assertEquals(listOf("c", "a", "b"), merged.songIds)
        assertEquals("https://example/cover.jpg", merged.thumbnailUrl)
        assertEquals(7L, merged.addedAt)
    }

    @Test
    fun `a song that lands is added to the collection it came with`() = runBlocking {
        val index = index()
        index.putCollection(album("MPREb1"))
        index.put(song("a"), "MPREb1")
        assertEquals(listOf("a"), index.load().collections.getValue("MPREb1").songIds)
    }

    @Test
    fun `removing an album keeps songs another album or a single download still needs`() = runBlocking {
        val index = index()
        index.putCollection(album("one", "a", "b", "c"))
        index.putCollection(album("two", "b"))
        index.put(song("a"))
        index.put(song("b"))
        index.put(song("c", single = true))
        assertEquals(setOf("a"), index.removeCollection("one"))
        assertFalse("one" in index.load().collections)
    }

    @Test
    fun `asking for an album song by itself makes it single`() = runBlocking {
        val index = index()
        index.putCollection(album("one", "a"))
        index.put(song("a"), "one")
        index.markSingle(listOf("a"))
        assertEquals(emptySet<String>(), index.removeCollection("one"))
    }

    @Test
    fun `a single download stays single when its album lands later`() = runBlocking {
        val index = index()
        index.put(song("a", single = true))
        index.put(song("a"), "one")
        assertTrue(index.load().songs.getValue("a").single)
    }

    @Test
    fun `removing songs returns their records and drops them from every collection`() = runBlocking {
        val index = index()
        index.putCollection(album("one", "a", "b"))
        index.put(song("a"))
        val gone = index.remove(setOf("a", "zzz"))
        assertEquals(listOf("a"), gone.map { it.videoId })
        assertEquals(listOf("b"), index.load().collections.getValue("one").songIds)
    }

    @Test
    fun `a missing file is marked, not forgotten`() = runBlocking {
        val index = index()
        index.put(song("a"))
        index.markMissing("a")
        val snapshot = DownloadSnapshot(index.load().songs)
        assertTrue(snapshot.songs.getValue("a").missing)
        assertFalse(snapshot.isDownloaded("a"))
    }
}
