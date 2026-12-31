package com.fahadali.onemusic.engine.library

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.durationMillis
import java.text.Collator
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

/** A sort a tab offers: its word in Settings, and whether it reads newest / most first before Descending turns it round. */
interface SortKey {
    val word: String
    val largestFirst: Boolean
}

/** The Tracks tab's sorts ([com.fahadali.onemusic.engine.settings.Keys.TRACKS_SORT]). */
enum class TrackSort(override val word: String, override val largestFirst: Boolean = false) : SortKey {
    NAME("name"),
    ARTIST("artist"),
    ALBUM("album"),
    DATE_ADDED("date_added", largestFirst = true),
    DURATION("duration", largestFirst = true),
}

/** A playlist's or another page's own order, among the [TrackSort]s it can be shown in instead. */
object OwnOrder : SortKey {
    override val word = ""
    override val largestFirst = false
}

/** The Albums tab's sorts. */
enum class AlbumSort(override val word: String, override val largestFirst: Boolean = false) : SortKey {
    NAME("name"),
    ARTIST("artist"),
    YEAR("year", largestFirst = true),
    DATE_ADDED("date_added", largestFirst = true),
}

/** The Artists tab's sorts. */
enum class ArtistSort(override val word: String, override val largestFirst: Boolean = false) : SortKey {
    NAME("name"),
    ALBUMS("albums", largestFirst = true),
    SONGS("songs", largestFirst = true),
}

/** The Folders tab's sorts. */
enum class FolderSort(override val word: String, override val largestFirst: Boolean = false) : SortKey {
    NAME("name"),
    PATH("path"),
    SONGS("songs", largestFirst = true),
}

/** The Genres and Composers tabs' sorts. */
enum class GenreSort(override val word: String, override val largestFirst: Boolean = false) : SortKey {
    NAME("name"),
    SONGS("songs", largestFirst = true),
}

/** The Favourites tab's sorts. */
enum class FavouriteSort(override val word: String, override val largestFirst: Boolean = false) : SortKey {
    DATE_ADDED("date_added", largestFirst = true),
    NAME("name"),
    ARTIST("artist"),
}

/** The Playlists tab's sorts. Custom is the order the user dragged them into. */
enum class PlaylistSort(override val word: String, override val largestFirst: Boolean = false) : SortKey {
    NAME("name"),
    MODIFIED("modified", largestFirst = true),
    CUSTOM("custom"),
}

/** The sort of [E] whose word is [word]; the first one when none is. */
inline fun <reified E> sortOf(word: String): E where E : Enum<E>, E : SortKey =
    enumValues<E>().firstOrNull { it.word == word } ?: enumValues<E>().first()

/** The words of [E]'s sorts, for its setting's choices. */
inline fun <reified E> sortWords(): List<String> where E : Enum<E>, E : SortKey = enumValues<E>().map { it.word }

/**
 * A list cut into sections: [labels] in list order, and where each starts ([starts], ascending, the first 0). A list with one
 * section and no label (a sort that does not group) has empty [labels].
 */
class Sections(val labels: List<String>, val starts: IntArray) {

    /** The section the item at [position] is in. */
    fun sectionOf(position: Int): Int {
        if (starts.isEmpty()) return 0
        var low = 0
        var high = starts.size - 1
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (starts[mid] <= position) low = mid else high = mid - 1
        }
        return low
    }

    override fun equals(other: Any?) = other is Sections && labels == other.labels && starts.contentEquals(other.starts)
    override fun hashCode() = labels.hashCode() * 31 + starts.contentHashCode()
    override fun toString() = "Sections($labels, ${starts.toList()})"

    companion object {
        val NONE = Sections(emptyList(), IntArray(0))
    }
}

/**
 * The first letter a name is indexed under (the A-Z strip, a list's letter sections). [PlainLetters] here; on the phone an
 * `AlphabeticIndex` for the phone's language does it, so Japanese, Chinese or Korean names land under their own headings.
 */
fun interface LetterIndex {
    fun label(name: String): String
}

/**
 * Letters without a language's index: the first character as an upper-case letter with its accent dropped ("é" is "E", "ё" is
 * "Е"), and `#` for a name that starts with a digit, a symbol or nothing. In collation order these come out contiguous: symbols and
 * digits sort ahead of letters, accented letters with their plain ones.
 */
object PlainLetters : LetterIndex {
    override fun label(name: String): String {
        val first = name.trimStart().firstOrNull() ?: return OTHER
        if (!first.isLetter()) return OTHER
        val folded = TextMatch.fold(first.toString()).firstOrNull() ?: return OTHER
        return folded.uppercase(Locale.ROOT)
    }

    /** The heading of names that start with no letter. */
    const val OTHER = "#"
}

/**
 * The tabs' sorts. Each key has a natural direction ([SortKey.largestFirst]: newest, longest, most first); [descending] turns
 * that round. Ties fall back to the name, A to Z, either way. Names compare in [locale]'s alphabetical order with case and
 * accents set aside.
 */
class LibrarySort(locale: Locale = Locale.getDefault()) {

    private val collator: Collator = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }
    private val byText = Comparator<String> { a, b -> collator.compare(a, b) }

    fun tracks(songs: List<Song>, sort: TrackSort, descending: Boolean): List<Song> {
        val name = compareBy(byText, Song::title).thenBy(byText, Song::artist)
        val primary: Comparator<Song> = when (sort) {
            TrackSort.NAME -> name
            TrackSort.ARTIST -> compareBy(byText) { it.artist }
            TrackSort.ALBUM -> compareBy<Song, String>(byText) { it.albumName ?: UNNAMED }
                .thenBy { if (it.trackNumber == null) 1 else 0 }
                .thenBy { it.discNumber ?: 1 }
                .thenBy { it.trackNumber ?: 0 }
            TrackSort.DATE_ADDED -> compareBy { it.localDateAddedSeconds ?: 0L }
            TrackSort.DURATION -> compareBy { it.durationMillis() }
        }
        val sorted = directed(primary, sort, descending).then(name)
        // Songs on no album come after the albums either way round: they are not one more album.
        return songs.sortedWith(if (sort == TrackSort.ALBUM) compareBy<Song> { it.albumName == null }.then(sorted) else sorted)
    }

    fun albums(albums: List<LibraryGroup>, sort: AlbumSort, descending: Boolean): List<LibraryGroup> {
        val primary: Comparator<LibraryGroup> = when (sort) {
            AlbumSort.NAME -> compareBy(byText) { it.title }
            AlbumSort.ARTIST -> compareBy(byText) { it.subtitle.orEmpty() }
            AlbumSort.YEAR -> compareBy { it.year ?: 0 }
            AlbumSort.DATE_ADDED -> compareBy { it.dateAddedSeconds }
        }
        return albums.sortedWith(directed(primary, sort, descending).then(groupName))
    }

    fun artists(artists: List<LibraryGroup>, sort: ArtistSort, descending: Boolean): List<LibraryGroup> {
        val primary: Comparator<LibraryGroup> = when (sort) {
            ArtistSort.NAME -> compareBy(byText) { it.title }
            ArtistSort.ALBUMS -> compareBy { it.albumCount }
            ArtistSort.SONGS -> compareBy { it.songCount }
        }
        return artists.sortedWith(directed(primary, sort, descending).then(groupName))
    }

    fun genres(genres: List<LibraryGroup>, sort: GenreSort, descending: Boolean): List<LibraryGroup> {
        val primary: Comparator<LibraryGroup> = when (sort) {
            GenreSort.NAME -> compareBy(byText) { it.title }
            GenreSort.SONGS -> compareBy { it.songCount }
        }
        return genres.sortedWith(directed(primary, sort, descending).then(groupName))
    }

    fun folders(folders: List<LibraryGroup>, sort: FolderSort, descending: Boolean): List<LibraryGroup> {
        val primary: Comparator<LibraryGroup> = when (sort) {
            FolderSort.NAME -> compareBy(byText) { it.title }
            FolderSort.PATH -> compareBy(byText) { it.path.orEmpty() }
            FolderSort.SONGS -> compareBy { it.songCount }
        }
        return folders.sortedWith(directed(primary, sort, descending).then(groupName).thenBy { it.path.orEmpty() })
    }

    /** Names in this sort's order, for lists of other things (favourites, playlists). */
    fun names(): Comparator<String> = byText

    private val groupName: Comparator<LibraryGroup> = compareBy(byText) { it.title }

    private fun <T> directed(primary: Comparator<T>, sort: SortKey, descending: Boolean): Comparator<T> =
        if (sort.largestFirst != descending) primary.reversed() else primary

    companion object {
        /** Sorts songs without an album after every named one. */
        private const val UNNAMED = "￿"

        /**
         * [items] cut into sections where [label] changes. Labels come out in list order; a label that comes back after another
         * starts a section again (a sorted list keeps each together).
         */
        fun <T> sections(items: List<T>, label: (T) -> String): Sections {
            if (items.isEmpty()) return Sections.NONE
            val labels = ArrayList<String>()
            val starts = ArrayList<Int>()
            var last: String? = null
            items.forEachIndexed { index, item ->
                val current = label(item)
                if (current != last) {
                    labels += current
                    starts += index
                    last = current
                }
            }
            return Sections(labels, starts.toIntArray())
        }

        /** The month (in [zone]) a song was added in, for the Date added sort's sections; null when MediaStore did not say. */
        fun monthAdded(epochSeconds: Long?, zone: ZoneId = ZoneId.systemDefault()): YearMonth? =
            epochSeconds?.takeIf { it > 0 }?.let { YearMonth.from(Instant.ofEpochSecond(it).atZone(zone)) }

        /** Whether a Tracks sort groups its rows into letter sections (and shows the A-Z strip). */
        fun lettered(sort: TrackSort) = sort == TrackSort.NAME || sort == TrackSort.ARTIST || sort == TrackSort.ALBUM
    }
}
