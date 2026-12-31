package com.fahadali.onemusic.engine.youtube.innertube

import com.fahadali.onemusic.engine.youtube.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the library pull reads off a saved-playlists feed (synthetic_library.json). */
class LibraryParseTest {

    private val response = Fixtures.json("synthetic_library.json")

    @Test
    fun cardsWithATargetAreReadAndTheCreateTileIsNot() {
        val page = InnertubeParser.parseLibraryItemPage(response)
        assertEquals(listOf("VLLM", "VLPLsynthetic0001", "VLPLsynthetic0002", "VLSE"), page.items.map { it.browseId })
        assertEquals("Synthetic Curator • 3 songs", page.items[1].subtitle)
        assertEquals("synthetic-library-continuation-1", page.continuation)
    }

    @Test
    fun thePickerOffersOnlyPlaylistsThatTakeAnEdit() {
        val playlists = InnertubeParser.parseUserPlaylists(response)
        assertEquals(listOf("PLsynthetic0001", "PLsynthetic0002"), playlists.map { it.playlistId })
        assertEquals("VLPLsynthetic0002", playlists[1].browseId)
    }
}
