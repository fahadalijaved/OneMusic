package com.fahadali.onemusic.engine.youtube.pages

import com.fahadali.onemusic.engine.library.TextMatch
import com.fahadali.onemusic.engine.model.Song

/** How an online page's track list can be ordered from its toolbar. [DEFAULT] is the page's own running order. */
enum class SongSort {
    DEFAULT,

    /** By the release's own track numbers, where the rows carry them. */
    TRACK_NUMBER,
    TITLE_ASC,
    TITLE_DESC,
    DATE_ADDED_ASC,
    DATE_ADDED_DESC,
}

/** These rows in [sort]'s order. Every sort is stable: rows it cannot tell apart keep the page's order. */
fun List<Song>.sortedForDetail(sort: SongSort): List<Song> = when (sort) {
    SongSort.DEFAULT -> this
    // Untagged rows go after the tagged ones, in the order they already had; a page with no tags at all stays as it came.
    SongSort.TRACK_NUMBER -> if (none { it.trackNumber != null }) {
        this
    } else {
        withIndex()
            .sortedWith(
                compareBy<IndexedValue<Song>> { (_, song) -> song.trackNumber ?: Int.MAX_VALUE }
                    .thenBy { (position, _) -> position },
            )
            .map { it.value }
    }
    SongSort.TITLE_ASC -> sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
    SongSort.TITLE_DESC -> sortedWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.title })
    // A catalogue row carries no added date, so its place in the running order stands in for one: a playlist grows at its end,
    // so reversed, the newest addition leads. Rows with a MediaStore date are dated properly, position breaking the ties.
    SongSort.DATE_ADDED_ASC -> withIndex()
        .sortedWith(
            compareBy<IndexedValue<Song>> { (_, song) -> song.localDateAddedSeconds ?: Long.MAX_VALUE }
                .thenBy { (position, _) -> position },
        )
        .map { it.value }
    SongSort.DATE_ADDED_DESC -> withIndex()
        .sortedWith(
            compareByDescending<IndexedValue<Song>> { (_, song) -> song.localDateAddedSeconds ?: Long.MIN_VALUE }
                .thenByDescending { (position, _) -> position },
        )
        .map { it.value }
}

/**
 * The rows a typed filter leaves, each with its place in the full list: an album's rows show the release's own numbers, not
 * their position in what the filter left, and a tap plays the row that was tapped. Title, artist and album, every word, case and
 * accents set aside ([TextMatch]). A blank query leaves every row.
 */
fun List<Song>.matching(query: String): List<IndexedValue<Song>> {
    val all = withIndex().toList()
    val words = TextMatch.words(query)
    if (words.isEmpty()) return all
    return all.filter { (_, song) -> TextMatch.matches(TextMatch.searchText(song), words) }
}

/**
 * Whether [shown] keeps [page]'s own order: every key is the page's, in the page's sequence, though a filter may have left some
 * out. A sort breaks that, and then the page's own list cannot stand in for the list on screen when a tap builds the queue.
 */
fun inPageOrder(shown: List<String>, page: List<String>): Boolean {
    val rest = page.iterator()
    return shown.all { key -> rest.asSequence().any { it == key } }
}

/**
 * An album's rows do not repeat the cover on every row (the page carries it once), so they would reach the queue and the
 * notification with no art. They take [fallback], the page's own cover, where they have none.
 */
fun List<Song>.withArtwork(fallback: String?): List<Song> {
    if (fallback == null) return this
    return map { if (it.thumbnailUrl == null) it.copy(thumbnailUrl = fallback) else it }
}
