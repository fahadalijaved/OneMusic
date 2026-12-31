package com.fahadali.onemusic.engine.youtube.innertube

import com.fahadali.onemusic.engine.youtube.Fixtures
import com.fahadali.onemusic.engine.youtube.model.ShelfLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the YouTube Music tab reads off a home page (synthetic_home.json): shelf titles, card targets, art and layouts. */
class HomeParseTest {

    private val response = Fixtures.json("synthetic_home.json")
    private val shelves = InnertubeParser.parseHome(response)

    @Test
    fun theMoodsOverTheFeedKeepTheirOwnRequest() {
        val chip = """{"chipCloudChipRenderer":{"text":{"runs":[{"text":"Relax"}]},"navigationEndpoint":{"browseEndpoint":{"browseId":"FEmusic_home","params":"p1"}}}}"""
        val nameless = """{"chipCloudChipRenderer":{"navigationEndpoint":{"browseEndpoint":{"browseId":"FEmusic_home","params":"p2"}}}}"""
        val page = """{"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"header":{"chipCloudRenderer":{"chips":[$chip,$nameless,$chip]}}}}}}]}}}"""
        val moods = InnertubeParser.parseHomeMoods(kotlinx.serialization.json.Json.parseToJsonElement(page) as kotlinx.serialization.json.JsonObject)
        assertEquals(listOf("Relax" to "p1"), moods.map { it.title to it.params })
        assertEquals("a page without them", emptyList<Any>(), InnertubeParser.parseHomeMoods(response))
    }

    @Test
    fun everyShelfIsReadInPageOrder() {
        assertEquals(
            listOf("Quick picks", "Mixed for you", "New albums & singles", "Recommended music videos", "Your favourite artists"),
            shelves.map { it.title },
        )
    }

    @Test
    fun trackRowsAreAQuickPicksListWithVideoIds() {
        val quick = shelves[0]
        assertEquals(ShelfLayout.LIST, quick.layout)
        assertEquals(5, quick.items.size)
        assertTrue(quick.items.all { it.videoId != null && it.browseId == null })
        assertEquals("Synthetic Artist One", quick.items[0].subtitle)
        assertNotNull(quick.items[0].thumbnailUrl)
    }

    @Test
    fun cardsCarryTheirBrowseTargetSubtitleAndStrapline() {
        val mixes = shelves[1]
        assertEquals(ShelfLayout.CARDS, mixes.layout)
        assertEquals("Synthetic Listener", mixes.subtitle)
        assertEquals("VLRDTMAKsynthetic0001", mixes.items[0].browseId)
        val releases = shelves[2]
        assertEquals("Album • Synthetic Artist One • 2024", releases.items[0].subtitle)
        assertEquals(listOf("MPREb_synthetic0001", "MPREb_synthetic0002", "MPREb_synthetic0001"), releases.items.map { it.browseId })
        // The largest offered size, sized again where it is drawn.
        assertTrue(releases.items[0].thumbnailUrl!!.contains("w226-h226"))
    }

    @Test
    fun aShelfKnowsTheFeedPageThatHoldsAllOfIt() {
        assertEquals("FEmusic_new_releases_albums", shelves[2].moreBrowseId)
        assertNull("no page behind it", shelves[1].moreBrowseId)
        fun shelf(id: String) = InnertubeParser.parseHomeContinuation(
            kotlinx.serialization.json.Json.parseToJsonElement(
                """{"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"Trending"}]},
                "moreContentButton":{"buttonRenderer":{"navigationEndpoint":{"browseEndpoint":{"browseId":"$id","params":"p1"}}}}}},
                "contents":[{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"One"}]},"navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb_1"}}}}]}}""",
            ),
        ).single()
        assertEquals("FEmusic_mixed_for_you" to "p1", shelf("FEmusic_mixed_for_you").let { it.moreBrowseId to it.moreParams })
        assertNull("the page of all moods is buttons", shelf("FEmusic_moods_and_genres").moreBrowseId)
        assertEquals("a playlist holds no shelf's cards", null to null, shelf("VLOLAK5uy_1").let { it.moreBrowseId to it.moreParams })
    }

    @Test
    fun widescreenCardsAreAVideoShelf() {
        val videos = shelves[3]
        assertEquals(ShelfLayout.VIDEO, videos.layout)
        assertTrue(videos.items.all { it.isVideo && it.videoId != null })
    }

    @Test
    fun artistCardsOpenChannels() {
        assertTrue(shelves[4].items.all { it.browseId!!.startsWith("UC000000") })
    }

    @Test
    fun theNextPageTokenIsRead() {
        assertEquals("synthetic-home-continuation-1", InnertubeParser.continuationToken(response))
        assertNull(InnertubeParser.continuationToken(Fixtures.json("synthetic_moods.json")))
    }
}
