package com.fahadali.onemusic.ui.search

import com.fahadali.onemusic.engine.library.GroupKind
import com.fahadali.onemusic.engine.library.LibraryGroup
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.engine.library.TextMatch
import com.fahadali.onemusic.engine.library.resolve
import com.fahadali.onemusic.engine.model.CARD_ART_PX
import com.fahadali.onemusic.engine.model.ROW_ART_PX
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.artworkAt
import com.fahadali.onemusic.engine.model.cardArtworkAt
import com.fahadali.onemusic.engine.search.SearchEntry
import com.fahadali.onemusic.engine.search.SearchKind
import com.fahadali.onemusic.engine.search.shownKind
import com.fahadali.onemusic.engine.settings.SearchFilters
import com.fahadali.onemusic.engine.youtube.model.BrowseItem
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.model.OnlineSearchFilter
import com.fahadali.onemusic.engine.youtube.model.SearchResult
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.LibraryLists
import com.fahadali.onemusic.ui.library.list.ListModel
import com.fahadali.onemusic.ui.shelf.CardKind
import com.fahadali.onemusic.ui.shelf.CardTarget
import com.fahadali.onemusic.ui.shelf.ShelfCard

/**
 * The search page's tabs: All, the music on this phone, each kind YouTube Music finds, the phone's folders, and the signed-in
 * account's own library. [word] is how the last one chosen is kept ([com.fahadali.onemusic.engine.settings.Keys.SEARCH_FILTER]);
 * [online] what YouTube Music is asked for (null: the phone's own music only).
 */
enum class SearchFilter(val word: String, val online: OnlineSearchFilter?) {
    ALL(SearchFilters.ALL, OnlineSearchFilter.ALL),
    PHONE(SearchFilters.PHONE, null),
    SONGS(SearchFilters.SONGS, OnlineSearchFilter.SONGS),
    VIDEOS(SearchFilters.VIDEOS, OnlineSearchFilter.VIDEOS),
    ALBUMS(SearchFilters.ALBUMS, OnlineSearchFilter.ALBUMS),
    ARTISTS(SearchFilters.ARTISTS, OnlineSearchFilter.ARTISTS),
    PLAYLISTS(SearchFilters.PLAYLISTS, OnlineSearchFilter.PLAYLISTS),
    FOLDERS(SearchFilters.FOLDERS, null),
    LIBRARY(SearchFilters.LIBRARY, OnlineSearchFilter.LIBRARY),
    ;

    companion object {
        /** The tab kept as [word]; All for anything else. */
        fun of(word: String): SearchFilter = entries.firstOrNull { it.word == word } ?: ALL

        /** The tabs that ask YouTube Music (offline, they are not shown). */
        val ONLINE_ONLY = setOf(SONGS, VIDEOS, ALBUMS, ARTISTS, PLAYLISTS, LIBRARY)
    }
}

/** What is searched for: the words typed, the tab chosen, and whether the words were searched for (not just typed). */
data class SearchInput(val query: String = "", val filter: SearchFilter = SearchFilter.ALL, val submitted: Boolean = false)

/** Where YouTube Music stands for the search page: there is a search in this build, a connection, an account signed in. */
data class OnlineSide(val available: Boolean = false, val connected: Boolean = true, val signedIn: Boolean = false) {
    /** YouTube Music can be asked now. */
    val usable: Boolean get() = available && connected
}

/**
 * What the search page shows above its list: the words it is for, how many results the phone has of each kind ([counts]), the
 * [filters] to show as tabs ([disabled]: offline, the ones that need YouTube Music), the tab whose results show ([shown]), whether
 * this is the list shown while typing ([typing]: no tabs) and whether the list has anything (else the page's own empty state).
 */
data class SearchSummary(
    val query: String,
    val counts: Map<SearchFilter, Int>,
    val online: Boolean = false,
    val filters: List<SearchFilter> = emptyList(),
    val disabled: Set<SearchFilter> = emptySet(),
    val shown: SearchFilter = SearchFilter.ALL,
    val typing: Boolean = false,
) {
    val total: Int get() = counts.values.sum()

    /** Whether there is anything to show: the phone's results, the YouTube Music part, or (typing) the suggestions to come. */
    val hasResults: Boolean get() = typing || total > 0 || online
}

/** The search page's words (the app's strings; a fixed set in tests). */
interface SearchText {
    /** A kind's heading over its results ("Songs", "Albums"), which is also its tab's label. */
    fun heading(filter: SearchFilter): String

    /** What the arrow over a kind's first results says, which shows them all: "See all 12 songs". */
    fun seeAll(filter: SearchFilter, count: Int): String

    val recentHeading: String
    val clearAll: String

    /** Shown in place of recent searches when there are none, or when they are not kept. */
    val recentsEmpty: String
    val recentsOff: String

    /** A recent result's kind: "Song", "Album". */
    fun kind(kind: SearchKind): String

    /** "Video", for a music video's line. */
    val videoWord: String

    /** Headings: "Top result", "On this phone", "Suggestions", "Browse". */
    val topHeading: String
    val phoneHeading: String
    val suggestionsHeading: String
    val browseHeading: String

    /** The Browse group's rows: Charts, Moods & genres, New releases. */
    fun browseLink(link: SearchLink): String

    /** What the arrow at a group's heading says (it switches to that group's tab). */
    fun showAll(heading: String): String

    /** Over the results while offline: "You're offline · showing music on this phone". */
    val offlineCaption: String

    /** Offline: the heading over the downloaded songs found. */
    val downloadedHeading: String get() = "Downloaded"

    /** Why YouTube Music's part has nothing: it failed, or the next page did (each with Try again). */
    val onlineFailed: String
    val moreFailed: String
    val retry: String

    /** A shelf card's More options' spoken label. */
    fun moreFor(title: String): String
}

/** The empty search page's Browse rows: pages of YouTube Music to look round. */
enum class SearchLink { CHARTS, MOODS, NEW_RELEASES }

/**
 * The search page's lists, built off the main thread:
 * - nothing typed: the recent searches, and the Browse group (Charts, Moods & genres, New releases)
 * - typing (YouTube Music there and the words not yet searched for): "On this phone" (the 3 best of the phone's songs, albums,
 *   artists and playlists), then "Suggestions": the words typed, the songs and pages YouTube Music suggests, then its other texts
 * - searched for: the results of the tab chosen. All (IA 4.18): the top result, On this phone (3), Songs (3), Videos (3), then
 *   Artists, Albums and Playlists as shelves, each heading with an arrow to its tab. A YouTube Music tab: its rows page by page, a spinner
 *   row while the next page comes. On this phone: every song, album, artist, folder and playlist found on the phone, by kind.
 *   Offline (or with no YouTube Music in the build) All is the phone's results, a few of each kind and an arrow to the rest, under the offline
 *   caption.
 *
 * Phone results: songs (title, artist, album), albums (name, artist), artists, folders (name, path) and playlists (name) that hold
 * every word typed, in any order, case and accents set aside ([TextMatch]). Within a kind, what starts with the words comes first,
 * then what has a word starting with them, then the rest, each in the library's order.
 *
 * The folded text of every song and group is worked out once per library ([index]), not on every key typed.
 */
class SearchLists(private val lists: LibraryLists, private val text: SearchText) {

    private var indexed: LibraryState.Ready? = null
    private var index: Index? = null

    private class Index(
        val songs: List<String>,
        val songTitles: List<String>,
        val albums: List<String>,
        val albumTitles: List<String>,
        val artists: List<String>,
        val folders: List<String>,
        val folderTitles: List<String>,
    )

    private fun index(library: LibraryState.Ready): Index {
        val known = index
        if (known != null && indexed === library) return known
        val made = Index(
            songs = library.songs.map { TextMatch.fold(TextMatch.searchText(it)) },
            songTitles = library.songs.map { TextMatch.fold(it.title) },
            albums = library.albums.map { TextMatch.fold("${it.title} ${it.subtitle.orEmpty()}") },
            albumTitles = library.albums.map { TextMatch.fold(it.title) },
            artists = library.artists.map { TextMatch.fold(it.title) },
            folders = library.folders.map { TextMatch.fold("${it.title} ${it.subtitle.orEmpty()}") },
            folderTitles = library.folders.map { TextMatch.fold(it.title) },
        )
        indexed = library
        index = made
        return made
    }

    /** Recent searches, newest first ([on]: whether new ones are kept), then the Browse group ([browse]: shown at all). */
    fun recents(entries: List<SearchEntry>, on: Boolean, revision: Long, browse: Boolean = false): ListModel {
        val items = ArrayList<LibraryItem>(entries.size + 8)
        if (entries.isEmpty()) {
            items += LibraryItem.Caption(if (on) text.recentsEmpty else text.recentsOff, HINT_ID, alone = true)
        } else {
            items += LibraryItem.SectionAction(text.recentHeading, text.clearAll, RECENT_HEADING_ID)
            for (entry in entries) items += LibraryItem.Recent(entry, recentLine(entry), recentId(entry), recentArt(entry))
            if (!on) {
                items += LibraryItem.End
                items += LibraryItem.Caption(text.recentsOff, HINT_ID)
            }
        }
        if (browse) {
            items += LibraryItem.Section(text.browseHeading, LibraryItem.sectionId(text.browseHeading, 0))
            for (link in SearchLink.entries) items += LibraryItem.Link(link.name, text.browseLink(link), linkId(link))
        }
        if (items.last() != LibraryItem.End && items.last() !is LibraryItem.Caption) items += LibraryItem.End
        return ListModel(revision, items, emptyList())
    }

    private fun recentLine(entry: SearchEntry): String? = when (val kind = entry.shownKind()) {
        SearchKind.QUERY -> null
        SearchKind.ARTIST, SearchKind.PLAYLIST -> text.kind(kind)
        else -> entry.subtitle?.takeIf { it.isNotBlank() }?.let { lists.text.join(text.kind(kind), it) } ?: text.kind(kind)
    }

    /** A recent result's picture: a YouTube Music song's or page's own (the phone's music and words have none). */
    private fun recentArt(entry: SearchEntry): String? = when (entry.kind) {
        SearchKind.TRACK, SearchKind.BROWSE -> entry.art?.artworkAt(ROW_ART_PX)
        else -> null
    }

    /** The phone's results for the words, ranked, by kind. */
    private class Local(
        val songs: List<Ranked<Song>>,
        val albums: List<Ranked<LibraryGroup>>,
        val artists: List<Ranked<LibraryGroup>>,
        val folders: List<Ranked<LibraryGroup>>,
        val playlists: List<Ranked<Playlist>>,
    ) {
        val total: Int get() = songs.size + albums.size + artists.size + folders.size + playlists.size
    }

    private class Ranked<T>(val value: T, val rank: Int)

    private fun local(query: String, library: LibraryState.Ready, playlists: List<Playlist>): Local {
        val words = TextMatch.words(query)
        val index = index(library)
        return Local(
            songs = ranked(library.songs, index.songs, index.songTitles, words),
            albums = ranked(library.albums, index.albums, index.albumTitles, words),
            artists = ranked(library.artists, index.artists, null, words),
            folders = ranked(library.folders, index.folders, index.folderTitles, words),
            playlists = ranked(playlists, playlists.map { TextMatch.fold(it.title) }, null, words),
        )
    }

    /**
     * What the page shows for [input]: while typing, the phone's best few and the [suggested] things; once searched for, the results
     * of the tab chosen ([online]: YouTube Music's part; [side]: whether it can be asked). With the counts and tabs the page needs.
     */
    fun results(
        input: SearchInput,
        library: LibraryState.Ready,
        playlists: List<Playlist>,
        revision: Long,
        online: OnlineResults = OnlineResults.Hidden,
        suggested: Suggested = Suggested.Hidden,
        side: OnlineSide = OnlineSide(),
        downloaded: List<Song> = emptyList(),
    ): Pair<ListModel, SearchSummary> {
        val found = local(input.query, library, playlists)
        val counts = mapOf(
            SearchFilter.SONGS to found.songs.size, SearchFilter.ALBUMS to found.albums.size, SearchFilter.ARTISTS to found.artists.size,
            SearchFilter.FOLDERS to found.folders.size, SearchFilter.PLAYLISTS to found.playlists.size,
        )
        if (!input.submitted && side.usable) {
            return typing(input, found, library, suggested, revision) to SearchSummary(input.query, counts, typing = true)
        }
        val filters = ArrayList<SearchFilter>()
        filters += SearchFilter.ALL
        filters += SearchFilter.PHONE
        // Offline the tabs that ask YouTube Music are not there: only what is on this phone is searched.
        if (side.usable) {
            filters += listOf(SearchFilter.SONGS, SearchFilter.VIDEOS, SearchFilter.ALBUMS, SearchFilter.ARTISTS, SearchFilter.PLAYLISTS)
        }
        if (found.folders.isNotEmpty()) filters += SearchFilter.FOLDERS
        if (side.usable && side.signedIn) filters += SearchFilter.LIBRARY
        val disabled = emptySet<SearchFilter>()
        val shown = input.filter.takeIf { it in filters } ?: SearchFilter.ALL
        val items = ArrayList<LibraryItem>()
        var songs: List<Song> = emptyList()
        var onlineSongs: List<Song> = emptyList()
        var showsOnline = false
        if (side.available && !side.connected) items += LibraryItem.Caption(text.offlineCaption, OFFLINE_CAPTION_ID)
        when {
            shown == SearchFilter.ALL && side.usable -> {
                val built = all(online, found, library, items)
                onlineSongs = built.first
                songs = built.second
                // YouTube Music finding nothing (and the phone neither) is no result: the page's empty state says so.
                showsOnline = online != OnlineResults.Hidden && items.isNotEmpty()
            }
            shown == SearchFilter.ALL || shown == SearchFilter.PHONE -> {
                // Offline: the downloaded songs that match, under their own heading after the phone's songs (they play like them).
                songs = phone(found, library, items, top = shown == SearchFilter.ALL) {
                    if (side.available && !side.connected) onlineSongs = downloadedFound(input.query, downloaded, items)
                }
            }
            shown == SearchFilter.FOLDERS -> kind(items, text.heading(SearchFilter.FOLDERS), found.folders.map { it.value }) { f, _ -> lists.folderRow(f) }
            else -> {
                onlineSongs = tab(online, items)
                showsOnline = online != OnlineResults.Hidden && items.isNotEmpty()
            }
        }
        // The offline caption alone is not a result: the page's empty state says nothing was found.
        if (items.size == 1 && items.first().id == OFFLINE_CAPTION_ID) items.clear()
        if (items.isNotEmpty() && items.last() != LibraryItem.End) items += LibraryItem.End
        val summary = SearchSummary(input.query, counts, online = showsOnline, filters, disabled, shown)
        return ListModel(revision, items, songs, onlineSongs = onlineSongs) to summary
    }

    /** While typing: the phone's best 3, then the words typed and what YouTube Music suggests. */
    private fun typing(input: SearchInput, found: Local, library: LibraryState.Ready, suggested: Suggested, revision: Long): ListModel {
        val items = ArrayList<LibraryItem>()
        val best = bestOf(found, TYPING_ROWS)
        if (best.isNotEmpty()) {
            items += LibraryItem.Section(text.phoneHeading, LibraryItem.sectionId(text.phoneHeading, 0))
            var index = 0
            for (value in best) items += localRow(value, library) { index++ }
        }
        items += LibraryItem.Section(text.suggestionsHeading, LibraryItem.sectionId(text.suggestionsHeading, 0))
        val query = input.query.trim()
        items += LibraryItem.Suggestion(query, suggestionId(query))
        var onlineSongs: List<Song> = emptyList()
        if (suggested is Suggested.Found) {
            onlineSongs = suggested.entities.mapNotNull(OnlineAnswer::songOf)
            var index = 0
            for (row in suggested.entities) items += onlineRow(row) { index++ }
            for (suggestion in suggested.texts) items += LibraryItem.Suggestion(suggestion, suggestionId(suggestion))
        }
        items += LibraryItem.End
        return ListModel(revision, items, best.filterIsInstance<Song>(), onlineSongs = onlineSongs)
    }

    /**
     * "All" with YouTube Music, into [items] (IA 4.18): the top result, then the phone's best 3 (On this phone), then Songs
     * and Videos (3 each), the artists, albums and playlists as shelves. While YouTube Music is asked (or failed) the phone's part
     * comes first, the spinner or the failure under it. The songs a tap plays: YouTube Music's, and the phone's.
     */
    private fun all(online: OnlineResults, found: Local, library: LibraryState.Ready, items: MutableList<LibraryItem>): Pair<List<Song>, List<Song>> {
        val onlineSongs = ArrayList<Song>()
        val best = bestOf(found, ALL_ROWS)
        fun phonePart() {
            if (best.isEmpty()) return
            items += if (found.total > best.size) {
                LibraryItem.SectionAction(text.phoneHeading, text.showAll(text.phoneHeading), LibraryItem.sectionId(text.phoneHeading, 1), SearchFilter.PHONE)
            } else {
                LibraryItem.Section(text.phoneHeading, LibraryItem.sectionId(text.phoneHeading, 1))
            }
            var index = 0
            for (value in best) items += localRow(value, library) { index++ }
        }
        when (online) {
            OnlineResults.Hidden, OnlineResults.Offline -> phonePart()
            OnlineResults.Loading -> {
                phonePart()
                items += LibraryItem.Spinner(SPINNER_ID)
            }
            is OnlineResults.Failed -> {
                phonePart()
                items += LibraryItem.Status(text.onlineFailed, text.retry, ONLINE_STATUS_ID)
            }
            is OnlineResults.Found -> {
                val answer = online.answer
                answer.top?.let { top ->
                    items += LibraryItem.Section(text.topHeading, LibraryItem.sectionId(text.topHeading, 0))
                    items += topRow(top)
                }
                phonePart()
                val seen = HashSet<String>()
                fun songGroup(filter: SearchFilter, found: List<Song>, pending: Boolean) {
                    val songs = found.filter { seen.add(it.videoId) }
                    if (songs.isEmpty() && !pending) return
                    items += showAllHeading(filter)
                    if (songs.isEmpty()) items += LibraryItem.Spinner(SPINNER_ID - 1 - filter.ordinal)
                    for (song in songs.take(ALL_ROWS)) {
                        items += LibraryItem.SongRow(song, onlineLine(song), onlineSongs.size, onlineId(song), online = true)
                        onlineSongs += song
                    }
                }
                songGroup(SearchFilter.SONGS, answer.songs, pending = false)
                songGroup(SearchFilter.VIDEOS, answer.videos, answer.videosPending)
                shelf(items, SearchFilter.ARTISTS, answer.artists, CardKind.CIRCLE)
                shelf(items, SearchFilter.ALBUMS, answer.albums, CardKind.SQUARE)
                shelf(items, SearchFilter.PLAYLISTS, answer.playlists, CardKind.SQUARE)
            }
        }
        return onlineSongs to best.filterIsInstance<Song>()
    }

    /** A YouTube Music tab into [items]: its rows as they come, page by page. The songs a tap plays. */
    private fun tab(online: OnlineResults, items: MutableList<LibraryItem>): List<Song> {
        when (online) {
            OnlineResults.Hidden, OnlineResults.Offline -> Unit
            OnlineResults.Loading -> items += LibraryItem.Spinner(SPINNER_ID)
            is OnlineResults.Failed -> items += LibraryItem.Status(text.onlineFailed, text.retry, ONLINE_STATUS_ID)
            is OnlineResults.Found -> {
                val answer = online.answer
                if (answer.rows.isEmpty()) return emptyList()
                var index = 0
                for (row in answer.rows) items += onlineRow(row) { index++ }
                when {
                    answer.moreFailed -> items += LibraryItem.Status(text.moreFailed, text.retry, MORE_STATUS_ID)
                    answer.continuation != null || answer.loadingMore -> items += LibraryItem.Spinner(MORE_SPINNER_ID)
                }
                return answer.rowSongs
            }
        }
        return emptyList()
    }

    /** The phone's results by kind into [items]: a few of each and an arrow to them all ([top]: All offline), or every one (On this phone). */
    private fun phone(
        found: Local,
        library: LibraryState.Ready,
        items: MutableList<LibraryItem>,
        top: Boolean,
        afterSongs: () -> Unit = {},
    ): List<Song> {
        val limit = if (top) TOP else Int.MAX_VALUE
        fun <T> group(filter: SearchFilter, values: List<T>, row: (T, Int) -> LibraryItem) {
            kind(items, text.heading(filter), values.take(limit), all = text.seeAll(filter, values.size).takeIf { values.size > limit }, row)
        }
        group(SearchFilter.SONGS, found.songs.map { it.value }) { song, i -> songRow(song, i) }
        afterSongs()
        group(SearchFilter.ALBUMS, found.albums.map { it.value }) { album, _ -> albumRow(album) }
        group(SearchFilter.ARTISTS, found.artists.map { it.value }) { artist, _ -> artistRow(artist) }
        group(SearchFilter.FOLDERS, found.folders.map { it.value }) { folder, _ -> lists.folderRow(folder) }
        group(SearchFilter.PLAYLISTS, found.playlists.map { it.value }) { playlist, _ -> playlistRow(playlist, library) }
        // A tap plays every song found, from the one tapped (the first few are the ones shown).
        return found.songs.map { it.value }
    }

    /** The downloaded songs whose title, artist or album hold every word of [query], into [items] under "Downloaded". */
    private fun downloadedFound(query: String, downloaded: List<Song>, items: MutableList<LibraryItem>): List<Song> {
        val words = TextMatch.words(query)
        if (words.isEmpty() || downloaded.isEmpty()) return emptyList()
        val found = downloaded.filter { TextMatch.matches(TextMatch.searchText(it), words) }
        kind(items, text.downloadedHeading, found) { song, i -> LibraryItem.SongRow(song, onlineLine(song), i, onlineId(song), online = true) }
        return found
    }

    /** [all]: what the arrow says that leads to every one of them (On this phone); null: these are all. */
    private fun <T> kind(items: MutableList<LibraryItem>, heading: String, values: List<T>, all: String? = null, row: (T, Int) -> LibraryItem) {
        if (values.isEmpty()) return
        val id = LibraryItem.sectionId(heading, 0)
        items += if (all == null) LibraryItem.Section(heading, id) else LibraryItem.SectionAction(heading, all, id, SearchFilter.PHONE)
        values.forEachIndexed { i, value -> items += row(value, i) }
    }

    /** The [count] best of the phone's results whatever their kind: by rank, then songs, albums, artists, playlists in that order. */
    private fun bestOf(found: Local, count: Int): List<Any> {
        val all: List<Ranked<out Any>> = found.songs + found.albums + found.artists + found.playlists
        return all.withIndex().sortedWith(compareBy({ it.value.rank }, { it.index })).take(count).map { it.value.value }
    }

    private fun localRow(value: Any, library: LibraryState.Ready, nextSong: () -> Int): LibraryItem = when (value) {
        is Song -> songRow(value, nextSong())
        is Playlist -> playlistRow(value, library)
        is LibraryGroup -> if (value.kind == GroupKind.ARTIST) artistRow(value) else albumRow(value)
        else -> error("not a result: $value")
    }

    /** A song of the phone; its line names the artist and the album, for it may be found by either. */
    private fun songRow(song: Song, index: Int) =
        LibraryItem.SongRow(song, lists.songSubtitle(song), index, LibraryItem.songId(song))

    private fun albumRow(album: LibraryGroup) =
        LibraryItem.GroupRow(album, lists.text.join(album.subtitle.orEmpty(), lists.text.songs(album.songCount)), LibraryItem.groupId(album.key))

    private fun artistRow(artist: LibraryGroup): LibraryItem.GroupRow {
        val t = lists.text
        val counts = if (artist.albumCount > 0) t.join(t.albums(artist.albumCount), t.songs(artist.songCount)) else t.songs(artist.songCount)
        return LibraryItem.GroupRow(artist, counts, LibraryItem.groupId(artist.key))
    }

    private fun playlistRow(playlist: Playlist, library: LibraryState.Ready): LibraryItem.PlaylistRow {
        val here = playlist.entries.mapNotNull { library.resolve(it.song) }
        val t = lists.text
        return LibraryItem.PlaylistRow(
            playlist.id, playlist.title, t.join(t.playlistWord, t.songs(playlist.entries.size)), lists.covers(playlist, here),
            LibraryItem.groupId(playlist.id), playlistId = playlist.id,
        )
    }

    /** A heading with an arrow, which switches to [filter]'s tab. */
    private fun showAllHeading(filter: SearchFilter): LibraryItem.SectionAction {
        val heading = text.heading(filter)
        return LibraryItem.SectionAction(heading, text.showAll(heading), LibraryItem.sectionId(heading, 0), filter)
    }

    /** All's albums, artists or playlists as a row of cards under their heading. */
    private fun shelf(items: MutableList<LibraryItem>, filter: SearchFilter, pages: List<BrowseItem>, kind: CardKind) {
        if (pages.isEmpty()) return
        items += showAllHeading(filter)
        val cards = pages.distinctBy { it.browseId }.map { page ->
            val art = page.thumbnailUrl.cardArtworkAt(CARD_ART_PX)
            ShelfCard(
                key = "card:${page.browseId}", kind = kind, title = page.title, subtitle = cardLine(page), art = art,
                target = CardTarget.Page(OnlineTarget.of(page.browseId, page.title, art)), moreDescription = text.moreFor(page.title),
            )
        }
        items += LibraryItem.Shelf("search:${filter.word}", cards, kind, LibraryItem.groupId("search-shelf:${filter.word}"))
    }

    /** The top result: a song (Play) or a page (its chevron), its picture asked at its 64dp. */
    private fun topRow(top: SearchResult): LibraryItem.TopResult {
        val song = OnlineAnswer.songOf(top)
        if (song == null) {
            val page = (top as SearchResult.Browse).item
            return LibraryItem.TopResult(page.title, typeLine(page), page.thumbnailUrl.artworkAt(TOP_ART_PX), song = null, page = page)
        }
        val kind = if (song.isVideo) text.videoWord else text.kind(SearchKind.TRACK)
        return LibraryItem.TopResult(song.title, lists.text.join(kind, song.artist), song.thumbnailUrl.artworkAt(TOP_ART_PX), song, page = null)
    }

    /** A YouTube Music result as a list row: a song (with [nextSong] its place among the list's songs) or a page. */
    private fun onlineRow(row: SearchResult, nextSong: () -> Int): LibraryItem {
        val song = OnlineAnswer.songOf(row)
        if (song == null) {
            val page = (row as SearchResult.Browse).item
            return LibraryItem.OnlineRow(page, typeLine(page), page.thumbnailUrl.artworkAt(ROW_ART_PX), pageId(page))
        }
        return LibraryItem.SongRow(song, onlineLine(song), nextSong(), onlineId(song), online = true)
    }

    private fun onlineLine(song: Song): String =
        if (song.isVideo) lists.text.join(text.videoWord, song.artist) else lists.songSubtitle(song)

    /** A page's line with its kind first, once: "Album · Lena Marsh · 2024" (YouTube's own dots made One UI's). */
    private fun typeLine(page: BrowseItem): String {
        val kind = when (page.type) {
            BrowseType.ALBUM -> text.kind(SearchKind.ALBUM)
            BrowseType.ARTIST -> text.kind(SearchKind.ARTIST)
            BrowseType.PLAYLIST -> text.kind(SearchKind.PLAYLIST)
            BrowseType.OTHER -> text.kind(SearchKind.BROWSE)
        }
        val parts = parts(page.subtitle)
        val rest = if (parts.firstOrNull().equals(kind, ignoreCase = true)) parts.drop(1) else parts
        return rest.fold(kind) { line, part -> lists.text.join(line, part) }
    }

    /** A card's line: YouTube's own, without the kind its heading already names. */
    private fun cardLine(page: BrowseItem): String {
        val parts = parts(page.subtitle)
        val kinds = setOf(text.kind(SearchKind.ALBUM), text.kind(SearchKind.ARTIST), text.kind(SearchKind.PLAYLIST))
        val rest = if (parts.size > 1 && parts.first() in kinds) parts.drop(1) else parts
        return rest.fold("") { line, part -> if (line.isEmpty()) part else lists.text.join(line, part) }
    }

    private fun parts(line: String): List<String> = line.split(YOUTUBE_DOT).map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * The items of [items] whose [folded] text holds every one of [words], best first: the whole query at the start of the name, then
     * a word of the name starting with the first word, then the rest. [names]: the folded names when they differ from [folded].
     */
    private fun <T> ranked(items: List<T>, folded: List<String>, names: List<String>?, words: List<String>): List<Ranked<T>> {
        if (words.isEmpty()) return emptyList()
        val whole = words.joinToString(" ")
        val first = words.first()
        val buckets = Array(3) { ArrayList<Ranked<T>>() }
        for (i in items.indices) {
            val haystack = folded[i]
            if (!words.all { it in haystack }) continue
            val name = names?.get(i) ?: haystack
            val rank = when {
                name.startsWith(whole) -> 0
                name.startsWith(first) || name.contains(" $first") -> 1
                else -> 2
            }
            buckets[rank] += Ranked(items[i], rank)
        }
        return buckets[0] + buckets[1] + buckets[2]
    }

    companion object {
        /** Results of each kind All shows offline. */
        const val TOP = 3

        /** Rows the typing state's "On this phone" shows, and All's groups. */
        const val TYPING_ROWS = 3
        const val ALL_ROWS = 3

        /** The top result's picture, asked at its 64dp. */
        const val TOP_ART_PX = 256

        private const val YOUTUBE_DOT = " • "

        private const val HINT_ID = -20L
        private const val RECENT_HEADING_ID = -21L
        const val OFFLINE_CAPTION_ID = -22L
        private const val ONLINE_STATUS_ID = -30L
        const val MORE_STATUS_ID = -31L
        private const val SPINNER_ID = -40L
        const val MORE_SPINNER_ID = -60L

        /** A YouTube Music result's row id: never the same as the phone's own row for a song. */
        fun onlineId(song: Song): Long = LibraryItem.groupId("online:${song.videoId}")

        fun pageId(page: BrowseItem): Long = LibraryItem.groupId("online-page:${page.browseId}")

        fun suggestionId(text: String): Long = LibraryItem.groupId("suggest:${text.lowercase()}")

        fun linkId(link: SearchLink): Long = LibraryItem.groupId("link:${link.name}")

        fun recentId(entry: SearchEntry): Long = LibraryItem.groupId("recent:${entry.kind}:${entry.key.lowercase()}")
    }
}
