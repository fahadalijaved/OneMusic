package com.fahadali.onemusic.engine.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class ListCodecTest {

    private fun roundTrip(items: List<String>) = assertEquals(items, ListCodec.decode(ListCodec.encode(items)))

    @Test
    fun plainItems() {
        assertEquals("tracks,albums,", ListCodec.encode(listOf("tracks", "albums")))
        roundTrip(listOf("tracks", "albums", "artists"))
    }

    @Test
    fun emptyListAndEmptyItemsAreDifferent() {
        assertEquals("", ListCodec.encode(emptyList()))
        assertEquals(",", ListCodec.encode(listOf("")))
        roundTrip(emptyList())
        roundTrip(listOf(""))
        roundTrip(listOf("", "", "a"))
    }

    @Test
    fun commasAndBackslashesInsideItems() {
        roundTrip(listOf("a,b", "c\\d", "\\", ",", "\\,"))
    }

    @Test
    fun aValueCutShortKeepsItsLastItem() {
        assertEquals(listOf("a", "b"), ListCodec.decode("a,b"))
        assertEquals(listOf("a", ""), ListCodec.decode("a,\\"))
    }
}
