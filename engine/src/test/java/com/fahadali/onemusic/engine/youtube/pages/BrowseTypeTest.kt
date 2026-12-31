package com.fahadali.onemusic.engine.youtube.pages

import com.fahadali.onemusic.engine.youtube.model.BrowseType
import org.junit.Assert.assertEquals
import org.junit.Test

class BrowseTypeTest {

    @Test
    fun albumPlaylistIdsWithAndWithoutThePagePrefixAreAlbums() {
        assertEquals(BrowseType.ALBUM, browseTypeOf("VLOLAK5uy_kX123456789"))
        assertEquals(BrowseType.ALBUM, browseTypeOf("OLAK5uy_kX123456789"))
    }

    @Test
    fun releaseIdsAreAlbums() {
        assertEquals(BrowseType.ALBUM, browseTypeOf("MPREb_987654321"))
    }

    @Test
    fun channelIdsAreArtists() {
        assertEquals(BrowseType.ARTIST, browseTypeOf("UC1234567890abcdef"))
    }

    @Test
    fun otherPlaylistIdsArePlaylists() {
        assertEquals(BrowseType.PLAYLIST, browseTypeOf("VLPL1234567890"))
        assertEquals(BrowseType.PLAYLIST, browseTypeOf("PL1234567890"))
        assertEquals(BrowseType.PLAYLIST, browseTypeOf("VLLM"))
    }

    @Test
    fun anUnknownPrefixKeepsTheFallback() {
        assertEquals(BrowseType.ALBUM, browseTypeOf("unknown_id", fallback = BrowseType.ALBUM))
        assertEquals(BrowseType.ARTIST, browseTypeOf("custom_source", fallback = BrowseType.ARTIST))
        assertEquals(BrowseType.OTHER, browseTypeOf("FEmusic_new_releases"))
    }
}
