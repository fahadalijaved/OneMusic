package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.download.tag.MediaTagger
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.MemoryPrefs
import com.fahadali.onemusic.engine.settings.SettingsStore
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Collections

/**
 * Removing downloads another install made (found again after a reinstall): Android must confirm, so they are left with their records
 * and one confirm for all of them comes back; this install's own go at once. Accepted, their records go too. With no confirm on the
 * phone (before Android 11) they are only forgotten.
 */
class RemoveConsentTest {

    @get:Rule val folder = TemporaryFolder()

    private lateinit var scope: CoroutineScope
    private val deleted = Collections.synchronizedList(mutableListOf<String>())
    private val asked = Collections.synchronizedList(mutableListOf<List<String>>())
    @Volatile private var confirmOnPhone = true

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @After
    fun tearDown() = scope.cancel()

    private val destination = object : DownloadDestination {
        override fun freeBytes(location: DownloadStore.Location) = 1L shl 33
        override fun space(location: DownloadStore.Location) = (1L shl 33) to (1L shl 34)
        override fun partialFreeBytes() = 1L shl 33
        override fun commit(partial: File, song: Song, extension: String, mime: String, location: DownloadStore.Location) = error("not here")
        override fun exists(uri: String) = true
        override fun delete(uri: String): Boolean = deleted.add(uri)
        override fun deleteRequest(uris: List<String>): DeleteConsent? = if (confirmOnPhone) DeleteConsent(uris, null).also { asked += uris } else null
    }

    private fun record(id: String, owned: Boolean) =
        DownloadedSong(SongMeta(id, "T $id", "A"), uri = "content://media/external/audio/media/$id", mime = "audio/mp4", sizeBytes = 10, owned = owned)

    private suspend fun downloads(vararg songs: DownloadedSong): Downloads {
        val root = folder.newFolder()
        val made = Downloads(
            dir = { root },
            settings = SettingsStore(MemoryPrefs()),
            runtime = RuntimeState(),
            scope = scope,
            destination = destination,
            tagger = { MediaTagger(File(root, "art"), folder.root, mayFetch = { false }) },
            io = Dispatchers.IO,
        )
        made.start()
        withTimeout(10_000) { made.snapshot.first { it.loaded } }
        return made.also { seed(it, songs.toList()) }
    }

    private suspend fun seed(downloads: Downloads, songs: List<DownloadedSong>) {
        val relink = DownloadRelink(
            object : DownloadRelink.MusicFolder {
                override fun files() = songs.map {
                    DownloadRelink.FoundFile(it.uri, null, it.mime, it.sizeBytes, it.song.title, it.song.artist, null, 0, 1, if (it.owned) "com.fahadali.onemusic" else null)
                }
                override fun head(uri: String, maxBytes: Int) = songs.first { it.uri == uri }.let { idHead(it.videoId) }
            },
            "com.fahadali.onemusic",
        )
        assertEquals(songs.size, downloads.relink(relink))
        withTimeout(10_000) { downloads.snapshot.first { s -> songs.all { it.videoId in s.songs } } }
    }

    private fun idHead(id: String): ByteArray {
        val comment = "ONEMUSIC_ID=$id".toByteArray()
        val n = comment.size
        return byteArrayOf(0, 0, 0, 0, n.toByte(), 0, 0, 0) + comment
    }

    @Test
    fun `another install's files need one confirm, this install's go at once`() = runBlocking<Unit> {
        val d = downloads(record("aaaaaaaaaaa", owned = true), record("bbbbbbbbbbb", owned = false), record("ccccccccccc", owned = false))
        val result = d.remove(setOf("aaaaaaaaaaa", "bbbbbbbbbbb", "ccccccccccc"))
        assertTrue(result is RemoveResult.NeedsConsent)
        result as RemoveResult.NeedsConsent
        assertEquals(setOf("bbbbbbbbbbb", "ccccccccccc"), result.ids)
        assertEquals(1, asked.size)
        assertEquals(2, asked.single().size)
        assertEquals(RemoveResult.Removed(1, 10), result.removed)
        assertEquals(listOf("content://media/external/audio/media/aaaaaaaaaaa"), deleted.toList())
        // Still there until Android's confirm is accepted.
        val left = withTimeout(10_000) { d.snapshot.first { "aaaaaaaaaaa" !in it.songs } }
        assertTrue("bbbbbbbbbbb" in left.songs && "ccccccccccc" in left.songs)
        assertEquals(RemoveResult.Removed(2, 20), d.forgetRemoved(result.ids))
        withTimeout(10_000) { d.snapshot.first { it.songs.isEmpty() } }
    }

    @Test
    fun `only this install's files need no confirm`() = runBlocking<Unit> {
        val d = downloads(record("aaaaaaaaaaa", owned = true))
        assertEquals(RemoveResult.Removed(1, 10), d.remove(setOf("aaaaaaaaaaa")))
        assertTrue(asked.isEmpty())
    }

    @Test
    fun `with no confirm on the phone, another install's files are forgotten`() = runBlocking<Unit> {
        confirmOnPhone = false
        val d = downloads(record("bbbbbbbbbbb", owned = false))
        assertEquals(RemoveResult.Removed(1, 10), d.remove(setOf("bbbbbbbbbbb")))
        assertFalse(asked.isNotEmpty())
    }

    @Test
    fun `re-tag passes skip another install's files`() = runBlocking<Unit> {
        val d = downloads(record("aaaaaaaaaaa", owned = true), record("bbbbbbbbbbb", owned = false))
        assertEquals(listOf("aaaaaaaaaaa"), d.retaggable().map { it.videoId })
    }
}
