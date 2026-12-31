package com.fahadali.onemusic.engine.lyrics.source

import com.fahadali.onemusic.engine.lyrics.LyricsTrack
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

/** [LrcLibSource] against a local server answering in LRCLIB's shapes. Made-up songs and words. */
class LrcLibSourceTest {

    private lateinit var server: MockWebServer
    private var get: (RecordedRequest) -> MockResponse = { MockResponse().setResponseCode(404) }
    private var search: (RecordedRequest) -> MockResponse = { MockResponse().setBody("[]") }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.encodedPath) {
                "/api/get" -> get(request)
                "/api/search" -> search(request)
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private val source by lazy { LrcLibSource(baseUrl = server.url("/api").toString().trimEnd('/')) }

    private val track = LyricsTrack(
        mediaId = "dQw4w9WgXcQ",
        title = "Paper Boats (Official Video)",
        artist = "The Made Up Band - Topic",
        durationMs = 201_400,
        videoId = "dQw4w9WgXcQ",
    )

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private val syncedHit = """
        {"id":1,"trackName":"Paper Boats","artistName":"The Made Up Band","duration":201.0,"instrumental":false,
         "plainLyrics":"we fold the paper\nwe let it go","syncedLyrics":"[00:12.00]we fold the paper\n[00:15.50]we let it go"}
    """.trimIndent()

    @Test
    fun `the exact lookup is asked with the cleaned title, artist and length, and its synced lines kept`() = runBlocking {
        get = { json(syncedHit) }
        val lines = source.find(track)!!.filterNot { it.isGap }
        assertEquals(listOf("we fold the paper", "we let it go"), lines.map { it.text })
        assertEquals(12_000L, lines[0].timeMs)
        val asked = server.takeRequest().requestUrl!!
        assertEquals("Paper Boats", asked.queryParameter("track_name"))
        assertEquals("The Made Up Band", asked.queryParameter("artist_name"))
        assertEquals("201", asked.queryParameter("duration"))
    }

    @Test
    fun `every request names OneMusic`() = runBlocking {
        get = { json(syncedHit) }
        source.find(track)
        val agent = server.takeRequest().getHeader("User-Agent").orEmpty()
        assertTrue(agent, agent.startsWith("OneMusic") && agent.contains("(+https://github.com/fahadalijaved/OneMusic)"))
    }

    @Test
    fun `with no exact match the closest synced search hit is taken`() = runBlocking {
        search = {
            json(
                """[
                {"trackName":"Paper Boats","duration":340.0,"syncedLyrics":"[00:01.00]a much longer edit"},
                {"trackName":"Paper Boats","duration":203.0,"syncedLyrics":"[00:02.00]the right edit"},
                {"trackName":"Paper Boats","duration":201.0,"plainLyrics":"plain only"}
                ]""",
            )
        }
        assertEquals("the right edit", source.find(track)!!.single { !it.isGap }.text)
    }

    @Test
    fun `a search hit far from the song's length is another recording`() = runBlocking {
        search = { json("""[{"trackName":"Paper Boats","duration":260.0,"syncedLyrics":"[00:01.00]the extended mix"}]""") }
        assertNull(source.find(track))
    }

    @Test
    fun `plain words are the fallback when nothing is synced`() = runBlocking {
        get = { json("""{"trackName":"Paper Boats","duration":201.0,"plainLyrics":"we fold the paper\n\nwe let it go","syncedLyrics":null}""") }
        val lines = source.find(track)!!
        assertEquals(listOf("we fold the paper", "we let it go"), lines.map { it.text })
        assertTrue(lines.all { it.timeMs == 0L })
    }

    @Test
    fun `plain words from a search hit are the fallback too`() = runBlocking {
        search = { json("""[{"trackName":"Paper Boats","duration":199.0,"plainLyrics":"only the words"}]""") }
        assertEquals(listOf("only the words"), source.find(track)!!.map { it.text })
    }

    @Test
    fun `an instrumental is no lyrics and the search is not asked`() = runBlocking {
        get = { json("""{"trackName":"Paper Boats","duration":201.0,"instrumental":true,"plainLyrics":null,"syncedLyrics":null}""") }
        search = { error("not asked") }
        assertNull(source.find(track))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `without a length only the search is asked`() = runBlocking {
        search = { json("""[{"trackName":"Paper Boats","duration":201.0,"syncedLyrics":"[00:02.00]first hit"}]""") }
        assertEquals("first hit", source.find(track.copy(durationMs = 0)).orEmpty().single { !it.isGap }.text)
        assertEquals("/api/search", server.takeRequest().requestUrl!!.encodedPath)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `a server error is a failure to ask, not a miss`() {
        get = { MockResponse().setResponseCode(503) }
        val error = runCatching { runBlocking { source.find(track) } }.exceptionOrNull()
        assertTrue("expected an IOException, got $error", error is IOException)
    }
}
