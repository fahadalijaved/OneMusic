package com.fahadali.onemusic.engine.youtube.library

import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class LibraryShelfOrderingTest {

    private fun item(id: String, title: String) = ShelfItem(title = title, subtitle = "Playlist", thumbnailUrl = null, videoId = null, browseId = id)

    @Test
    fun pinnedPlaylistsLeadTheShelf() {
        val p1 = item("VL1", "Chill Beats")
        val p2 = item("VL2", "Workout Mix")
        val p3 = item("VL3", "Study Session")
        val ordered = LibraryShelves.order(listOf(HomeShelf("Playlists", listOf(p1, p2, p3))), listOf("VL3"))
        assertEquals(listOf(p3, p1, p2), ordered.single().items)
    }

    @Test
    fun pinsKeepTheirOwnOrderAndUnknownOnesAreIgnored() {
        val p1 = item("VL1", "A")
        val p2 = item("VL2", "B")
        val p3 = item("VL3", "C")
        val ordered = LibraryShelves.order(listOf(HomeShelf("Playlists", listOf(p1, p2, p3))), listOf("VL3", "gone", "VL2"))
        assertEquals(listOf(p3, p2, p1), ordered.single().items)
    }

    @Test
    fun nothingPinnedLeavesTheOrderAsItWas() {
        val shelves = listOf(HomeShelf("Playlists", listOf(item("VL1", "Rock"), item("VL2", "Jazz"))))
        assertSame(shelves, LibraryShelves.order(shelves, emptyList()))
        assertSame(shelves[0], LibraryShelves.order(shelves, listOf("elsewhere"))[0])
    }
}
