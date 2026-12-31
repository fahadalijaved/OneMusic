package com.fahadali.onemusic.ui.youtube

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.cardArtworkAt
import com.fahadali.onemusic.engine.youtube.home.ShelfStyle
import com.fahadali.onemusic.engine.youtube.home.shelfCardKeys
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import com.fahadali.onemusic.engine.youtube.pages.browseTypeOf
import com.fahadali.onemusic.ui.shelf.CardKind
import com.fahadali.onemusic.ui.shelf.CardTarget
import com.fahadali.onemusic.ui.shelf.PageItem
import com.fahadali.onemusic.ui.shelf.ShelfCard

/** The words a page of YouTube Music shelves writes into its rows (from resources in the app, plain in tests). */
interface ShelfText {
    /** Show all's spoken label for the shelf [title]. */
    fun showAll(title: String): String

    /** A card's More options' spoken label. */
    fun moreFor(title: String): String
}

/**
 * The picture sizes a page asks YouTube for, in pixels: a card's (its square side, or a 16:9 still's width) and a quick-picks row's
 * cover. The same as the cards are drawn at, so the image is fetched and decoded once at the size it shows.
 */
data class ArtSizes(val card: Int, val wide: Int, val row: Int)

/**
 * YouTube Music shelves as a page's rows: each shelf's heading (with Show all when there is more of it), then its cards drawn as the
 * shelf's style says. Run off the main thread: every text is written here, none while binding.
 */
object OnlineShelves {

    /**
     * [shelves] as heading and shelf rows. [interactive]: the cards take taps; [offline]: the cards are dimmed with a badge, as there
     * is nothing to open or play without the network, except those [ready] says work offline (a download, a song in the song cache). [showAll]: a shelf with more of it on YouTube gets Show all; a shelf of more
     * cards than fit on screen always may (its own page shows every card).
     */
    fun rows(
        shelves: List<HomeShelf>,
        text: ShelfText,
        art: ArtSizes,
        interactive: Boolean = true,
        offline: Boolean = false,
        keyPrefix: String = "",
        ready: (CardTarget) -> Boolean = { false },
    ): List<PageItem> {
        val out = ArrayList<PageItem>(shelves.size * 2)
        val titles = HashMap<String, Int>()
        shelves.forEachIndexed { index, shelf ->
            if (shelf.items.isEmpty()) return@forEachIndexed
            val repeat = (titles[shelf.title] ?: 0) + 1
            titles[shelf.title] = repeat
            val key = keyPrefix + shelf.title + if (repeat > 1) "#$repeat" else ""
            val kind = kindOf(shelf, index)
            val cards = cards(shelf.items, kind, art, text, offline, ready)
            if (shelf.title.isNotBlank()) {
                out += PageItem.Header(
                    key, shelf.title, showAll = canShowAll(shelf, kind), showAllDescription = text.showAll(shelf.title),
                    moreBrowseId = shelf.moreBrowseId, moreParams = shelf.moreParams,
                )
            }
            out += PageItem.Shelf(key, kind, cards, interactive)
        }
        return out
    }

    /** Whether a shelf has a page of its own: YouTube says there is more, or it holds more cards than a row shows at once. */
    fun canShowAll(shelf: HomeShelf, kind: CardKind): Boolean =
        shelf.moreBrowseId != null || shelf.items.size > if (kind == CardKind.ROW) SHOW_ALL_ROWS else SHOW_ALL_CARDS

    /** How [shelf] (at [index] on its page) is drawn: track rows, 16:9 stills, round artists, or square covers. */
    fun kindOf(shelf: HomeShelf, index: Int): CardKind = when (ShelfStyle.of(shelf, index)) {
        ShelfStyle.QUICK_PICKS -> CardKind.ROW
        ShelfStyle.VIDEOS -> CardKind.WIDE
        ShelfStyle.CARDS -> if (shelf.items.all { isArtist(it) }) CardKind.CIRCLE else CardKind.SQUARE
    }

    /** [items] as cards of [kind], keyed once each ([shelfCardKeys]). */
    fun cards(
        items: List<ShelfItem>,
        kind: CardKind,
        art: ArtSizes,
        text: ShelfText,
        offline: Boolean = false,
        ready: (CardTarget) -> Boolean = { false },
    ): List<ShelfCard> {
        val keys = shelfCardKeys(items)
        val px = when (kind) {
            CardKind.ROW -> art.row
            CardKind.WIDE -> art.wide
            else -> art.card
        }
        return items.mapIndexed { i, item -> card(keys[i], item, kind, px, text, offline, ready) }
    }

    fun card(
        key: String,
        item: ShelfItem,
        kind: CardKind,
        px: Int,
        text: ShelfText,
        offline: Boolean = false,
        ready: (CardTarget) -> Boolean = { false },
    ): ShelfCard {
        val art = item.thumbnailUrl.cardArtworkAt(px)
        val target = targetOf(item, art)
        return ShelfCard(
            key = key,
            kind = kind,
            title = item.title,
            subtitle = item.subtitle,
            art = art,
            target = target,
            unavailable = offline && !ready(target),
            moreDescription = text.moreFor(item.title),
        )
    }

    /** What a card opens: a song or video plays; an album, playlist or artist opens its page. */
    fun targetOf(item: ShelfItem, art: String?): CardTarget {
        val video = item.videoId
        val browse = item.browseId
        return when {
            video != null && (browse == null || item.isVideo) ->
                CardTarget.Play(Song(video, item.title, artistOf(item.subtitle), item.thumbnailUrl, isVideo = item.isVideo))
            browse != null -> CardTarget.Page(OnlineTarget.of(browse, item.title, art))
            video != null -> CardTarget.Play(Song(video, item.title, artistOf(item.subtitle), item.thumbnailUrl, isVideo = item.isVideo))
            else -> CardTarget.None
        }
    }

    /**
     * The artist in a card's line. YouTube writes it as "Artist • Album", "Song • Artist" or "Artist • 1.2M views": the first part,
     * unless that part only says what the card is.
     */
    fun artistOf(subtitle: String): String {
        val parts = subtitle.split(SEPARATOR).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return ""
        return if (parts.size > 1 && parts[0] in KIND_WORDS) parts[1] else parts[0]
    }

    private fun isArtist(item: ShelfItem): Boolean = item.videoId == null && item.browseId?.let { browseTypeOf(it) } == BrowseType.ARTIST

    private const val SEPARATOR = " • "
    private val KIND_WORDS = setOf("Song", "Video", "Episode")

    /** More cards than a phone shows in a row, and more rows than one quick-picks column. */
    private const val SHOW_ALL_CARDS = 6
    private const val SHOW_ALL_ROWS = 12
}
