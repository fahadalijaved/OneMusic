package com.fahadali.onemusic.ui.youtube

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import com.fahadali.onemusic.ui.shelf.CardKind
import com.fahadali.onemusic.ui.shelf.CardTarget
import com.fahadali.onemusic.ui.shelf.ShelfCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A card's Details names an artist only where there is one: never "Artist: Playlist • OneMusic". */
class CardDetailsTest {

    private fun card(subtitle: String, target: CardTarget) = ShelfCard("k", CardKind.SQUARE, "Title", subtitle, null, target)

    @Test
    fun theArtistLineIsTheArtistOrNothing() {
        val song = Song("vdetails001", "Low Tide", "Marlow Fen", null)
        assertEquals("Marlow Fen", CardActions.detailsArtist(card("Song • Marlow Fen • 3:40", CardTarget.Play(song))))
        assertEquals("Marlow Fen", CardActions.detailsArtist(card("Album • Marlow Fen • 2024", CardTarget.Page(OnlineTarget(BrowseType.ALBUM, "MPREb_d1")))))
        assertNull(CardActions.detailsArtist(card("Playlist • OneMusic", CardTarget.Page(OnlineTarget(BrowseType.PLAYLIST, "VLPLd1")))))
        assertNull(CardActions.detailsArtist(card("Artist", CardTarget.Page(OnlineTarget(BrowseType.ARTIST, "UCd1")))))
    }
}
