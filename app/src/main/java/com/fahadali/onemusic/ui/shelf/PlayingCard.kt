package com.fahadali.onemusic.ui.shelf

import com.fahadali.onemusic.engine.model.Song

/**
 * Which card of a shelf shows as the one playing now: the card of the song that was played, when the shelf holds it, and only that
 * one (a song and its music video can share a name: only the one played lights). With none by id, the first song card with the
 * same title and artist (a song on this phone playing while a YouTube Music shelf shows it). Nothing lights with nothing playing.
 */
object PlayingCard {

    /** The index of the card in [cards] that shows [song] as playing, or -1. */
    fun index(cards: List<ShelfCard>, song: Song?): Int {
        song ?: return -1
        val byId = cards.indexOfFirst { it.song?.videoId == song.videoId }
        if (byId >= 0) return byId
        return cards.indexOfFirst { card -> card.song != null && card.title == song.title && card.subtitle == song.artist }
    }
}
