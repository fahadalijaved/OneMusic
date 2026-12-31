package com.fahadali.onemusic.ui.library.list

import com.fahadali.onemusic.engine.library.LibrarySort
import com.fahadali.onemusic.engine.library.TrackSort
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore

/** The order the listener put a page's songs in ([sort]; null: the page's own), and whether it is turned round. */
data class PageSort(val sort: TrackSort? = null, val reversed: Boolean = false) {

    /** [values] in this order, by the song each of them [has] (the ones without one last). */
    fun <T> apply(values: List<T>, by: LibrarySort = LibrarySort(), has: (T) -> Song?): List<T> {
        val sort = sort ?: return if (reversed) values.asReversed() else values
        val (songs, rest) = values.map { it to has(it) }.partition { it.second != null }
        // The same song can be there more than once: each place keeps its own.
        val places = songs.groupByTo(HashMap()) { it.second!!.videoId }.mapValuesTo(HashMap()) { it.value.iterator() }
        return by.tracks(songs.map { it.second!! }, sort, reversed).map { places.getValue(it.videoId).next().first } + rest.map { it.first }
    }
}

/** The pages' orders, kept in Settings ([Keys.PAGE_SORTS]): the last [MOST] pages sorted. */
object PageSorts {
    private const val MOST = 60

    fun of(page: String, stored: List<String>): PageSort {
        val parts = stored.firstOrNull { it.startsWith("$page|") }?.removePrefix("$page|")?.split('|') ?: return PageSort()
        return PageSort(TrackSort.entries.firstOrNull { it.word == parts[0] }, parts.getOrNull(1) == REVERSED)
    }

    fun set(settings: SettingsStore, page: String, sort: PageSort) {
        val rest = settings[Keys.PAGE_SORTS].filterNot { it.startsWith("$page|") }
        val mine = if (sort == PageSort()) emptyList() else listOf("$page|${sort.sort?.word.orEmpty()}" + if (sort.reversed) "|$REVERSED" else "")
        settings[Keys.PAGE_SORTS] = (mine + rest).take(MOST)
    }

    private const val REVERSED = "reversed"
}
