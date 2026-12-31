package com.fahadali.onemusic.engine.youtube.innertube

import com.fahadali.onemusic.engine.youtube.model.ShelfLayout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** Shapes trimmed from YouTube Music's own responses for a podcast show (`MPSPP…`). */
class PodcastTest {

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private fun episode(videoId: String, title: String, runtime: String, extra: String = "") = """
        {
          "musicMultiRowListItemRenderer": {
            "thumbnail": { "musicThumbnailRenderer": { "thumbnail": { "thumbnails": [
              { "url": "https://i.ytimg.com/vi/$videoId/hq720.jpg", "width": 853, "height": 479 }
            ] } } },
            "onTap": { "watchEndpoint": {
              "videoId": "$videoId",
              "watchEndpointMusicSupportedConfigs": {
                "watchEndpointMusicConfig": { "musicVideoType": "MUSIC_VIDEO_TYPE_PODCAST_EPISODE" }
              }
            } },
            "subtitle": { "runs": [ { "text": "128K views" }, { "text": " • " }, { "text": "2d ago" } ] },
            "playbackProgress": { "musicPlaybackProgressRenderer": {
              "durationText": { "runs": [ { "text": " • " }, { "text": "$runtime" } ] }
            } },
            "title": { "runs": [ { "text": "$title" } ] }$extra
          }
        }"""

    private fun feed(section: String) = json(
        """{ "contents": { "singleColumnBrowseResultsRenderer": { "tabs": [ { "tabRenderer": { "content": { "sectionListRenderer": {
          "contents": [ $section ] } } } } ] } } }""",
    )

    /** The US charts' "Weekly top podcast shows": rows with nothing to play, each of them a show's page. */
    @Test
    fun theChartOfShowsOpensThem() {
        val row = """{ "musicResponsiveListItemRenderer": {
          "flexColumns": [
            { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Tide Tables" } ] } } },
            { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Ada Mire" } ] } } }
          ],
          "navigationEndpoint": { "browseEndpoint": { "browseId": "MPSPPLtides", "browseEndpointContextSupportedConfigs": {
            "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE" } } } }
        } }"""
        val shelf = InnertubeParser.parseHome(
            feed("""{ "musicCarouselShelfRenderer": { "header": { "musicCarouselShelfBasicHeaderRenderer": {
              "title": { "runs": [ { "text": "Weekly top podcast shows" } ] } } }, "contents": [ $row ] } }"""),
            videoLists = true,
        ).single()
        assertEquals("Weekly top podcast shows", shelf.title)
        assertEquals(listOf("Tide Tables", "Ada Mire", "MPSPPLtides", null), shelf.items.single().let { listOf(it.title, it.subtitle, it.browseId, it.videoId) })
    }

    /** A mood's page starts with a grid of a few cards; a grid of other things is none. */
    @Test
    fun aGridOfCardsIsAShelf() {
        val card = """{ "musicTwoRowItemRenderer": { "title": { "runs": [ { "text": "Fall Hits" } ] }, "subtitle": { "runs": [ { "text": "Ada Mire" } ] },
          "navigationEndpoint": { "browseEndpoint": { "browseId": "VLPLfall", "browseEndpointContextSupportedConfigs": {
            "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_PLAYLIST" } } } } } }"""
        fun grid(item: String) = feed("""{ "gridRenderer": { "header": { "gridHeaderRenderer": { "title": { "runs": [ { "text": "Spotlight" } ] } } }, "items": [ $item ] } }""")
        val shelf = InnertubeParser.parseHome(grid(card)).single()
        assertEquals("Spotlight" to listOf("VLPLfall"), shelf.title to shelf.items.map { it.browseId })
        assertEquals(emptyList(), InnertubeParser.parseHome(grid("""{ "musicNavigationButtonRenderer": {} }""")))
    }

    private val showPage = json(
        """
        {
          "contents": { "twoColumnBrowseResultsRenderer": {
            "tabs": [ { "tabRenderer": { "content": { "sectionListRenderer": { "contents": [
              { "musicResponsiveHeaderRenderer": {
                "title": { "runs": [ { "text": "Huberman Lab" } ] },
                "subtitle": {},
                "straplineTextOne": { "runs": [ { "text": "Andrew Huberman" } ] }
              } }
            ] } } } } ],
            "secondaryContents": { "sectionListRenderer": { "contents": [
              { "musicShelfRenderer": {
                "contents": [
                  ${episode("NlVu0P1RdHs", "Ross Edgley", "2 hr 43 min")},
                  ${episode("eYSOabR3YP0", "Essentials: Supplementation", "34 min")}
                ],
                "continuations": [ { "nextContinuationData": { "continuation": "PAGE2" } } ]
              } }
            ] } }
          } }
        }
        """,
    )

    @Test
    fun showPage_listsItsEpisodesAsPlayableTracks() {
        val show = InnertubeParser.podcastShow(showPage)
        assertEquals("Huberman Lab", show)

        val songs = InnertubeParser.collectSongsDeep(showPage, show)
        assertEquals(listOf("NlVu0P1RdHs", "eYSOabR3YP0"), songs.map { it.videoId })
        assertEquals(listOf("Huberman Lab", "Huberman Lab"), songs.map { it.artist })
        assertEquals(listOf("2:43:00", "34:00"), songs.map { it.durationText })
        // Widescreen art, but an episode is listened to.
        assertFalse(songs.any { it.isVideo })
        assertEquals("PAGE2", InnertubeParser.continuationToken(showPage))
    }

    @Test
    fun continuation_hasNoHeaderSoTheShowIsCarriedIn() {
        val page = json(
            """
            { "continuationContents": { "musicShelfContinuation": { "contents": [
              ${episode("P-h5WSQG1Sw", "Emotions", "2 hr 9 min")}
            ] } } }
            """,
        )
        assertNull(InnertubeParser.podcastShow(page))
        assertNull(InnertubeParser.parsePlaylistShelf(page))
        val song = InnertubeParser.collectSongsDeep(page, "Huberman Lab").single()
        assertEquals("Huberman Lab", song.artist)
        assertEquals("2:09:00", song.durationText)
    }

    @Test
    fun episodeAwayFromItsShow_namesTheShowItself() {
        val shelf = json(
            """{ "contents": [ ${episode(
                "TPXdcOJRmRc", "World News Tonight", "20 min",
                """, "secondTitle": { "runs": [ { "text": "ABC World News Tonight" } ] }""",
            )} ] }""",
        )
        assertEquals("ABC World News Tonight", InnertubeParser.collectSongsDeep(shelf, "Ignored").single().artist)
    }

    @Test
    fun searchEpisode_isCreditedToItsShowAndKeptOnTheAllTab() {
        val response = json(
            """
            { "contents": [ { "musicResponsiveListItemRenderer": {
              "thumbnail": { "musicThumbnailRenderer": { "thumbnail": { "thumbnails": [
                { "url": "https://i.ytimg.com/vi/Y566_T-YlNQ/hqdefault.jpg", "width": 400, "height": 225 }
              ] } } },
              "overlay": { "musicItemThumbnailOverlayRenderer": { "content": { "musicPlayButtonRenderer": {
                "playNavigationEndpoint": { "watchEndpoint": {
                  "videoId": "Y566_T-YlNQ",
                  "watchEndpointMusicSupportedConfigs": {
                    "watchEndpointMusicConfig": { "musicVideoType": "MUSIC_VIDEO_TYPE_PODCAST_EPISODE" }
                  }
                } }
              } } } },
              "flexColumns": [
                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Become Mentally Dangerous" } ] } } },
                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [
                  { "text": "Episode" }, { "text": " • " }, { "text": "Sep 1" }, { "text": " • " },
                  { "text": "Figuring Out With Raj Shamani", "navigationEndpoint": { "browseEndpoint": {
                    "browseId": "MPSPPLE0Jo6NF_JYO5-phess8GKafKMtPv3tfZ",
                    "browseEndpointContextSupportedConfigs": { "browseEndpointContextMusicConfig": {
                      "pageType": "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE"
                    } }
                  } } }
                ] } } }
              ]
            } } ] }
            """,
        )
        val song = InnertubeParser.parseSearchSongs(response).single()
        assertEquals("Y566_T-YlNQ", song.videoId)
        assertEquals("Figuring Out With Raj Shamani", song.artist)
        assertFalse(song.isVideo)
    }

    /** The home page's "Podcasts" mood: shelves of nothing but episodes. */
    @Test
    fun aHomeShelfOfEpisodes_isAListOfPlayableRows() {
        val home = json(
            """
            { "contents": { "singleColumnBrowseResultsRenderer": { "tabs": [ { "tabRenderer": { "content": { "sectionListRenderer": { "contents": [
              { "musicCarouselShelfRenderer": {
                "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [ { "text": "History" } ] } } },
                "contents": [
                  ${episode("5bXENnAM2go", "The Fall of Rome", "2 hr 33 min", """, "secondTitle": { "runs": [ { "text": "Old Empires" } ] }""")},
                  ${episode("wGC-i6zZx18", "Lost Libraries", "1 hr 3 min", """, "secondTitle": { "runs": [ { "text": "The Archive" } ] }""")}
                ]
              } }
            ] } } } } ] } } }
            """,
        )
        val shelf = InnertubeParser.parseHome(home).single()
        assertEquals("History", shelf.title)
        assertEquals(ShelfLayout.LIST, shelf.layout)
        assertEquals(listOf("5bXENnAM2go" to "Old Empires", "wGC-i6zZx18" to "The Archive"), shelf.items.map { it.videoId to it.subtitle })
        assertFalse(shelf.items.any { it.isVideo })
    }
}
