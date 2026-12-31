package com.fahadali.onemusic.engine.lyrics.source

import com.fahadali.onemusic.engine.lyrics.LyricsTrack
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** [YouTubeMusicSource.find] over recorded-shape pages: which page it asks for, and which answer it keeps. Made-up words. */
class YouTubeMusicSourceTest {

    private fun page(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    private fun watchPage(lyricsTitle: String, browseId: String) = page(
        """
        {"contents":{"singleColumnMusicWatchNextResultsRenderer":{"tabbedRenderer":{"watchNextTabbedResultsRenderer":{"tabs":[
          {"tabRenderer":{"title":"Up next","content":{}}},
          {"tabRenderer":{"title":"$lyricsTitle","endpoint":{"browseEndpoint":{"browseId":"$browseId","params":"cGFyYW1z"}}}},
          {"tabRenderer":{"title":"Related","endpoint":{"browseEndpoint":{"browseId":"MPTRt_related","params":"cmVs"}}}}
        ]}}}}}
        """.trimIndent(),
    )

    private val timedPage = page(
        """
        {"contents":{"elementRenderer":{"newElement":{"type":{"componentType":{"model":{"timedLyricsModel":{"lyricsData":{
          "timedLyricsData":[
            {"lyricLine":"a made-up opening line","cueRange":{"startTimeMilliseconds":"1000","endTimeMilliseconds":"3000"}},
            {"lyricLine":"and another after it","cueRange":{"startTimeMilliseconds":"3000","endTimeMilliseconds":"5000"}}
          ]}}}}}}}}}
        """.trimIndent(),
    )

    private val plainPage = page(
        """
        {"contents":{"sectionListRenderer":{"contents":[{"musicDescriptionShelfRenderer":{
          "description":{"runs":[{"text":"plain first line\nplain second line"}]}}}]}}}
        """.trimIndent(),
    )

    private class FakeApi(
        val watch: JsonObject,
        val mobile: () -> JsonObject,
        val web: () -> JsonObject,
    ) : YouTubeMusicSource.Api {
        val asked = mutableListOf<String>()

        override suspend fun next(videoId: String): JsonObject = watch.also { asked += "next:$videoId" }

        override suspend fun browseMobile(browseId: String, params: String?): JsonObject {
            asked += "mobile:$browseId:$params"
            return mobile()
        }

        override suspend fun browse(browseId: String, params: String?): JsonObject {
            asked += "web:$browseId"
            return web()
        }
    }

    private val track = LyricsTrack(mediaId = "dQw4w9WgXcQ", title = "Made Up", artist = "Nobody", videoId = "dQw4w9WgXcQ")

    @Test
    fun `asks the lyrics tab's page as the phone and keeps its timed lines`() = runTest {
        val api = FakeApi(watchPage("Lyrics", "MPLYt_abc"), { timedPage }, { error("the web page is not needed") })
        val lines = YouTubeMusicSource(api).find(track)!!
        assertEquals(listOf("a made-up opening line", "and another after it"), lines.map { it.text })
        assertEquals(1_000L, lines[0].timeMs)
        assertEquals(listOf("next:dQw4w9WgXcQ", "mobile:MPLYt_abc:cGFyYW1z"), api.asked)
    }

    @Test
    fun `falls back to the web page's plain words when the phone's page fails`() = runTest {
        val api = FakeApi(watchPage("Lyrics", "MPLYt_abc"), { throw IOException("refused") }, { plainPage })
        val lines = YouTubeMusicSource(api).find(track)!!
        assertEquals(listOf("plain first line", "plain second line"), lines.map { it.text })
        assertTrue(lines.all { it.timeMs == 0L })
    }

    @Test
    fun `finds the lyrics tab by position when its title is in another language`() = runTest {
        val api = FakeApi(watchPage("Letras", "MPLYt_xyz"), { timedPage }, { plainPage })
        assertEquals(2, YouTubeMusicSource(api).find(track)!!.size)
        assertEquals("mobile:MPLYt_xyz:cGFyYW1z", api.asked[1])
    }

    @Test
    fun `a watch page with no lyrics tab asks nothing more and is no lyrics`() = runTest {
        val noLyrics = page(
            """{"tabs":[{"tabRenderer":{"title":"Up next"}},{"tabRenderer":{"title":"Related","endpoint":{"browseEndpoint":{"browseId":"MPTRt_related"}}}}]}""",
        )
        val api = FakeApi(noLyrics, { error("not asked") }, { error("not asked") })
        assertNull(YouTubeMusicSource(api).find(track))
        assertEquals(listOf("next:dQw4w9WgXcQ"), api.asked)
    }

    @Test
    fun `a song with no video id is not asked about`() = runTest {
        val api = FakeApi(watchPage("Lyrics", "MPLYt_abc"), { timedPage }, { plainPage })
        assertNull(YouTubeMusicSource(api).find(track.copy(videoId = null)))
        assertTrue(api.asked.isEmpty())
    }
}
