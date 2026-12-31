package com.fahadali.onemusic.ui.shelf

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which card of a shelf lights as the one playing. */
class PlayingCardTest {

    private fun song(id: String, title: String = "Song $id", artist: String = "Artist $id") = Song(id, title, artist, null)

    private fun songCard(id: String, title: String = "Song $id", artist: String = "Artist $id") =
        ShelfCard("card:$id", CardKind.SQUARE, title, artist, null, CardTarget.Play(song(id, title, artist)))

    private fun albumCard(id: String, title: String, artist: String) =
        ShelfCard("card:$id", CardKind.SQUARE, title, artist, null, CardTarget.Page(OnlineTarget.of(id, title, null)))

    @Test
    fun nothingPlayingLightsNothing() {
        assertEquals(-1, PlayingCard.index(listOf(songCard("aaaaaaaaaaa")), null))
    }

    @Test
    fun theCardOfTheSongPlayedLights() {
        val cards = listOf(songCard("aaaaaaaaaaa"), songCard("bbbbbbbbbbb"), songCard("ccccccccccc"))
        assertEquals(1, PlayingCard.index(cards, song("bbbbbbbbbbb")))
    }

    @Test
    fun onlyTheOnePlayedLightsWhenASongAndItsVideoShareAName() {
        val cards = listOf(
            songCard("aaaaaaaaaaa", "Same", "Band"),
            songCard("vvvvvvvvvvv", "Same", "Band"),
        )
        assertEquals(1, PlayingCard.index(cards, song("vvvvvvvvvvv", "Same", "Band")))
        assertEquals(0, PlayingCard.index(cards, song("aaaaaaaaaaa", "Same", "Band")))
    }

    @Test
    fun aSongFromThisPhoneLightsTheFirstCardWithItsTitleAndArtist() {
        val cards = listOf(songCard("aaaaaaaaaaa"), songCard("bbbbbbbbbbb", "Local", "Band"), songCard("ccccccccccc", "Local", "Band"))
        assertEquals(1, PlayingCard.index(cards, Song("content-42", "Local", "Band", null)))
    }

    @Test
    fun anAlbumWithTheSongsNameNeverLights() {
        val cards = listOf(albumCard("MPREb_x", "Local", "Band"))
        assertEquals(-1, PlayingCard.index(cards, Song("content-42", "Local", "Band", null)))
    }

    @Test
    fun aSongNotOnTheShelfLightsNothing() {
        val cards = listOf(songCard("aaaaaaaaaaa"), songCard("bbbbbbbbbbb"))
        assertEquals(-1, PlayingCard.index(cards, song("zzzzzzzzzzz")))
    }
}
