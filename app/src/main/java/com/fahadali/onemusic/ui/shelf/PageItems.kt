package com.fahadali.onemusic.ui.shelf

import androidx.annotation.StringRes
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.youtube.model.MoodGenre

/** Label for a shortcut in a shelf page's horizontal navigation row. */
interface ShelfChip {
    @get:StringRes val labelRes: Int
}

/** The YouTube Music tab's ways to its other pages (the chips under the account row). */
enum class NavChip(@param:StringRes override val labelRes: Int) : ShelfChip {
    EXPLORE(R.string.ytm_chip_explore),
    CHARTS(R.string.ytm_chip_charts),
    MOODS(R.string.ytm_chip_moods),
    NEW_RELEASES(R.string.ytm_chip_new_releases),
    MIXES(R.string.ytm_chip_mixes),
}

/**
 * One row of a page of shelves (the YouTube Music tab, Explore, Show all), built off the main thread with its texts written. [id] is
 * stable for the same thing on the page (a hash of its key), so the page's list diffs and keeps its rows.
 */
sealed interface PageItem {
    val id: Long

    /** Signed out by YouTube: the account, the reason and Sign in again. */
    data class Expired(val name: String, val avatar: String?, val line: String) : PageItem {
        override val id: Long get() = ACCOUNT_ID
    }

    /** Signed out: the sign-in card. */
    data object SignIn : PageItem {
        override val id: Long get() = ACCOUNT_ID
    }

    /** Compact message and action above the existing shelves. */
    data class Banner(val message: String, val action: ShelfChip) : PageItem {
        override val id: Long get() = -1_073L
    }

    /** Shortcuts for this page. */
    data class Chips(val chips: List<ShelfChip>) : PageItem {
        override val id: Long get() = CHIPS_ID
    }

    /** The moods the feed can be narrowed to; [chosen]: the one it is, by its title, null the whole feed. */
    data class Moods(val moods: List<MoodGenre>, val chosen: String?) : PageItem {
        override val id: Long get() = MOODS_ID
    }

    /** Offline, in the chips' place: the way to the songs on this phone. */
    data object OfflineRow : PageItem {
        override val id: Long get() = CHIPS_ID
    }

    /** The way to Your listening: what it says in a line, and a bar to each day (0 to 1). */
    data class Listening(val line: String, val bars: List<Float>, val now: Int) : PageItem {
        override val id: Long get() = LISTENING_ID
    }

    /**
     * A shelf's heading, with Show all when there is more of it ([showAllDescription] is its spoken label). [moreBrowseId] and
     * [moreParams]: the page YouTube has for the shelf's every card, when it has one.
     */
    data class Header(
        val key: String,
        val title: String,
        val showAll: Boolean,
        val showAllDescription: String,
        val moreBrowseId: String? = null,
        val moreParams: String? = null,
        val afterShortcuts: Boolean = false,
    ) : PageItem {
        override val id: Long = ShelfIds.of("header:$key")
    }

    /**
     * A shelf: [cards] in one sideways row, all drawn as [kind] (quick picks: [columns], four rows each, and [rows] high: 1 to 4, fewer
     * only when the shelf has fewer songs than a column holds). [interactive]: the cards take taps (not while a page shows its kept
     * copy and loads).
     */
    data class Shelf(
        val key: String,
        val kind: CardKind,
        val cards: List<ShelfCard>,
        val interactive: Boolean = true,
        val columns: List<QuickColumn> = if (kind == CardKind.ROW) QuickColumn.of(cards) else emptyList(),
    ) : PageItem {
        val rows: Int get() = if (kind == CardKind.ROW) cards.size.coerceIn(1, CardSizes.ROWS_PER_COLUMN) else 0

        override val id: Long = ShelfIds.of("shelf:$key")
    }

    /** A card in a grid (Show all, New releases). */
    data class Cell(val card: ShelfCard, val interactive: Boolean = true) : PageItem {
        override val id: Long = card.id
    }

    /** A chart's row: its [rank] ("1"), the card's cover, title and line, and More options. */
    data class Rank(val key: String, val rank: String, val card: ShelfCard, val interactive: Boolean = true) : PageItem {
        override val id: Long = ShelfIds.of("rank:$key")
    }

    /**
     * Explore's Charts heading: "Charts", the chart's [country] as a text button (its menu of countries; [countryDescription] is
     * its spoken label), and Show all (the Charts page; [showAllDescription] its spoken label).
     */
    data class ChartsHeader(
        val title: String,
        val country: String,
        val countryDescription: String,
        val showAllDescription: String = "",
    ) : PageItem {
        override val id: Long get() = CHARTS_HEADER_ID
    }

    /** A mood or genre in a grid of tiles: its cover, or the flat [stripe] colour it is filed under, with its name on a scrim. */
    data class Tile(val card: ShelfCard, val stripe: Int?) : PageItem {
        override val id: Long = card.id
    }

    /** The page's first load, with nothing kept to show: a spinner. */
    data object Loading : PageItem {
        override val id: Long get() = LOADING_ID
    }

    /** More of the page is on its way: a small spinner at the end. */
    data object More : PageItem {
        override val id: Long get() = MORE_ID
    }

    /** The next part of the page failed: a line saying so and Try again (the list's end no longer asks by itself). */
    data object MoreFailed : PageItem {
        override val id: Long get() = MORE_ID
    }

    companion object {
        const val ACCOUNT_ID = -10L
        const val CHIPS_ID = -11L
        const val MOODS_ID = -1_071L
        const val LISTENING_ID = -1_072L
        const val LOADING_ID = -12L
        const val MORE_ID = -13L
        const val CHARTS_HEADER_ID = -14L
    }
}
