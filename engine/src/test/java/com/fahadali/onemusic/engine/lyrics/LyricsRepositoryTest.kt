package com.fahadali.onemusic.engine.lyrics

import com.fahadali.onemusic.engine.lyrics.FakeSource.Companion.lineSynced
import com.fahadali.onemusic.engine.lyrics.FakeSource.Companion.plain
import com.fahadali.onemusic.engine.lyrics.FakeSource.Companion.wordSynced
import com.fahadali.onemusic.engine.lyrics.LyricsSource.EMBEDDED
import com.fahadali.onemusic.engine.lyrics.LyricsSource.KUGOU
import com.fahadali.onemusic.engine.lyrics.LyricsSource.LRCLIB
import com.fahadali.onemusic.engine.lyrics.LyricsSource.LRC_RED
import com.fahadali.onemusic.engine.lyrics.LyricsSource.YOUTUBE_MUSIC
import com.fahadali.onemusic.engine.lyrics.RepositoryRig.Companion.downloaded
import com.fahadali.onemusic.engine.lyrics.RepositoryRig.Companion.streamed
import com.fahadali.onemusic.engine.lyrics.embedded.EmbeddedLyrics
import com.fahadali.onemusic.engine.lyrics.embedded.TagBytes
import com.fahadali.onemusic.engine.lyrics.source.LrcLibSource
import com.fahadali.onemusic.engine.net.OfflineModeException
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.MemoryPrefs
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

/** Where [LyricsRepository] looks, in what order, what it keeps, and what it never keeps. Made-up words throughout. */
class LyricsRepositoryTest {

    @get:Rule val folder = TemporaryFolder()

    private fun TestScope.rig(sourceBudgetMs: Long = LyricsRepository.SOURCE_BUDGET_MS) =
        RepositoryRig(this, folder.root, sourceBudgetMs = sourceBudgetMs)

    private fun LyricsResult.found() = this as LyricsResult.Found

    // ---- The file first ----

    @Test
    fun `timed lyrics in the file end the lookup`() = runTest {
        val rig = rig()
        rig.files[downloaded.localUri!!] = TagBytes.flac("LYRICS=[00:01.00]from the file\n[00:03.00]second line")
        rig.of(YOUTUBE_MUSIC).answer = { wordSynced("from the network") }
        val found = rig.repository.forTrack(downloaded).found()
        assertEquals(EMBEDDED, found.source)
        assertEquals(listOf("from the file", "second line"), found.lines.filterNot { it.isGap }.map { it.text })
        assertEquals(0, rig.of(YOUTUBE_MUSIC).asked)
    }

    @Test
    fun `plain words in the file lose to timed lines from a source`() = runTest {
        val rig = rig()
        rig.files[downloaded.localUri!!] = TagBytes.flac("LYRICS=plain from the file")
        rig.of(LRCLIB).answer = { lineSynced("timed from the network") }
        assertEquals(LRCLIB, rig.repository.forTrack(downloaded).found().source)
    }

    @Test
    fun `plain words in the file stand when no source has timed ones`() = runTest {
        val rig = rig()
        rig.files[downloaded.localUri!!] = TagBytes.flac("LYRICS=plain from the file")
        rig.of(LRCLIB).answer = { plain("plain from the network") }
        val found = rig.repository.forTrack(downloaded).found()
        assertEquals(EMBEDDED, found.source)
        assertEquals("plain from the file", found.lines.single().text)
    }

    @Test
    fun `the file's isrc is handed to the sources`() = runTest {
        val rig = rig()
        rig.enable(LRC_RED)
        rig.files[downloaded.localUri!!] = TagBytes.flac("ISRC=ZZOM71029604")
        var isrc: String? = null
        rig.of(LRC_RED).answer = { isrc = it.isrc; wordSynced("by its code") }
        rig.repository.forTrack(downloaded)
        assertEquals("ZZOM71029604", isrc)
    }

    @Test
    fun `plain file words stand offline`() = runTest {
        val rig = rig()
        rig.offline = true
        rig.files[downloaded.localUri!!] = TagBytes.flac("LYRICS=plain from the file")
        assertEquals(EMBEDDED, rig.repository.forTrack(downloaded).found().source)
    }

    // ---- The cache ----

    @Test
    fun `enabling a word source upgrades cached lines without refetching them`() = runTest {
        val rig = rig()
        rig.of(LRCLIB).answer = { lineSynced("kept") }
        assertEquals(LRCLIB, rig.repository.forTrack(streamed).found().source)
        rig.enable(LRCLIB, LyricsSource.NETEASE)
        rig.of(LyricsSource.NETEASE).answer = { wordSynced("timed") }
        rig.offline = true
        assertEquals(LRCLIB, rig.repository.forTrack(streamed).found().source)
        rig.offline = false
        assertEquals(LyricsSource.NETEASE, rig.repository.forTrack(streamed).found().source)
        assertEquals(1, rig.of(LRCLIB).asked)
    }


    @Test
    fun `a second look is answered from the cache and search again asks afresh`() = runTest {
        val rig = rig()
        rig.of(LRCLIB).answer = { lineSynced("kept") }
        rig.repository.forTrack(streamed)
        assertEquals(LRCLIB, rig.repository.forTrack(streamed).found().source)
        assertEquals(1, rig.of(LRCLIB).asked)
        rig.repository.forTrack(streamed, force = true)
        assertEquals(2, rig.of(LRCLIB).asked)
    }

    @Test
    fun `cached lyrics from a source since turned off are not shown`() = runTest {
        val rig = rig()
        rig.of(LRCLIB).answer = { lineSynced("from lrclib") }
        rig.repository.forTrack(streamed)
        rig.enable(YOUTUBE_MUSIC)
        rig.of(YOUTUBE_MUSIC).answer = { lineSynced("from youtube music") }
        assertEquals(YOUTUBE_MUSIC, rig.repository.forTrack(streamed).found().source)
    }

    @Test
    fun `a song every source cleanly missed is remembered as not found`() = runTest {
        val rig = rig()
        assertEquals(LyricsResult.NotFound(listOf(YOUTUBE_MUSIC, LRCLIB)), rig.repository.forTrack(streamed))
        rig.repository.forTrack(streamed)
        assertEquals(1, rig.of(YOUTUBE_MUSIC).asked)
        assertTrue(rig.cache.read(streamed.key) is LyricsCache.Entry.NotFound)
    }

    @Test
    fun `a miss where a source could not be reached is not remembered`() = runTest {
        val rig = rig()
        rig.of(LRCLIB).answer = { throw IOException("reset") }
        assertTrue(rig.repository.forTrack(streamed) is LyricsResult.NotFound)
        assertNull(rig.cache.read(streamed.key))
        rig.repository.forTrack(streamed)
        assertEquals(2, rig.of(LRCLIB).asked)
    }

    @Test
    fun `a not-found from before a source was turned on is asked again`() = runTest {
        val rig = rig()
        rig.repository.forTrack(streamed)
        rig.enable(YOUTUBE_MUSIC, LRCLIB, KUGOU)
        rig.of(KUGOU).answer = { lineSynced("found later") }
        assertEquals(KUGOU, rig.repository.forTrack(streamed).found().source)
    }

    // ---- Offline ----

    @Test
    fun `offline with nothing kept is offline, asks nobody, and is not cached`() = runTest {
        val rig = rig()
        rig.offline = true
        assertEquals(LyricsResult.Offline, rig.repository.forTrack(streamed))
        assertEquals(0, rig.sources.sumOf { it.asked })
        assertNull(rig.cache.read(streamed.key))
    }

    @Test
    fun `offline still shows what was kept`() = runTest {
        val rig = rig()
        rig.of(LRCLIB).answer = { lineSynced("kept") }
        rig.repository.forTrack(streamed)
        rig.offline = true
        assertEquals(LRCLIB, rig.repository.forTrack(streamed).found().source)
    }

    @Test
    fun `every request refused by Offline mode is offline and not cached`() = runTest {
        val rig = rig()
        rig.sources.forEach { it.answer = { throw OfflineModeException() } }
        assertEquals(LyricsResult.Offline, rig.repository.forTrack(streamed))
        assertNull(rig.cache.read(streamed.key))
    }

    // ---- Budgets ----

    @Test
    fun `a source past its budget is given up on and the others answer`() = runTest {
        val rig = rig()
        rig.of(YOUTUBE_MUSIC).apply { delayMs = 60_000; answer = { lineSynced("too late") } }
        rig.of(LRCLIB).apply { delayMs = 1_000; answer = { lineSynced("in time") } }
        val found = rig.repository.forTrack(streamed).found()
        assertEquals(LRCLIB, found.source)
        assertEquals(LyricsRepository.SOURCE_BUDGET_MS, testScheduler.currentTime)
        assertEquals(ProviderState.NOT_FOUND, found.others[YOUTUBE_MUSIC])
        // Ran out of time is not "has none": the next look asks again.
        assertNull(rig.cache.read(streamed.key)?.takeIf { it is LyricsCache.Entry.NotFound })
    }

    @Test
    fun `the whole race stops at its budget with what is in`() = runTest {
        val rig = rig(sourceBudgetMs = 60_000)
        rig.enable(YOUTUBE_MUSIC, LRCLIB, LRC_RED)
        rig.of(YOUTUBE_MUSIC).answer = { plain("plain, in at once") }
        rig.of(LRCLIB).apply { delayMs = 45_000; answer = { lineSynced("too late") } }
        val found = rig.repository.forTrack(streamed).found()
        assertEquals(YOUTUBE_MUSIC, found.source)
        assertEquals(LyricsRepository.TOTAL_BUDGET_MS, testScheduler.currentTime)
        assertEquals(ProviderState.NOT_FETCHED, found.others[LRCLIB])
    }

    // ---- The listener's choice ----

    @Test
    fun `a source picked for a song is the only one asked`() = runTest {
        val rig = rig()
        rig.of(YOUTUBE_MUSIC).answer = { wordSynced("automatic would pick this") }
        rig.of(KUGOU).answer = { plain("picked") }
        rig.repository.choose(streamed, KUGOU)
        val found = rig.repository.forTrack(streamed).found()
        assertEquals(KUGOU, found.source)
        assertEquals(0, rig.of(YOUTUBE_MUSIC).asked)
    }

    @Test
    fun `a source asked on its own is shown at once when picked`() = runTest {
        val rig = rig()
        rig.of(LRCLIB).answer = { lineSynced("automatic") }
        rig.of(KUGOU).answer = { lineSynced("the other one") }
        rig.repository.forTrack(streamed)
        assertEquals(ProviderState.FOUND, rig.repository.fetchOne(streamed, KUGOU))
        rig.repository.choose(streamed, KUGOU)
        assertEquals("the other one", rig.repository.forTrack(streamed).found().lines.first { !it.isGap }.text)
        assertEquals(1, rig.of(KUGOU).asked)
    }

    @Test
    fun `search again forgets the pick and the cache`() = runTest {
        val rig = rig()
        rig.of(LRCLIB).answer = { lineSynced("automatic") }
        rig.of(KUGOU).answer = { lineSynced("picked") }
        rig.repository.choose(streamed, KUGOU)
        rig.repository.forTrack(streamed)
        rig.repository.forget(streamed)
        assertNull(rig.choices.sourceOf(streamed.key))
        assertEquals(LRCLIB, rig.repository.forTrack(streamed).found().source)
    }

    // ---- What every answer goes through ----

    @Test
    fun `a pure-music notice is no lyrics`() = runTest {
        val rig = rig()
        rig.of(YOUTUBE_MUSIC).answer = { lineSynced("纯音乐，请欣赏") }
        rig.of(LRCLIB).answer = { plain("the real words") }
        assertEquals(LRCLIB, rig.repository.forTrack(streamed).found().source)
    }

    @Test
    fun `a source that throws something unexpected is a miss, not a crash`() = runTest {
        val rig = rig()
        rig.of(YOUTUBE_MUSIC).answer = { error("parser fell over") }
        rig.of(LRCLIB).answer = { lineSynced("still here") }
        assertEquals(LRCLIB, rig.repository.forTrack(streamed).found().source)
    }

    // ---- Against a recorded server ----

    @Test
    fun `lrclib's recorded answer comes through the whole path`() {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"id":7,"trackName":"Paper Boats","artistName":"The Made Up Band","duration":201.0,"instrumental":false,""" +
                    """"plainLyrics":"we fold the paper","syncedLyrics":"[00:12.00]we fold the paper\n[00:15.50]we let it go"}""",
            ),
        )
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            runBlocking {
                val repository = LyricsRepository(
                    sources = listOf(LrcLibSource(baseUrl = server.url("/api").toString().trimEnd('/'))),
                    embedded = EmbeddedLyrics { null },
                    cache = LyricsCache(folder.newFolder("cache")),
                    choices = LyricsChoices(folder.newFile("choices.json").also { it.delete() }, scope),
                    settings = SettingsStore(MemoryPrefs()).also { it[Keys.LYRICS_SOURCES] = listOf(LRCLIB.word) },
                    offline = { false },
                )
                val found = repository.forTrack(streamed.copy(videoId = null)).found()
                assertEquals(LRCLIB, found.source)
                assertEquals(listOf("we fold the paper", "we let it go"), found.lines.filterNot { it.isGap }.map { it.text })
                assertEquals("/api/get", server.takeRequest().requestUrl!!.encodedPath)
            }
        } finally {
            scope.cancel()
            server.shutdown()
        }
    }
}
