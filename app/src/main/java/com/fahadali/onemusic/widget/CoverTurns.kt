package com.fahadali.onemusic.widget

/**
 * When a widget's cover slides: another song has taken the place of the one that was drawn. To the next song it comes from the right; back
 * to the one before, which has the song that played next in its queue, from the left.
 */
class CoverTurns {

    /** One change of song: the [number] tells it from the others, and [from] is the address of the cover that leaves. */
    data class Turn(val number: Int, val back: Boolean, val from: String?)

    private var drawn: NowPlaying? = null
    private var turn: Turn? = null
    private var count = 0

    /** [state] is drawn now: the turn it is part of, null where nothing slides. The same one again until it has [settled]. */
    @Synchronized
    fun to(state: NowPlaying, animated: Boolean): Turn? {
        val before = drawn
        drawn = state
        if (before?.mediaId == state.mediaId) return turn
        turn = if (!animated || before == null || before.idle || state.idle) null else {
            val line = NowPlaying.Line(before.title, before.artist, before.artworkUrl)
            Turn(++count, back = state.upNext.firstOrNull() == line, from = before.artworkUrl)
        }
        return turn
    }

    /** The cover that stands until [state]'s own is there; null where that is no other song's. */
    @Synchronized
    fun standing(state: NowPlaying): String? = drawn?.takeIf { !it.idle && !state.idle && it.mediaId != state.mediaId }?.artworkUrl

    /** [done] has slid: from now on the cover is drawn in its place. Whether it was still the last one. */
    @Synchronized
    fun settled(done: Turn): Boolean {
        if (turn != done) return false
        turn = null
        return true
    }
}
