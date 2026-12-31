package com.fahadali.onemusic.widget

import com.fahadali.onemusic.engine.library.Favourite
import com.fahadali.onemusic.engine.library.Pin
import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.engine.library.PlaylistEntry
import com.fahadali.onemusic.engine.library.StoredSong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the playlist widget shows, and how many at which size. */
class PlaylistWidgetTest {

    @Test
    fun everySizeIsFilledAndNothingRunsOver() {
        // A foldable's cover screen, a phone with four columns (also stopped in between), a large inner screen.
        for ((w, h) in listOf(108 to 133, 344 to 133, 344 to 300, 344 to 552, 166 to 176, 302 to 123, 237 to 123, 302 to 191, 302 to 258, 180 to 400, 545 to 210)) {
            val g = PlaylistGrid.of(w, h)
            val name = if (g.named) PlaylistGrid.NAME else 0f
            assertTrue("$w x $h: $g wide", 2 * g.side + g.columns * g.cover + (g.columns - 1) * g.gap <= w + 0.5f)
            assertTrue("$w x $h: $g high", 2 * g.side + g.rows * (g.cover + name) + (g.rows - 1) * g.gap <= h + 0.5f)
            assertTrue("$w x $h: $g something to choose from", g.count >= 3)
            assertTrue("$w x $h: $g big enough for a finger", g.cover >= 32f)
        }
        assertEquals("2x2 on the fold's cover screen", 4, PlaylistGrid.of(108, 133).count)
        assertTrue("4x2 says their names", PlaylistGrid.of(344, 133).named)
    }

    @Test
    fun aFewPlaylistsFillItAsWell() {
        for ((w, h) in listOf(108 to 133, 344 to 133, 344 to 300, 302 to 191, 545 to 210)) for (there in 1..6) {
            val g = PlaylistGrid.of(w, h, there)
            assertTrue("$w x $h, $there: no empty column in $g", g.columns <= there)
            assertTrue("$w x $h, $there: no empty row in $g", (g.rows - 1) * g.columns < there)
        }
        assertEquals("three beside each other on a 4x2", 3 to 1, PlaylistGrid.of(344, 133, 3).let { it.columns to it.rows })
        assertTrue("three on a 4x4 are larger than twelve", PlaylistGrid.of(344, 300, 3).cover > PlaylistGrid.of(344, 300, 12).cover)
    }

    private fun list(id: String, title: String, modified: Long, songs: Int) =
        Playlist(id, title, 0, modified, List(songs) { PlaylistEntry("$id$it", 0, StoredSong(id = "s$it", title = "Song $it")) })

    @Test
    fun pinsComeFirstThenFavouritesThenTheListenersOwn() {
        val pins = listOf(Pin("VLx", "Road trip", online = true), Pin("b", "Mine too"))
        val own = listOf(list("a", "Old", 1, 3), list("b", "Mine too", 5, 3), list("c", "New", 9, 1), list("d", "Empty", 10, 0))
        val tiles = PlaylistTile.of(pins, emptyList<Favourite>(), own, "Favourites")
        assertEquals(listOf("Road trip", "Mine too", "New", "Old"), tiles.map { it.title })
        assertTrue(tiles.first().online)
        assertEquals("nothing at all", emptyList<PlaylistTile>(), PlaylistTile.of(emptyList(), emptyList(), emptyList(), "Favourites"))
    }
}
