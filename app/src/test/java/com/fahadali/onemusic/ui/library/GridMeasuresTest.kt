package com.fahadali.onemusic.ui.library

import com.fahadali.onemusic.ui.library.list.GridSpans
import com.fahadali.onemusic.ui.library.list.SmartCardsHolder
import org.junit.Assert.assertEquals
import org.junit.Test

/** How many covers go side by side, and how wide the smart playlists' cards are. */
class GridMeasuresTest {

    @Test
    fun coversGoTwoToAPhoneFourToAnUnfoldedScreenAndSixToAWiderOne() {
        assertEquals(listOf(2, 2, 4, 4, 4, 6), listOf(360, 480, 481, 840, 959, 960).map(GridSpans::albums))
    }

    @Test
    fun twoCardsAndALittleOfTheThirdShowOnAPhone() {
        // 412 less 20 before the first, 12 between the two and 32 at the end.
        assertEquals(174, SmartCardsHolder.width(412, density = 1f))
        assertEquals(174 * 3, SmartCardsHolder.width(412 * 3, density = 3f))
    }

    @Test
    fun onAWideScreenACardIsAsWideAsAnAlbumOfTheGrid() {
        // 24 at both sides, 16 between two of the four.
        assertEquals((800 - 48 - 3 * 16) / 4, SmartCardsHolder.width(800, density = 1f))
    }
}
