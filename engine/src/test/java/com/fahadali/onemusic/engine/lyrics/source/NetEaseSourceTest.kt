package com.fahadali.onemusic.engine.lyrics.source

import com.fahadali.onemusic.engine.lyrics.LyricsTrack
import com.fahadali.onemusic.engine.lyrics.parse.Yrc
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetEaseSourceTest {
    private val search = """{"code":200,"result":{"songs":[
        {"id":1,"name":"Purple Beam","dt":60200,"ar":[{"name":"A Stranger"}]},
        {"id":2,"name":"Purple Beam","dt":140000,"ar":[{"name":"Test Group"}]},
        {"id":3,"name":"Purple Beam","dt":61000,"ar":[{"name":"Test Group"}]}
    ]}}"""

    private fun fetch(body: String) = MockWebServer().use { server ->
        server.enqueue(MockResponse().setBody(search))
        server.enqueue(MockResponse().setBody(body))
        server.start()
        val source = NetEaseSource(searchUrl = server.url("/search").toString(), lyricsUrl = server.url("/lyrics").toString())
        val lines = runBlocking {
            source.find(LyricsTrack("test", "Purple Beam", "Test Group - Topic", durationMs = 60_000))
        }!!
        assertEquals("POST", server.takeRequest().method)
        val request = server.takeRequest()
        val data = request.body.readUtf8().split('&')
        assertTrue("id=3" in data)
        assertTrue("yv=0" in data)
        lines.filterNot { it.isGap }
    }

    @Test
    fun wordTimesBeatLineTimesAndKeepPauses() {
        val row = fetch(
            """{"code":200,"yrc":{"lyric":"[1000,2000](1000,120,0)pur(1120,300,0)ple (2000,800,0)beam"},
                "lrc":{"lyric":"[00:01.00]plain"}}""",
        ).single()
        assertEquals("purple beam", row.text)
        assertEquals(2, row.words.size)
        assertEquals(2, row.words.first().syllables.size)
        assertEquals(1_420L, row.words.first().endMs)
        assertEquals(2_000L, row.words.last().startMs)
        assertEquals(2_800L, row.words.last().endMs)
    }

    @Test
    fun unspacedRunsKeepTheirWritingAndSeparateTimestamps() {
        val row = Yrc.parse("[100,500](100,200,0)一(300,300,0)二").single()
        assertEquals("一二", row.text)
        assertEquals(listOf(100L, 300L), row.words.map { it.startMs })
    }

    @Test
    fun unusableWordDataFallsBackToRealLines() {
        val row = fetch("""{"code":200,"yrc":{"lyric":"[1000,2000]invalid"},"lrc":{"lyric":"[00:01.00]plain"}}""").single()
        assertEquals("plain", row.text)
        assertFalse(row.isWordSynced)
        assertTrue(Yrc.parse("[100,200](500,40,0)one (400,40,0)two").isEmpty())
    }
}
