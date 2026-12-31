package com.fahadali.onemusic.engine.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArtistCreditTest {

    @Test
    fun theLeadArtistIsTheFirstNamed() {
        assertEquals("Cheema Y", ArtistCredit.primary("Cheema Y & Gur Sidhu"))
        assertEquals("Cheema Y", ArtistCredit.primary("Cheema Y ＆ Gur Sidhu"))
        assertEquals("Drake", ArtistCredit.primary("Drake, Future"))
        assertEquals("Skrillex", ArtistCredit.primary("Skrillex x Fred again.."))
        assertEquals("Eminem", ArtistCredit.primary("Eminem feat. Rihanna"))
        assertEquals("Eminem", ArtistCredit.primary("Eminem Feat Rihanna"))
        assertEquals("Eminem", ArtistCredit.primary("Eminem ft. Rihanna"))
        assertEquals("Eminem", ArtistCredit.primary("Eminem featuring Rihanna"))
    }

    @Test
    fun bandNamesWithAndOrWithStayWhole() {
        assertEquals("Florence and the Machine", ArtistCredit.primary("Florence and the Machine"))
        assertEquals("Nick Cave with the Bad Seeds", ArtistCredit.primary("Nick Cave with the Bad Seeds"))
        // An x inside a word is no separator.
        assertEquals("Xavier Rudd", ArtistCredit.primary("Xavier Rudd"))
        assertEquals("Malcolm X", ArtistCredit.primary("Malcolm X"))
    }

    @Test
    fun blankCreditsHaveNoArtist() {
        assertNull(ArtistCredit.primary(""))
        assertNull(ArtistCredit.primary("  "))
        assertEquals("Solo", ArtistCredit.primary(" Solo "))
    }
}
