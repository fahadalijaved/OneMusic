package com.fahadali.onemusic.engine.youtube.innertube

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Telling a playlist the account made from one it only saved: only the playlist's own page says, and a mistake either way is
 * silent (a Delete YouTube refuses, or a Rename gone from the account's own playlist). Each reading is pinned to a response shaped
 * like the one it was written for (hand-built, nothing recorded).
 */
class PlaylistOwnershipTest {

    private fun owned(json: String): Boolean? = InnertubeParser.parsePlaylistOwned(Json.parseToJsonElement(json))

    @Test
    fun anEditableHeaderMeansOwn() {
        val json = """
        {"header":{"musicEditablePlaylistDetailHeaderRenderer":{
          "header":{"musicResponsiveHeaderRenderer":{"buttons":[
            {"toggleButtonRenderer":{"defaultIcon":{"iconType":"BOOKMARK_BORDER"},"toggledIcon":{"iconType":"BOOKMARK"}}}
          ]}}
        }}}
        """
        assertEquals(true, owned(json))
    }

    @Test
    fun deleteInTheHeaderMenuMeansOwn() {
        val json = """
        {"header":{"musicResponsiveHeaderRenderer":{
          "buttons":[{"menuRenderer":{"items":[{"menuNavigationItemRenderer":{"icon":{"iconType":"DELETE"}}}]}}]
        }}}
        """
        assertEquals(true, owned(json))
    }

    @Test
    fun aHeaderWithNoSaveBookmarkMeansOwn() {
        val json = """
        {"header":{"musicResponsiveHeaderRenderer":{
          "buttons":[
            {"musicPlayButtonRenderer":{}},
            {"menuRenderer":{"items":[{"menuNavigationItemRenderer":{"icon":{"iconType":"SHARE"}}}]}}
          ]
        }}}
        """
        assertEquals(true, owned(json))
    }

    @Test
    fun aSaveBookmarkMeansSavedNotOwn() {
        val json = """
        {"header":{"musicResponsiveHeaderRenderer":{
          "buttons":[
            {"musicPlayButtonRenderer":{}},
            {"toggleButtonRenderer":{"isToggled":"true","defaultIcon":{"iconType":"BOOKMARK_BORDER"},"toggledIcon":{"iconType":"BOOKMARK"}}}
          ]
        }}}
        """
        assertEquals(false, owned(json))
    }

    @Test
    fun aRowsOwnDeleteDoesNotMakeThePlaylistOwn() {
        val json = """
        {"header":{"musicResponsiveHeaderRenderer":{
          "buttons":[{"toggleButtonRenderer":{"defaultIcon":{"iconType":"BOOKMARK_BORDER"}}}]
        }},
         "contents":[{"musicResponsiveListItemRenderer":{"menu":{"menuRenderer":{"items":[
           {"menuNavigationItemRenderer":{"icon":{"iconType":"DELETE"}}}
         ]}}}}]}
        """
        assertEquals(false, owned(json))
    }

    @Test
    fun aHeaderlessResponseSaysNothing() {
        val json = """{"continuationContents":{"musicPlaylistShelfContinuation":{"contents":[{"musicResponsiveListItemRenderer":{}}]}}}"""
        assertNull(owned(json))
    }
}
