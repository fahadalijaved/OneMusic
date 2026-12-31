package com.fahadali.onemusic.engine.youtube.innertube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The player's Related tab: its page's id in the watch page, and that page's shelves (it has no tabs of its own, unlike Home). */
class RelatedParseTest {

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    private fun tab(page: String) = """{"tabRenderer":{"title":"T","endpoint":{"browseEndpoint":{"browseId":"$page"}}}}"""

    private fun watch(vararg pages: String) = json(
        """{"contents":{"watchNextTabbedResultsRenderer":{"tabs":[{"tabRenderer":{"title":"Up next","content":{}}},${pages.joinToString(",", transform = ::tab)}]}}}""",
    )

    @Test
    fun theRelatedPageIsFoundByItsKindNotItsTitle() {
        assertEquals("MPTRt_abc", InnertubeParser.parseRelatedPageId(watch("MPLYt_abc", "MPTRt_abc")))
        assertNull("no such tab for this song", InnertubeParser.parseRelatedPageId(watch("MPLYt_abc")))
    }

    @Test
    fun itsShelvesAreReadThoughThePageHasNoTabs() {
        val page = json(
            """{"contents":{"sectionListRenderer":{"contents":[
            {"musicCarouselShelfRenderer":{
              "header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"Recommended playlists"}]}}},
              "contents":[{"musicTwoRowItemRenderer":{
                "title":{"runs":[{"text":"Harbour evenings","navigationEndpoint":{"browseEndpoint":{"browseId":"VLPLone"}}}]},
                "subtitle":{"runs":[{"text":"Playlist"}]},
                "navigationEndpoint":{"browseEndpoint":{"browseId":"VLPLone","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_PLAYLIST"}}}}
              }}]}},
            {"musicDescriptionShelfRenderer":{"header":{"runs":[{"text":"About the artist"}]},"description":{"runs":[{"text":"Words."}]}}}
            ]}}}""",
        )
        val shelf = InnertubeParser.parseHomeContinuation(page).single()
        assertEquals("Recommended playlists", shelf.title)
        assertEquals(listOf("VLPLone"), shelf.items.map { it.browseId })
    }
}
