package com.fahadali.onemusic.engine.youtube.home

import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import com.fahadali.onemusic.engine.youtube.model.ShelfLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class HomeShelvesTest {

    private fun card(id: String) = ShelfItem(id, "", null, null, id)
    private fun song(id: String) = ShelfItem(id, "", null, id, null)
    private fun shelf(title: String, vararg items: ShelfItem, layout: ShelfLayout = ShelfLayout.CARDS) =
        HomeShelf(title, items.toList(), layout = layout)

    @Test
    fun listShelvesAndALeadRecentsAreQuickPicks() {
        assertEquals(ShelfStyle.QUICK_PICKS, ShelfStyle.of(shelf("Quick picks", song("a"), layout = ShelfLayout.LIST), 3))
        assertEquals(ShelfStyle.QUICK_PICKS, ShelfStyle.of(shelf("Recents", song("a")), 0))
        assertEquals(ShelfStyle.CARDS, ShelfStyle.of(shelf("Recents", song("a")), 1))
    }

    @Test
    fun videoShelvesAreVideosAndTheRestCards() {
        assertEquals(ShelfStyle.VIDEOS, ShelfStyle.of(shelf("Videos", song("a"), layout = ShelfLayout.VIDEO), 2))
        assertEquals(ShelfStyle.CARDS, ShelfStyle.of(shelf("Albums", card("MPREb_1")), 0))
    }

    @Test
    fun aRepeatedTitleKeepsTheFirstWhateverItsCase() {
        val cleaned = listOf(shelf("Recents", song("a")), shelf("RECENTS ", song("b")), shelf("Albums", card("x"))).withoutRepeats()
        assertEquals(listOf("Recents", "Albums"), cleaned.map { it.title })
    }

    @Test
    fun aCardShownHigherUpIsDroppedAndAnEmptiedShelfGoes() {
        val cleaned = listOf(
            shelf("One", card("A"), card("B"), card("C"), card("D"), card("E")),
            shelf("Two", card("A"), card("F"), card("G")),
            shelf("Three", card("B")),
        ).withoutRepeats()
        assertEquals(listOf("One", "Two"), cleaned.map { it.title })
        assertEquals(listOf("F", "G"), cleaned[1].items.map { it.browseId })
    }

    @Test
    fun songCardsMayRepeatAcrossShelves() {
        val recents = shelf("Recents", song("a"), song("b"))
        val listenAgain = shelf("Listen again", song("a"), song("c"))
        val cleaned = listOf(recents, listenAgain).withoutRepeats()
        assertSame(recents, cleaned[0])
        assertSame(listenAgain, cleaned[1])
    }

    @Test
    fun aShelfThatMostlyRepeatsAnotherGoesWhole() {
        val cleaned = listOf(
            shelf("Albums & singles", card("A"), card("B"), card("C")),
            shelf("New albums & singles", card("B"), card("A"), card("C"), card("D")),
        ).withoutRepeats()
        assertEquals(listOf("Albums & singles"), cleaned.map { it.title })
    }
}
