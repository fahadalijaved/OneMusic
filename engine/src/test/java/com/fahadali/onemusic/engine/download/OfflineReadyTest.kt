package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What plays with no connection: songs on the phone, downloads, and songs held whole in the song cache. */
class OfflineReadyTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val snapshot = MutableStateFlow(DownloadSnapshot.EMPTY)
    private val cached = MutableStateFlow<Set<String>>(emptySet())
    private val ready = OfflineReady(snapshot, cached, scope)

    @After
    fun tearDown() = scope.cancel()

    private fun online(id: String) = Song(videoId = id, title = id, artist = "Artist", thumbnailUrl = null)

    private fun downloaded(id: String, missing: Boolean = false) = DownloadedSong(
        song = SongMeta(id, id, "Artist"),
        uri = "content://media/external/audio/media/1",
        mime = "audio/mp4",
        missing = missing,
    )

    @Test
    fun `a song on the phone is always ready`() {
        val local = online("aaaaaaaaaaa").copy(videoId = "local:42", localUri = "content://media/external/audio/media/42")
        assertTrue(ready.isReady(local))
    }

    @Test
    fun `a youtube music song is ready when downloaded or whole in the song cache`() {
        assertFalse(ready.isReady(online("aaaaaaaaaaa")))
        snapshot.value = DownloadSnapshot(songs = mapOf("aaaaaaaaaaa" to downloaded("aaaaaaaaaaa")), loaded = true)
        assertTrue(ready.isReady(online("aaaaaaaaaaa")))

        assertFalse(ready.isReady("bbbbbbbbbbb"))
        cached.value = setOf("bbbbbbbbbbb")
        assertTrue(ready.isReady("bbbbbbbbbbb"))
    }

    @Test
    fun `a download whose file went missing is not ready`() {
        snapshot.value = DownloadSnapshot(songs = mapOf("aaaaaaaaaaa" to downloaded("aaaaaaaaaaa", missing = true)), loaded = true)
        assertFalse(ready.isReady("aaaaaaaaaaa"))
    }

    @Test
    fun `counts list cached songs apart from downloads, without counting one twice`() = runBlocking {
        snapshot.value = DownloadSnapshot(songs = mapOf("aaaaaaaaaaa" to downloaded("aaaaaaaaaaa")), loaded = true)
        cached.value = setOf("aaaaaaaaaaa", "bbbbbbbbbbb")
        // The two lists come one after the other: for a moment both songs may count as cached.
        val both = OfflineReady.Counts(downloaded = 1, cached = 1)
        assertEquals(both, withTimeout(10_000) { ready.counts.first { it == both } })
        assertEquals(setOf("aaaaaaaaaaa", "bbbbbbbbbbb"), withTimeout(10_000) { ready.readyIds.first { it.size == 2 } })
    }
}
