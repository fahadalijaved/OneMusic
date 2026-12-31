package com.fahadali.onemusic.engine.youtube.pages

import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageTextTest {

    private val text = object : PageStrings {
        override val album = "album"
        override val playlist = "playlist"
        override val artist = "artist"
        override fun songCount(count: Int) = if (count == 1) "1 song" else "$count songs"
        override fun episodeCount(count: Int) = "$count episodes"
    }

    private fun card(id: String, subtitle: String) = ShelfItem("t$id", subtitle, null, null, id)

    @Test
    fun theSubtitleSplitsIntoCreditAndMeta() {
        val lines = headerLines("Album • Some Artist • 2023", BrowseType.ALBUM, 12, text)
        assertEquals("Some Artist", lines.credit)
        assertEquals("2023 · 12 songs", lines.meta)
    }

    @Test
    fun aBareCreditLeavesNothingToSay() {
        val lines = headerLines("Some Artist", BrowseType.PLAYLIST, 0, text)
        assertEquals("Some Artist", lines.credit)
        assertEquals("", lines.meta)
        assertEquals("", headerLines("", BrowseType.OTHER, 0, text).meta)
        assertEquals(text.episodeCount(448), headerLines("Club 520 Podcast", BrowseType.OTHER, 448, text, podcast = true).meta)
    }

    @Test
    fun theLatestReleaseIsTheNewestByYearAlbumsFirstOnTies() {
        val shelves = listOf(
            HomeShelf("Albums", listOf(card("MPREb_a", "Album • 2020"), card("MPREb_b", "Album • 2023"))),
            HomeShelf("Singles", listOf(card("MPREb_c", "Single • 2023"), card("VLPL1", "Playlist • 2025"))),
        )
        assertEquals("MPREb_b", shelves.topRelease()?.browseId)
        assertEquals(2023, card("MPREb_b", "Album • 2023").releaseYear())
        assertEquals(ReleaseKind.SINGLE, card("x", "Single • 2023").releaseKind())
        assertEquals(ReleaseKind.EP, card("x", "EP • 2023").releaseKind())
        assertEquals(ReleaseKind.ALBUM, card("x", "Deep • 2023").releaseKind())
    }

    @Test
    fun creditsWithSeveralNamesAreTold() {
        assertTrue("A, B".looksLikeCredit())
        assertTrue("A feat. B".looksLikeCredit())
        assertTrue("A & B".looksLikeCredit())
        assertFalse("Andromeda".looksLikeCredit())
    }
}
