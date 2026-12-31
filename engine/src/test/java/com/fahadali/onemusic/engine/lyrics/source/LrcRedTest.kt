package com.fahadali.onemusic.engine.lyrics.source

import com.fahadali.onemusic.engine.lyrics.parse.Ttml
import com.fahadali.onemusic.engine.lyrics.parse.lyricsJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** lrc.red, against responses in the shape its host serves (search hits, a TTML paragraph), with made-up songs and codes. */
class LrcRedTest {

    private val lighthouseSearch = """
        {"hits":[
        {"isrc":"ZZOM71100986","title":"Lighthouse Waltz (Chorus Section / 2011 A Cappella Mix)",
         "artist":"The Made Up Band","album":"Collected Boxes, Vol. 1","year":1975,
         "duration":64.969,"cover":"https://lrc.red/s/ZZOM71100986.webp"},
        {"isrc":"ZZOM71029604","title":"Lighthouse Waltz (Remastered 2011)","artist":"The Made Up Band",
         "album":"A Night at Sea","year":1975,"duration":356.52,
         "cover":"https://lrc.red/s/ZZOM71029604.webp"},
        {"isrc":"ZZOM00100046","title":"Lighthouse Waltz (Live)","artist":"The Made Up Band","album":"Live Somewhere",
         "year":1979,"duration":352.04,"cover":"https://lrc.red/s/ZZOM00100046.webp","color":"#d3714d"}
        ],"next":"p24"}
    """.trimIndent()

    private val paperBoatsSearch = """
        {"hits":[
        {"isrc":"ZZOM81303031","title":"Paper Boats (From \"A Made Up Film\")","artist":"Anna Example",
         "album":"A Made Up Film","year":2013,"duration":261.974},
        {"isrc":"ZZOM81303860","title":"Paper Boats (Remix)","artist":"Anna Example","duration":237.338},
        {"isrc":"ZZOM82422340","title":"Paper Boats","artist":"Someone Unrelated","duration":163.699}
        ],"next":null}
    """.trimIndent()

    private fun hits(json: String) = lyricsJson.decodeFromString<LrcRedSource.Response>(json).hits!!

    @Test
    fun `reads a search page`() {
        val response = lyricsJson.decodeFromString<LrcRedSource.Response>(lighthouseSearch)
        assertEquals(3, response.hits!!.size)
        assertEquals("p24", response.next)
        assertEquals(356.52, response.hits!![1].duration!!, 0.0)
    }

    @Test
    fun `skips the a cappella mix the search ranks first`() {
        val hit = LrcRedSource.best(hits(lighthouseSearch), "Lighthouse Waltz", "The Made Up Band", 355_000)
        assertEquals("ZZOM71029604", hit?.isrc)
    }

    @Test
    fun `a live cut close in length is still not the studio recording`() {
        val live = LrcRedSource.best(hits(lighthouseSearch), "Lighthouse Waltz (Live)", "The Made Up Band", 352_000)
        assertEquals("ZZOM00100046", live?.isrc)
        assertNull(LrcRedSource.best(hits(lighthouseSearch), "Lighthouse Waltz", "The Made Up Band", 352_000))
    }

    @Test
    fun `a soundtrack credit in brackets and a shared artist are enough`() {
        val hit = LrcRedSource.best(hits(paperBoatsSearch), "Paper Boats", "Ben Sample, Anna Example", 262_000)
        assertEquals("ZZOM81303031", hit?.isrc)
    }

    @Test
    fun `the same title by somebody else is not a match`() {
        assertNull(LrcRedSource.best(hits(paperBoatsSearch), "Paper Boats", "Someone Unrelated Fan", 163_000))
        assertNull(LrcRedSource.best(hits(paperBoatsSearch), "Paper Boats", "Anna Example", 200_000))
    }

    @Test
    fun `only a well formed isrc becomes a path`() {
        val source = LrcRedSource()
        assertEquals("https://lrc.red/s/ZZOM71029604.ttml", source.documentUrl(" zzom71029604 "))
        assertNull(source.documentUrl("../search.json?q=x"))
        assertNull(source.documentUrl(""))
    }

    private val document = """
        <tt xmlns="http://www.w3.org/ns/ttml" xmlns:lrc="http://lrc.red/lyric-ttml-internal"
         xmlns:ttm="http://www.w3.org/ns/ttml#metadata" lrc:timing="Word" xml:lang="en"><head><metadata>
        <ttm:agent type="person" xml:id="v1"><ttm:name type="full">Vocal 1</ttm:name></ttm:agent>
        <sourceMetadata xmlns="http://lrc.red/lyric-ttml-internal"><translations/>
        <audio lyricOffset="1.115" role="spatial"/></sourceMetadata></metadata></head><body dur="3:20.046">
        <div begin="2:19.610" end="2:23.809" lrc:songPart="Verse"><p begin="2:19.610" end="2:23.809" lrc:key="L27" ttm:agent="v1"><span begin="2:19.610" end="2:19.899">I'm</span> <span begin="2:19.899" end="2:20.059">just</span> <span begin="2:20.059" end="2:20.353">rowing</span> <span begin="2:20.353" end="2:20.726">out</span> <span begin="2:20.726" end="2:20.906">to</span> <span begin="2:20.906" end="2:21.228">see</span> <span begin="2:21.228" end="2:21.445">the</span> <span begin="2:21.445" end="2:22.261">light</span> <span ttm:role="x-bg"><span begin="2:21.720" end="2:22.154">(Out</span> <span begin="2:22.154" end="2:22.295">to</span> <span begin="2:22.295" end="2:22.706">see</span> <span begin="2:22.706" end="2:22.889">the</span> <span begin="2:22.889" end="2:23.809">light)</span></span></p></div>
        </body></tt>
    """.trimIndent()

    @Test
    fun `its ttml reads as word timed with the echo kept apart`() {
        val line = Ttml.parse(document).single { !it.isGap }
        assertEquals("I'm just rowing out to see the light", line.text)
        assertTrue(line.isWordSynced)
        assertEquals(139_610L, line.timeMs)
        assertNotNull(line.background)
        assertEquals("(Out to see the light)", line.background!!.text)
    }
}
