package com.fahadali.onemusic.engine.youtube.home

import com.fahadali.onemusic.engine.youtube.OnlineMusic
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.ShelfLayout
import com.fahadali.onemusic.engine.youtube.model.withoutRepeatsOf
import java.util.Locale

/**
 * These shelves as the YouTube Music tab shows them, each card and heading once:
 *
 *  - a shelf whose title (case set aside) an earlier one already has goes: the lead Recents replaces YouTube's own stale copy,
 *    and two feeds that send the same heading show it once;
 *  - a shelf that mostly repeats an earlier one goes ([withoutRepeatsOf]: the new releases two feeds send under two headings);
 *  - an album, playlist or artist card already shown higher up is dropped, and a shelf left with no cards goes. Song cards are
 *    left alone: Recents and Listen again share songs on purpose, ranked differently.
 */
fun List<HomeShelf>.withoutRepeats(): List<HomeShelf> {
    val titles = HashSet<String>()
    val byTitle = filter { titles.add(it.title.trim().lowercase(Locale.ROOT)) }
    val cards = HashSet<String>()
    return byTitle.withoutRepeatsOf(emptyList()).mapNotNull { shelf ->
        val items = shelf.items.filter { item -> item.browseId?.let(cards::add) ?: true }
        when {
            items.isEmpty() -> null
            items.size == shelf.items.size -> shelf
            else -> shelf.copy(items = items)
        }
    }
}

/** How a home shelf is drawn. */
enum class ShelfStyle {
    /** Square (or, for artists, round) cards in one scrolling row. */
    CARDS,

    /** Track rows, four to a column, paged: Quick picks, Listen again, the lead Recents. */
    QUICK_PICKS,

    /** Widescreen cards for music videos. */
    VIDEOS,

    ;

    companion object {
        /**
         * [shelf]'s style at [index] on the page: a shelf YouTube lists as rows, or a lead shelf titled Recents (the history shelf
         * the tab puts first), is quick picks; a video shelf is videos; anything else is cards.
         */
        fun of(shelf: HomeShelf, index: Int): ShelfStyle = when {
            shelf.layout == ShelfLayout.LIST -> QUICK_PICKS
            index == 0 && shelf.title.equals(OnlineMusic.RECENT_TITLE, ignoreCase = true) -> QUICK_PICKS
            shelf.layout == ShelfLayout.VIDEO -> VIDEOS
            else -> CARDS
        }
    }
}

/** Track rows in one quick-picks column. */
const val QUICK_PICKS_PER_COLUMN = 4
