package com.fahadali.onemusic.ui.library.list

import androidx.annotation.StringRes
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.GroupKind
import com.fahadali.onemusic.engine.library.LibraryGroup
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.search.SearchEntry
import com.fahadali.onemusic.ui.downloads.DownloadMark
import com.fahadali.onemusic.ui.downloads.StorageItem
import com.fahadali.onemusic.ui.search.SearchFilter

/**
 * One line of a library list (a tab of the main screen, a detail page). Every item is built off the main thread with its texts
 * already written ([LibraryLists]); the list only binds them. [id] is stable for as long as the thing it shows is on the phone:
 * MediaStore's row id for a song, a hash of the group's key for a group, fixed negative ids for the page's own lines.
 */
sealed interface LibraryItem {
    val id: Long

    /** The line above the list: the sort at its start, Shuffle and Play at its end. On the page colour, outside the groups. */
    data class Header(
        /** The sort's name ("Name"); null on a page that cannot be sorted (a detail page). */
        val sortLabel: String?,
        /** The sort runs the other way round from its natural order. */
        val reversed: Boolean,
        /** How many songs Shuffle and Play take (their spoken labels say so). */
        val songCount: Int,
        /** Shuffle and Play show (not on the Playlists tab: there is no one list to play). */
        val buttons: Boolean = true,
        /**
         * The page's Download button beside Shuffle and Play (Favourites, one of the user's own playlists): the id its songs are
         * downloaded under as a whole ([com.fahadali.onemusic.engine.download.DownloadCollection]); null, no button.
         */
        val download: String? = null,
        /** The YouTube Music songs that button downloads (their video ids), for its state. */
        val downloadSongs: List<String> = emptyList(),
    ) : LibraryItem {
        override val id: Long get() = HEADER_ID
    }

    /** The way to a folder of a tree, over its list: each folder on it opens at a tap, the last ([parts]' last) is the one that is open. */
    data class PathBar(val parts: List<Part>) : LibraryItem {
        override val id: Long get() = PATH_ID

        /** A folder by its [name]; [key] opens it (null: the list of all folders). */
        data class Part(val name: String, val key: String?)
    }

    /** A page-coloured heading over a group: a letter, a month, a disc. */
    data class Section(val label: String, override val id: Long) : LibraryItem

    /**
     * A song. [index] is its place in the page's playable songs ([ListModel.songs]); -1 when it cannot play ([missing]: a favourite or
     * a playlist's song no longer on this phone, listed greyed). [entryId]: its entry in the playlist the page shows. [number]: the
     * album page's track number, in a column of its own where other lists have the cover. [favouriteKeys]: on the Favourites tab, the keys of the
     * favourites this row stands for (as kept, which may be an older URI than [song]'s after a move or a restore). [online]: a result
     * of the search page's YouTube Music section; its [index] is then in [ListModel.onlineSongs].
     */
    data class SongRow(
        val song: Song,
        val subtitle: String,
        val index: Int,
        override val id: Long,
        val entryId: String? = null,
        val missing: Boolean = false,
        val number: String? = null,
        val favouriteKeys: List<String> = emptyList(),
        val online: Boolean = false,
        /** A song liked on the YouTube Music account and shown in the favourites (not kept by OneMusic): its heart un-likes it. */
        val liked: Boolean = false,
        /** A YouTube Music song that cannot play now (offline, not kept on the phone): dimmed, and a tap says why. */
        val unavailable: Boolean = false,
        /**
         * Its download as the row says it, where the list itself knows (the Downloads page); elsewhere the badge comes from the
         * downloads the list follows ([LibraryListAdapter.setDownloads]).
         */
        val download: DownloadMark = DownloadMark.NONE,
        /** A download in progress: how far (null while not known, or waiting). */
        val fraction: Float? = null,
        /** A row of the Downloads page's In progress group: the progress line and the ring button in place of More. */
        val transfer: Boolean = false,
        /** A YouTube Music song on its own album's, playlist's or artist's page, where it is selected as any song is. */
        val pickable: Boolean = false,
        /** On an album's page: how long it is ("3:45"), at the row's end; [subtitle] is empty where there is nothing to say under the name. */
        val length: String? = null,
    ) : LibraryItem

    /** A small spinner in a row of its own: YouTube Music is being asked (the search page's results, its next page). */
    data class Spinner(override val id: Long) : LibraryItem

    /** Words YouTube Music suggests while the search field is typed in: a tap searches for them, the arrow puts them in the field. */
    data class Suggestion(val text: String, override val id: Long) : LibraryItem

    /** A row that opens a page of YouTube Music to look round ([target]: the search page's link name), with its glyph. */
    data class Link(val target: String, val title: String, override val id: Long) : LibraryItem

    /**
     * A YouTube Music album, artist or playlist as a list row (its picture round for an artist), [subtitle] its kind first. A tap
     * opens its page.
     */
    data class OnlineRow(
        val page: com.fahadali.onemusic.engine.youtube.model.BrowseItem,
        val subtitle: String,
        val art: String?,
        override val id: Long,
    ) : LibraryItem

    /**
     * The search's top result as a large row: its 64dp picture, [title], [subtitle] (its kind first), and Play for a [song] or a
     * chevron for a [page] (one of the two is set).
     */
    data class TopResult(
        val title: String,
        val subtitle: String,
        val art: String?,
        val song: Song?,
        val page: com.fahadali.onemusic.engine.youtube.model.BrowseItem?,
    ) : LibraryItem {
        override val id: Long get() = TOP_RESULT_ID
    }

    /** A line in a group saying why it holds nothing ("You're offline"), with a button ([action]: "Retry") when there is one. */
    data class Status(val text: String, val action: String?, override val id: Long) : LibraryItem

    /** An album, an artist, a folder, a genre or a composer as a list row, with its cover (one of its songs'). */
    data class GroupRow(
        val group: LibraryGroup,
        val subtitle: String,
        override val id: Long,
    ) : LibraryItem

    /**
     * An album or an artist as a grid tile (a square cover, or a circle for an artist): its name, then [subtitle] (an album's artist) and
     * [count] ("12 songs") with a dot between them; one of the two may be empty.
     */
    data class Tile(
        val group: LibraryGroup,
        val subtitle: String,
        override val id: Long,
        val count: String = "",
    ) : LibraryItem

    /**
     * A playlist: one of the user's ([playlistId]) or a smart one ([smart]). [key] opens its page; [arts] are the covers of its first songs
     * (the first is its picture). With a [count] ("12 songs", or nothing) the row is one line with that at its end, and [subtitle] is what
     * its menu says of it; without one, [subtitle] is the row's second line (the search's and the Downloads page's rows).
     */
    data class PlaylistRow(
        val key: String,
        val title: String,
        val subtitle: String,
        val arts: List<String>,
        override val id: Long,
        val playlistId: String? = null,
        val smart: SmartList? = null,
        /** A YouTube Music library playlist (its browse id): shown, not kept by OneMusic; a tap opens its YouTube Music page. */
        val online: String? = null,
        /** Offline: listed from the kept copy, dimmed. */
        val unavailable: Boolean = false,
        /** An album or playlist downloaded whole, on the Downloads page: selected with the songs, to remove. */
        val downloaded: Boolean = false,
        val count: String? = null,
    ) : LibraryItem

    /** Add to playlist's New YouTube Music playlist; [enabled]: there are YouTube Music songs to put in it. */
    data class NewOnlinePlaylistRow(val enabled: Boolean) : LibraryItem {
        override val id: Long get() = NEW_ONLINE_PLAYLIST_ID
    }

    /** The smart playlists on the Playlists tab ([rows], each with its count): cards in a row that scrolls sideways. */
    data class Cards(val rows: List<PlaylistRow>) : LibraryItem {
        override val id: Long get() = CARDS_ID
    }

    /** One line in the middle of what a list leaves free under its rows: there is nothing of the page's own yet. */
    data class Nothing(val text: String) : LibraryItem {
        override val id: Long get() = NOTHING_ID
    }

    /** Where songs can go that is no playlist, among the rows of the page they are added on: the queue, the favourites. */
    data class PlaceRow(val place: Place) : LibraryItem {
        override val id: Long get() = if (place == Place.QUEUE) QUEUE_PLACE_ID else FAVOURITES_PLACE_ID

        enum class Place { QUEUE, FAVOURITES }
    }

    /** Add to playlist's first row: New playlist. */
    data object NewPlaylistRow : LibraryItem {
        override val id: Long get() = NEW_PLAYLIST_ID
    }

    /**
     * A row of cards that scrolls sideways (an artist's albums, "More by" on an album page): the shelf [key] (where it was scrolled to
     * is kept under it), its [cards], all drawn as [style].
     */
    data class Shelf(
        val key: String,
        val cards: List<com.fahadali.onemusic.ui.shelf.ShelfCard>,
        val style: com.fahadali.onemusic.ui.shelf.CardKind,
        override val id: Long,
    ) : LibraryItem

    /**
     * The heading over a page's shelf of cards, or over a part of a YouTube Music page: in the text colour, a size up from a list's own
     * headings. [more]: there is a page with all of it, which the whole line opens.
     */
    data class ShelfTitle(val label: String, override val id: Long, val more: Boolean = false) : LibraryItem

    /** An album over its songs on its artist's page: its cover, which opens it, its name and its year. */
    data class AlbumHead(val album: LibraryGroup) : LibraryItem {
        override val id: Long = groupId("head:" + album.key)
    }

    /** Most played's cards over its songs: the artist played most and the album played most ([cards], one or two). */
    data class TopCards(val cards: List<TopCard>) : LibraryItem {
        override val id: Long get() = TOP_CARDS_ID
    }

    /** One of them: what it is ("Artist"), its [name] and cover, and the [song] it is known by, which leads to its page. */
    data class TopCard(val kind: GroupKind, val label: String, val name: String, val art: String?, val song: Song)

    /** A grey line on the page colour (an album page's "12 songs, 43 min"); [alone]: what a page says in the middle when it has nothing. */
    data class Caption(val text: String, override val id: Long, val alone: Boolean = false) : LibraryItem

    /**
     * A heading with a word at its end that does something: "Recent searches" with "Clear all". With [filter] it is an arrow to that tab
     * of the search, and [action] is what the arrow says.
     */
    data class SectionAction(val label: String, val action: String, override val id: Long, val filter: SearchFilter? = null) : LibraryItem

    /**
     * A recent search ([entry]: words searched for, or a result tapped), with its kind and what it was ([subtitle]) for a result, and
     * a YouTube Music song's or page's picture ([art]).
     */
    data class Recent(val entry: SearchEntry, val subtitle: String?, override val id: Long, val art: String? = null) : LibraryItem

    /**
     * An online page's actions under its header, on the page colour: the smaller [actions], the [second] one and the [main] one at the
     * end. [playable]: Play and Shuffle have something to play now (offline, only the songs kept on the phone play).
     */
    data class PageActions(
        val main: PageButton,
        val second: PageButton?,
        val actions: List<PageAction>,
        val playable: Boolean = true,
    ) : LibraryItem {
        override val id: Long get() = PAGE_ACTIONS_ID
    }

    /** The Downloads page's storage card ([StorageItem]: the bar, its line, the error row, Download settings). */
    data class Storage(val card: StorageItem) : LibraryItem {
        override val id: Long get() = STORAGE_ID
    }

    /** The gap under the last group: One UI rounds a group's bottom corners against what follows it. */
    data object End : LibraryItem {
        override val id: Long get() = END_ID
    }

    companion object {
        const val HEADER_ID = -1L
        const val END_ID = -2L
        const val NEW_PLAYLIST_ID = -3L
        const val PAGE_ACTIONS_ID = -4L
        const val TOP_RESULT_ID = -6L
        const val NEW_ONLINE_PLAYLIST_ID = -7L
        const val STORAGE_ID = -8L
        const val CARDS_ID = -9L
        const val NOTHING_ID = -10L
        const val PATH_ID = -11L
        const val QUEUE_PLACE_ID = -12L
        const val FAVOURITES_PLACE_ID = -13L
        const val TOP_CARDS_ID = -14L

        /**
         * A section's id: negative (never a song's or a group's), the same for the same heading. [occurrence] tells apart a heading
         * that comes back further down the list (0 for its first).
         */
        fun sectionId(label: String, occurrence: Int): Long = -(groupId("section:$occurrence:$label") ushr 1) - 1000L

        /** A group's id, from its key (a 64-bit hash: two keys with the same 32-bit hash still differ). */
        fun groupId(key: String): Long {
            var h = -0x340d631b7bdddcdbL
            for (c in key) {
                h = h xor c.code.toLong()
                h *= 0x100000001b3L
            }
            // Positive, so it never meets the page's own negative ids.
            return h and Long.MAX_VALUE
        }

        /** A song's id: its MediaStore row id, else a hash of its id. */
        fun songId(song: Song): Long = song.localId ?: groupId(song.videoId)

        /** A playlist entry's id: the same song twice in a playlist is two rows. */
        fun entryId(entryId: String): Long = groupId("entry:$entryId")

        /** Whether [item] can be selected (selection mode): songs, albums, artists, folders and the user's own playlists. */
        fun selectable(item: LibraryItem): Boolean = when (item) {
            // The search page's YouTube Music results are not selected with the rest.
            is SongRow -> (!item.online || item.pickable) && !item.transfer
            // An album or artist of the account's has no songs here to act on.
            is GroupRow -> item.group.online == null
            is Tile -> item.group.online == null
            is PlaylistRow -> item.playlistId != null || item.downloaded
            else -> false
        }
    }
}

/** An online page's two large buttons. */
enum class PageButton { PLAY, SHUFFLE, RADIO }

/**
 * An online page's smaller actions; [on]: Save and Subscribe show what they are now (saved, subscribed); [busy]: Save is
 * fetching the songs. Download ([Kind.DOWNLOAD])
 * follows the downloads itself: [collection] is the id the page's songs are downloaded under, [songs] their video ids.
 */
data class PageAction(val kind: Kind, val on: Boolean = false, val collection: String? = null, val songs: List<String> = emptyList(), val busy: Boolean = false) {
    enum class Kind { SAVE, SUBSCRIBE, EDIT, ADD_TO_PLAYLIST, SHARE, DOWNLOAD, RADIO }

    /** Shown as an icon on the page itself; the others are in the bar's More options. */
    val inPage: Boolean get() = kind == Kind.SAVE || kind == Kind.SUBSCRIBE || kind == Kind.DOWNLOAD || kind == Kind.RADIO

    /** Its name. */
    @get:StringRes
    val label: Int
        get() = when (kind) {
            Kind.SAVE -> if (busy) R.string.page_saving else if (on) R.string.page_saved else R.string.page_save
            Kind.SUBSCRIBE -> if (on) R.string.page_subscribed else R.string.page_subscribe
            Kind.EDIT -> R.string.page_edit
            Kind.ADD_TO_PLAYLIST -> R.string.menu_add_to_playlist
            Kind.SHARE -> R.string.menu_share
            Kind.DOWNLOAD -> R.string.download
            Kind.RADIO -> R.string.page_play_radio
        }
}

/**
 * What a library list shows, built in one go off the main thread: the items in order, the songs Play and Shuffle take (in the same
 * order), and the A-Z index ([indexLabels], with the adapter position each label scrolls to in [indexStarts]); no index: both empty.
 * [revision] grows with every build. [grid]: the items are tiles. [layoutKey] names the sort, direction, view and filter the list was
 * built with: when it changes, the whole list is reordered and the list takes it at once instead of working out a diff.
 * [onlineSongs]: the search page's YouTube Music results, which a tap on one of them plays.
 */
class ListModel(
    val revision: Long,
    val items: List<LibraryItem>,
    val songs: List<Song>,
    val indexLabels: List<String> = emptyList(),
    val indexStarts: IntArray = IntArray(0),
    val grid: Boolean = false,
    val layoutKey: String = "",
    val onlineSongs: List<Song> = emptyList(),
) {
    /** This list, built with the sort, view and filter [key] names. */
    fun withLayout(key: String): ListModel = ListModel(revision, items, songs, indexLabels, indexStarts, grid, key, onlineSongs)

    /** This list with its header (the line above it) changed by [change]. */
    fun mapHeader(change: (LibraryItem.Header) -> LibraryItem.Header): ListModel {
        val at = items.indexOfFirst { it is LibraryItem.Header }
        if (at < 0) return this
        val next = items.toMutableList().also { it[at] = change(it[at] as LibraryItem.Header) }
        return ListModel(revision, next, songs, indexLabels, indexStarts, grid, layoutKey, onlineSongs)
    }

    /**
     * Only the songs whose title or artist has [words] in it, in the same order, and the line above them; Shuffle and Play take those
     * songs. [nothing] says so when there are none.
     */
    fun matching(words: String, revision: Long, nothing: LibraryItem): ListModel {
        val wanted = words.trim()
        val found = ArrayList<Song>()
        val foundOnline = ArrayList<Song>()
        val rows = items.filterIsInstance<LibraryItem.SongRow>().filter { row ->
            row.song.title.contains(wanted, ignoreCase = true) || row.song.artist.contains(wanted, ignoreCase = true)
        }.map { row ->
            // An online row's place is among the online songs (the songs kept offline under the downloads).
            val from = if (row.online) onlineSongs else songs
            val to = if (row.online) foundOnline else found
            val song = from.getOrNull(row.index) ?: return@map row
            row.copy(index = to.size).also { to += song }
        }
        val header = items.firstOrNull { it is LibraryItem.Header }?.let { (it as LibraryItem.Header).copy(songCount = found.size) }
        return ListModel(revision, listOfNotNull(header) + rows.ifEmpty { listOf(nothing) } + LibraryItem.End, found, layoutKey = layoutKey, onlineSongs = foundOnline)
    }

    /** Nothing to list (the page shows its empty state). */
    val isEmpty: Boolean get() = items.none { isEntry(it) }

    /** Positions of the song rows by song id ([Song.videoId]), to find the row playing now without searching. */
    val songPositions: Map<String, Int> by lazy {
        HashMap<String, Int>().also { map ->
            items.forEachIndexed { i, item -> if (item is LibraryItem.SongRow) map.putIfAbsent(item.song.videoId, i) }
        }
    }

    /** The ids of the rows that can be selected, in list order. */
    val selectableIds: List<Long> by lazy { items.filter(LibraryItem::selectable).map { it.id } }

    /** Items by id. */
    val byId: Map<Long, LibraryItem> by lazy { items.associateBy { it.id } }

    private fun isEntry(item: LibraryItem) =
        item is LibraryItem.SongRow || item is LibraryItem.GroupRow || item is LibraryItem.Tile || item is LibraryItem.PlaylistRow ||
            item is LibraryItem.OnlineRow || item is LibraryItem.TopResult

    companion object {
        val EMPTY = ListModel(0, emptyList(), emptyList())
    }
}
