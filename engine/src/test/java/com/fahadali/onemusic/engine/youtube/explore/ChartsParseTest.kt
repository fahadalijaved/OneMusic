package com.fahadali.onemusic.engine.youtube.explore

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.Fixtures
import com.fahadali.onemusic.engine.youtube.innertube.InnertubeParser
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** The charts page (synthetic_charts.json; the country menu's shape is [verify]). */
class ChartsParseTest {

    private val response = Fixtures.json("synthetic_charts.json")

    @Test
    fun shelvesAreReadAsHomeShelves() {
        val page = chartsPageOf(response, "US")
        // The charts themselves are playlists here, which Home would leave out of a shelf billed as videos.
        assertEquals(listOf("Video charts", "Top artists", "Trending"), page.shelves.map { it.title })
        assertTrue(page.shelves[0].items.all { it.browseId!!.startsWith("VL") })
        assertTrue(page.shelves[1].items.all { it.browseId!!.startsWith("UC000000") })
        assertEquals(3, page.shelves[2].items.size)
        assertEquals(listOf("Top artists", "Trending"), InnertubeParser.parseHome(response).map { it.title })
    }

    private fun list(title: String, id: String) = ShelfItem(title, "Chart • YouTube Charts", null, null, "VL$id")

    private val page = ChartsPage(
        shelves = listOf(
            HomeShelf("Video charts", listOf(list("Trending 20 Global", "t"), list("Daily Top Music Videos - Global", "d"), list("Top 100 Music Videos Global", "w"))),
            HomeShelf("Genres", listOf(list("Top 50 Jazz", "j"))),
            HomeShelf("Top artists", listOf(ShelfItem("Ada Mire", "", null, null, "UC1"))),
        ),
        countries = listOf(InnertubeParser.ChartCountry("ZZ", "Global")),
        country = "ZZ",
    )

    private fun song(id: String) = Song(videoId = id, title = "Song $id", artist = "Ada Mire", thumbnailUrl = null, isVideo = true)

    @Test
    fun theChartsAreTheirSongsTheMainOneFirst() = runBlocking {
        val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        val read = page.withSongs { id -> asked += id; if (id == "VLd") emptyList() else listOf(song("$id-1"), song("$id-2")) }
        assertEquals(setOf("VLt", "VLd", "VLw"), asked.toSet())
        assertEquals("one that can't be had stays out", listOf("Top 100", "Trending 20", "Genres", "Top artists"), read.shelves.map { it.title })
        assertEquals(listOf("VLw-1", "VLw-2"), read.shelves[0].items.map { it.videoId })
        assertEquals("Ada Mire", read.shelves[0].items[0].subtitle)
        assertTrue(read.shelves[0].items.all { it.isVideo && it.browseId == null })
    }

    @Test
    fun aPageWithoutChartPlaylistsStaysAsItCame() = runBlocking {
        assertEquals("nothing could be had", page, page.withSongs { emptyList() })
        val artists = page.copy(shelves = page.shelves.takeLast(1))
        assertEquals(artists, artists.withSongs { error("nothing to ask for") })
        val many = page.copy(shelves = listOf(HomeShelf("Genres", (1..8).map { list("Top 50 $it", "g$it") })))
        assertEquals("genres are no charts", many, many.withSongs { error("not these") })
        val rows = page.copy(shelves = page.shelves + HomeShelf("Top songs", listOf(ShelfItem("Low Tide", "Ada Mire", null, "v1", null))))
        assertEquals("Top songs", rows.withSongs { listOf(song(it)) }.shelves.first().title)
    }

    @Test
    fun theCountryMenuIsRead() {
        val menu = InnertubeParser.parseChartsCountries(response)
        assertEquals(listOf("ZZ", "US", "GB", "IN"), menu.options.map { it.code })
        assertEquals("United Kingdom", menu.options[2].name)
        assertEquals("US", menu.selected)
        assertEquals("US", chartsPageOf(response, "ZZ").country)
    }

    @Test
    fun aPageWithoutAMenuKeepsTheCountryAsked() {
        val home = Fixtures.json("synthetic_home.json")
        assertEquals(emptyList<InnertubeParser.ChartCountry>(), InnertubeParser.parseChartsCountries(home).options)
        assertEquals("GB", chartsPageOf(home, "gb").country)
    }

    @Test
    fun anUnknownCountryFallsBackToGlobal() {
        assertEquals("ZZ", ChartCountries.orDefault("XX"))
        assertEquals("ZZ", ChartCountries.orDefault(null))
        assertEquals("IN", ChartCountries.orDefault("in"))
        assertEquals("ZZ", ChartCountries.ALL.first())
        assertEquals(ChartCountries.ALL.size, ChartCountries.ALL.toSet().size)
        assertEquals("Global", ChartCountries.nameOf("ZZ", Locale.ENGLISH, "Global"))
        assertEquals("India", ChartCountries.nameOf("IN", Locale.ENGLISH, "Global"))
    }
}
