package com.fahadali.onemusic.widget

import com.fahadali.onemusic.widget.PlaylistWidgets.Plan
import com.fahadali.onemusic.widget.PlaylistWidgets.Scene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What goes where on the playlist widget: every list can be reached, and the list that plays is known. */
class PlaylistWidgetPlanTest {

    private val song = NowPlaying(mediaId = "s", title = "Faasle", artist = "Kaavish", playing = true)
    private fun lists(n: Int) = List(n) { PlaylistTile("k$it", "List $it") }
    private fun size(w: Int, h: Int) = MusicWidgets.Size(w, h)

    private val sizes = listOf(108 to 133, 166 to 176, 237 to 123, 344 to 133, 302 to 123, 302 to 191, 344 to 300, 545 to 210)

    @Test
    fun `More goes through every list and back to the first`() {
        for ((w, h) in sizes) for (n in listOf(5, 9, 12, 23)) {
            val all = lists(n)
            val first = Plan.of(size(w, h), all, Scene())
            if (!first.more) {
                assertEquals("$w x $h: all $n show", all, first.tiles)
                continue
            }
            val seen = LinkedHashSet<PlaylistTile>()
            var page = 0
            while (true) {
                val plan = Plan.of(size(w, h), all, Scene(page = page++))
                assertEquals("$w x $h, page $page: every place is filled, the last with More", plan.grid.count - 1, plan.tiles.size)
                seen += plan.tiles
                if (plan.last) break
            }
            assertEquals("$w x $h: each of $n is reached", all, seen.toList())
            assertEquals("round again", first.tiles, Plan.of(size(w, h), all, Scene(page = page)).tiles)
        }
    }

    @Test
    fun `no list is left out without a word`() {
        for ((w, h) in sizes) for (n in 1..12) {
            val plan = Plan.of(size(w, h), lists(n), Scene())
            assertTrue("$w x $h with $n: ${plan.tiles.size} of ${plan.grid}", plan.more || plan.tiles.size == n)
        }
    }

    @Test
    fun `nothing moves when a song comes or goes`() {
        for ((w, h) in sizes) for (n in listOf(3, 7, 12)) {
            val idle = Plan.of(size(w, h), lists(n), Scene())
            val playing = Plan.of(size(w, h), lists(n), Scene(song))
            assertEquals(idle.grid, playing.grid)
            assertEquals(idle.tiles, playing.tiles)
            assertEquals(idle.bar, playing.bar)
        }
        assertFalse("a 4x2 keeps its covers", Plan.of(size(344, 133), lists(6), Scene(song)).bar)
        assertTrue(Plan.of(size(302, 191), lists(6), Scene(song)).bar)
        assertFalse("nothing to play yet", Plan.of(size(344, 300), emptyList(), Scene()).bar)
    }

    @Test
    fun `a wide widget names its lists, which is how they are opened`() {
        for ((w, h) in sizes.filter { it.first >= 280 }) for (n in listOf(3, 4, 7, 12)) {
            val grid = Plan.of(size(w, h), lists(n), Scene(song)).grid
            assertTrue("$w x $h with $n: $grid", grid.named)
        }
    }

    @Test
    fun `the list that plays is told by its key, Favourites by its name`() {
        val mine = PlaylistTile("p1", "Mine")
        val hearts = PlaylistTile(PlaylistTile.FAVOURITES, "Favourites")
        assertTrue(mine.isSourceOf(song.copy(from = NowPlaying.from("p1", "Mine"))))
        assertFalse("another list of that name", mine.isSourceOf(song.copy(from = NowPlaying.from("p2", "Mine"))))
        assertTrue(hearts.isSourceOf(song.copy(from = NowPlaying.from(null, "Favourites"))))
        assertFalse(hearts.isSourceOf(song.copy(from = NowPlaying.from(null, "Tracks"))))
        assertFalse("nothing in the player", hearts.isSourceOf(NowPlaying.EMPTY.copy(from = NowPlaying.from(null, "Favourites"))))
    }
}
