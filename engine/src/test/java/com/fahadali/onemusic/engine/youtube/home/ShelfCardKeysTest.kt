package com.fahadali.onemusic.engine.youtube.home

import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import org.junit.Assert.assertEquals
import org.junit.Test

/** A card list keyed by these needs every key once, however the cards repeat. */
class ShelfCardKeysTest {

    private fun item(title: String, browseId: String? = null, videoId: String? = null) =
        ShelfItem(title = title, subtitle = "", thumbnailUrl = null, videoId = videoId, browseId = browseId)

    @Test
    fun cardsAreKeyedByBrowseIdThenVideoIdThenTitle() {
        assertEquals(
            listOf("card:VL1", "card:abc", "card:Folder"),
            shelfCardKeys(listOf(item("Mix", browseId = "VL1"), item("Song", videoId = "abc"), item("Folder"))),
        )
    }

    @Test
    fun aRepeatedCardStillGetsAKeyOfItsOwn() {
        val keys = shelfCardKeys(listOf(item("Mix", browseId = "VL1"), item("Mix", browseId = "VL1"), item("Hits"), item("Hits")))
        assertEquals(listOf("card:VL1", "card:VL1#2", "card:Hits", "card:Hits#2"), keys)
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun theKeysArePrefixed() {
        assertEquals(listOf("card:leading", "card:trailing"), shelfCardKeys(listOf(item("leading"), item("trailing"))))
    }
}
