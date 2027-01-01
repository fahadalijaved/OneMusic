package com.fahadali.onemusic.ui.library.list

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fahadali.onemusic.engine.library.AddResult
import com.fahadali.onemusic.engine.library.AlbumSort
import com.fahadali.onemusic.engine.library.ArtistCredit
import com.fahadali.onemusic.engine.library.ArtistSort
import com.fahadali.onemusic.engine.library.Favourite
import com.fahadali.onemusic.engine.library.FavouriteSort
import com.fahadali.onemusic.engine.library.FolderSort
import com.fahadali.onemusic.engine.library.GenreSort
import com.fahadali.onemusic.engine.library.GroupKind
import com.fahadali.onemusic.engine.library.LibraryGroup
import com.fahadali.onemusic.engine.library.LibraryGroups
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.engine.library.PlaylistEntry
import com.fahadali.onemusic.engine.library.PlaylistSort
import com.fahadali.onemusic.engine.library.PlaylistStore
import com.fahadali.onemusic.engine.library.TrackSort
import com.fahadali.onemusic.engine.library.resolve
import com.fahadali.onemusic.engine.library.sortOf
import com.fahadali.onemusic.engine.library.storeKey
import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.client.BulkQueueResult
import com.fahadali.onemusic.engine.playback.client.QueueAddResult
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.settings.BooleanKey
import com.fahadali.onemusic.engine.settings.ChoiceKey
import com.fahadali.onemusic.engine.settings.FavouriteFilters
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.stats.StoredBucket
import com.fahadali.onemusic.ui.library.LibrarySource
import com.fahadali.onemusic.ui.library.SongPages
import com.fahadali.onemusic.ui.library.UserLists
import com.fahadali.onemusic.engine.search.SearchEntry
import com.fahadali.onemusic.engine.search.SearchKind
import com.fahadali.onemusic.engine.search.toSong
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.download.DownloadCollection
import com.fahadali.onemusic.ui.downloads.DownloadMarks
import com.fahadali.onemusic.engine.playback.stream.YouTubeUris
import com.fahadali.onemusic.engine.youtube.model.BrowseItem
import com.fahadali.onemusic.ui.search.OnlineResults
import com.fahadali.onemusic.ui.search.OnlineSearch
import com.fahadali.onemusic.ui.search.OnlineSide
import com.fahadali.onemusic.ui.search.OnlineSongSearch
import com.fahadali.onemusic.ui.search.SearchFilter
import com.fahadali.onemusic.ui.search.SearchInput
import com.fahadali.onemusic.ui.search.SearchLists
import com.fahadali.onemusic.ui.search.SearchRecents
import com.fahadali.onemusic.ui.search.SearchSummary
import com.fahadali.onemusic.ui.search.SearchText
import com.fahadali.onemusic.ui.search.Suggested
import com.fahadali.onemusic.ui.youtube.OnlineShelves
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * What a library list is of: one of the main screen's library tabs, an album, artist or folder ([OfGroup]), one of the user's
 * playlists ([OfPlaylist]) or a smart playlist ([OfSmart]). Pages are opened by a key ([of]).
 */
sealed interface ListTarget {
    enum class Tab { TRACKS, ALBUMS, ARTISTS, FOLDERS, GENRES, COMPOSERS, FAVOURITES, PLAYLISTS }

    data class OfTab(val tab: Tab) : ListTarget

    data class OfGroup(val key: String) : ListTarget

    /** The albums of the artist [key] on this phone: the second tab of their page, whose first is [OfGroup]. */
    data class OfArtistAlbums(val key: String) : ListTarget

    data class OfPlaylist(val id: String) : ListTarget

    data class OfSmart(val list: SmartList) : ListTarget

    /** The search page: recent searches, or what the words typed find ([LibraryListViewModel.setQuery]). */
    data object OfSearch : ListTarget

    /** Whether the list shows nothing without the music permission (the phone's own files). */
    val needsAccess: Boolean
        get() = this is OfGroup || this is OfArtistAlbums || (this is OfTab && tab in LOCAL_TABS)

    companion object {
        private val LOCAL_TABS = setOf(Tab.TRACKS, Tab.ALBUMS, Tab.ARTISTS, Tab.FOLDERS, Tab.GENRES, Tab.COMPOSERS)

        /** The page a key opens: a library group key, a playlist id or a smart playlist's key. */
        fun of(key: String): ListTarget {
            val smart = SmartList.byKey(key)
            return when {
                key.startsWith(PlaylistStore.ID_PREFIX) -> OfPlaylist(key)
                smart != null -> OfSmart(smart)
                else -> OfGroup(key)
            }
        }
    }
}

/** How a detail page's header shows its picture; NONE: the page has no header, only its name in the bar. */
enum class PageArt { COVER, CIRCLE, NONE }

/**
 * What a detail page says over its list: the name, the artist under an album's (which opens the artist's page: [subtitleKey]), one small
 * [line] (an album's year and length, how many songs a playlist has) and the picture ([arts]: one, or none).
 */
data class PageInfo(
    val title: String,
    val subtitle: String?,
    val subtitleKey: String?,
    val arts: List<String>,
    val art: PageArt,
    val line: String? = null,
    /** [line] as TalkBack reads it, where that is not as it is written. */
    val lineSpoken: String? = line,
) {
    companion object {
        /** A page with its name in the bar only, and [line] under it there. */
        fun named(title: String, line: String? = null) = PageInfo(title, null, null, emptyList(), PageArt.NONE, line)
    }
}

/** What a library page shows. */
sealed interface ListUi {
    /** The music permission is not known to be given (the page shows its Allow state). */
    data object Waiting : ListUi

    /** The library is being read for the first time: a spinner. */
    data object Loading : ListUi

    /** The album, artist, folder or playlist of a detail page is no longer there. */
    data object Gone : ListUi

    /**
     * The list ([ListModel.isEmpty]: the page's empty state). [group]: the detail page's album, artist or folder; [page]: a detail
     * page's header; [playlist]: the playlist page's playlist.
     */
    data class Ready(
        val model: ListModel,
        val group: LibraryGroup? = null,
        val page: PageInfo? = null,
        val playlist: Playlist? = null,
        /** The search page: what the results are for and how many of each kind there are. */
        val search: SearchSummary? = null,
    ) : ListUi
}

/** What the library pages ask of playback (the app's [com.fahadali.onemusic.engine.playback.client.PlaybackActions]; a fake in tests). */
interface ListPlayback {
    /** A song tapped in [songs] at [index], as "When you tap a song" says. */
    suspend fun play(songs: List<Song>, index: Int, source: QueueSource): QueueAddResult

    /** All of [songs], from [start], shuffled or in order. */
    suspend fun playAll(songs: List<Song>, start: Int, shuffle: Boolean, source: QueueSource): Boolean

    suspend fun addToQueue(song: Song, next: Boolean, source: QueueSource): QueueAddResult

    suspend fun addAllToQueue(songs: List<Song>, next: Boolean, source: QueueSource): BulkQueueResult
}

/**
 * A library list page's state and actions: a tab of the main screen or a detail page ([target]), and its selection mode.
 *
 * Nothing of the phone's own music is read until the page says the music permission is there ([setAccess]); the favourites and
 * playlists need no permission (songs no longer on the phone, or not readable, are listed greyed). Every change of the library, the
 * stores or the sort builds the whole list again on [compute] ([LibraryLists]): sorted, sectioned, its texts written, its index worked
 * out, so the page only hands the result to its list. The newest build wins; a build under way is dropped when another starts.
 *
 * Selection ([selection]) is by row id and lives in the page's saved state. Actions on it resolve the rows to their songs (an album
 * row to its tracks, a playlist to its songs on the phone) in list order.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryListViewModel(
    val target: ListTarget,
    private val source: LibrarySource,
    private val settings: SettingsStore,
    private val lists: () -> LibraryLists,
    private val playback: ListPlayback,
    /** The queue's name for songs played from this page: the tab's name (null), or the page's title. */
    private val sourceTitle: (String?) -> String,
    private val userLists: UserLists? = null,
    val selection: SelectionState = SelectionState(),
    private val compute: CoroutineDispatcher = Dispatchers.Default,
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
    /** The search page's recent searches and words ([ListTarget.OfSearch] only). */
    private val recents: SearchRecents? = null,
    private val searchText: (() -> SearchText)? = null,
    /** The search page's YouTube Music section; none, no section. */
    private val onlineSearch: OnlineSongSearch? = null,
    /** Whether the phone has a connection (the YouTube Music part says so when not). */
    private val online: Flow<Boolean> = flowOf(true),
    /** Whether a YouTube Music account is signed in (the search page's Your library tab). */
    private val signedIn: Flow<Boolean> = flowOf(false),
    /** The account's liked songs and playlists (Favourites and Playlists show them; nothing is copied). */
    private val pulled: Flow<PulledLibrary> = flowOf(PulledLibrary()),
    /** Takes the like off a song liked on the account (its heart on the Favourites tab); optimistic, put back if refused. */
    private val unlike: (Song) -> Unit = {},
    /** Whether a YouTube Music song is kept on the phone (it plays offline). */
    private val cached: (String) -> Boolean = { false },
    /** Pulls the account's library again (pull to refresh). */
    private val syncPulled: () -> Unit = {},
    /** The downloaded songs, newest first (the Playlists tab's smart Downloaded list). */
    private val downloaded: Flow<List<Song>> = flowOf(emptyList()),
    /**
     * What plays offline: the YouTube Music songs downloaded or whole in the song cache, and the albums and playlists downloaded
     * whole (by browse id). Read only while offline, to dim what does not play.
     */
    private val offlineReady: Flow<Set<String>> = flowOf(emptySet()),
    /** The songs whole in the song cache and not downloaded (the Downloaded smart list's "Also ready offline"). */
    private val alsoReady: Flow<List<Song>> = flowOf(emptyList()),
    private val alsoText: com.fahadali.onemusic.ui.downloads.AlsoReadyText = object : com.fahadali.onemusic.ui.downloads.AlsoReadyText {},
) : ViewModel() {

    /** The page's sort and view, as stored. */
    data class Prefs(val sort: String, val reversed: Boolean, val grid: Boolean, val filter: String = FavouriteFilters.ALL) {
        /** What the list's order and view are built from ([ListModel.layoutKey]). */
        val layoutKey: String get() = "$sort|$reversed|$grid|$filter"
    }

    /** Search: what the rows on screen are for (the words, whether they are being typed, the tab); kept through a fold. */
    var shownKey: Triple<String, Boolean, com.fahadali.onemusic.ui.search.SearchFilter>? = null

    sealed interface Event {
        /** Playback could not be reached. */
        data object PlayFailed : Event

        /** A song went into the queue; [moved]: it was already coming up and moved. */
        data class Queued(val moved: Boolean) : Event

        /** Songs went into the queue together. */
        data class QueuedMany(val result: BulkQueueResult) : Event

        /** The folder at [path] was hidden (its snackbar offers Undo). */
        data class FolderHidden(val path: String) : Event

        /** One song in ([on]) or out of the favourites. */
        data class FavouriteToggled(val on: Boolean) : Event

        /** [count] songs went into the favourites ([asked] were selected). */
        data class FavouritesAdded(val count: Int, val asked: Int) : Event

        /** Favourites taken out (the snackbar offers Undo). */
        data class FavouritesRemoved(val removed: List<IndexedValue<Favourite>>) : Event

        /** Songs taken out of the playlist [id] (Undo). */
        data class EntriesRemoved(val id: String, val removed: List<IndexedValue<PlaylistEntry>>) : Event

        /** Playlists deleted (Undo). */
        data class PlaylistsDeleted(val removed: List<IndexedValue<Playlist>>) : Event

        /** A new playlist [id] was made. */
        data class PlaylistCreated(val id: String) : Event

        /** Pick a playlist for the songs [songIds] ([Song.videoId]): the Add to playlist page. */
        data class AddToPlaylist(val songs: List<Song>) : Event

        /** Delete the files of [songs] from the phone (the system asks first). */
        data class Delete(val songs: List<Song>) : Event

        /** Share the files of [songs]. */
        data class Share(val songs: List<Song>) : Event

        /** Download the YouTube Music songs of [songs] (as [collection]'s when given). */
        data class Download(
            val songs: List<Song>,
            val collection: com.fahadali.onemusic.engine.download.DownloadCollection? = null,
        ) : Event

        /** Remove the downloads of [ids] (asked first). */
        data class RemoveDownloads(val ids: Set<String>) : Event

        /** A song no longer on the phone was tapped. */
        data object NotOnPhone : Event

        /** A YouTube Music song or playlist that needs the internet was tapped offline. */
        data object NotAvailableOffline : Event

        /** A like of the account's was taken off (its heart on the Favourites tab). */
        data object Unliked : Event

        /** The account's likes show from the kept copy (a cold start, or offline): they cannot be changed until the pull lands. */
        data object LibraryNotReady : Event

        /** A store's file could not be written (made by a newer version of the app). */
        data object NotSaved : Event
    }

    private val access = MutableStateFlow(!target.needsAccess)
    private val smartTick = MutableStateFlow(0)
    private val events = Channel<Event>(Channel.BUFFERED)
    private var revision = 0L
    private val built: LibraryLists by lazy(lists)

    /** One-off things to tell the user. */
    val eventFlow: Flow<Event> = events.receiveAsFlow()

    /** What the stores hold, as far as this page needs them. */
    private data class Kept(
        val favourites: List<Favourite>?,
        val playlists: List<Playlist>?,
        val tick: Int,
        val input: SearchInput? = null,
        val recents: List<SearchEntry> = emptyList(),
        val recentsOn: Boolean = true,
        val onlineResults: OnlineResults = OnlineResults.Hidden,
        val suggested: Suggested = Suggested.Hidden,
        val side: OnlineSide = OnlineSide(),
        val pulled: PulledLibrary = PulledLibrary(),
        val downloaded: List<Song> = emptyList(),
        val alsoReady: List<Song> = emptyList(),
        val alsoReadyOpen: Boolean = false,
    )

    /** Offline: what plays ([ready]: video ids and downloaded album and playlist ids). Online: nothing is dimmed. */
    private data class Offline(val offline: Boolean = false, val ready: Set<String> = emptySet()) {
        fun unavailable(song: Song): Boolean = offline && song.isOnline() && song.videoId !in ready
    }

    /** The Downloaded smart list's "Also ready offline" group is open. */
    private val alsoReadyOpen = MutableStateFlow(false)

    /** The account's library as last built into the list. */
    @Volatile
    private var lastPulled = PulledLibrary()

    // The search page opens on the tab chosen last.
    private val searchInput = MutableStateFlow(
        SearchInput(filter = if (target == ListTarget.OfSearch) SearchFilter.of(settings[Keys.SEARCH_FILTER]) else SearchFilter.ALL),
    )
    private val onlineRetries = MutableStateFlow(0)
    private val onlineMore = MutableStateFlow(0)

    /** What the search page searches for now (as typed; the list follows a moment later). */
    val search: StateFlow<SearchInput> get() = searchInput

    private val searchLists: SearchLists by lazy { SearchLists(built, checkNotNull(searchText) { "no search words" }()) }

    /** What a page's songs are filtered by ([setFilter]). */
    private val filter = MutableStateFlow("")
    val filterNow: String get() = filter.value

    private data class Inputs(val library: LibraryState, val prefs: Prefs, val kept: Kept, val off: Offline)

    val ui: StateFlow<ListUi> = access
        .flatMapLatest { allowed ->
            if (!allowed) flowOf(ListUi.Waiting)
            else combine(source.state, prefs(), kept(), offlineState()) { library, prefs, kept, off -> Inputs(library, prefs, kept, off) }
                .transformLatest { (library, prefs, kept, off) ->
                    when {
                        // The search page shows its recent searches while the library is still being read.
                        library == LibraryState.Loading && target != ListTarget.OfSearch -> emit(ListUi.Loading)
                        library == LibraryState.NoAccess && target.needsAccess -> {
                            // The page was told the permission is there but the library was read without it: read again, and if
                            // nothing comes of it, show the page as empty rather than a spinner that never ends.
                            emit(ListUi.Loading)
                            source.refresh()
                            delay(NO_ACCESS_WAIT_MS)
                            emit(ListUi.Ready(ListModel.EMPTY))
                        }
                        else -> {
                            val ready = library as? LibraryState.Ready ?: EMPTY_LIBRARY
                            val built = build(ready, prefs, kept, off)
                            if (built is ListUi.Ready) emit(built.copy(model = built.model.withLayout(prefs.layoutKey)))
                            else if (built != null) emit(built)
                        }
                    }
                }.flowOn(compute)
        }
        .combine(filter) { ui, words ->
            if (words.isBlank() || ui !is ListUi.Ready) ui
            else ui.copy(model = ui.model.matching(words, ui.model.revision, LibraryItem.Caption(built.text.nothingMatches, NOTHING_ID)))
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ListUi.Waiting)

    /** A page's songs are filtered by [words] (title or artist); blank: all of them. */
    fun setFilter(words: String) {
        filter.value = words
    }

    init {
        if (userLists != null && usesStores) viewModelScope.launch(compute) { userLists.load() }
        if (recents != null && target == ListTarget.OfSearch) viewModelScope.launch(compute) { recents.load() }
        // Rows that went away (deleted, removed, filtered out) leave the selection.
        viewModelScope.launch { ui.collect { (it as? ListUi.Ready)?.let { ready -> selection.retain(ready.model.selectableIds) } } }
    }

    private val usesStores: Boolean
        get() = target is ListTarget.OfPlaylist || target == ListTarget.OfTab(ListTarget.Tab.FAVOURITES) ||
            target == ListTarget.OfTab(ListTarget.Tab.PLAYLISTS) || target == ListTarget.OfSearch

    /** The list on screen now, if any. */
    val model: ListModel? get() = (ui.value as? ListUi.Ready)?.model

    private val ready: ListUi.Ready? get() = ui.value as? ListUi.Ready

    /** Whether the phone's music may be read; until it is, a page of the phone's music shows nothing of it. */
    fun setAccess(allowed: Boolean) {
        access.value = allowed || !target.needsAccess
    }

    /** The listening history may have grown: the smart playlists are worked out again (the Playlists tab coming back). */
    fun refreshSmart() {
        if (target == ListTarget.OfTab(ListTarget.Tab.PLAYLISTS) || target is ListTarget.OfSmart) smartTick.value++
    }

    private fun kept(): Flow<Kept> {
        val lists = userLists
        return when {
            target == ListTarget.OfSearch -> searchInputs(lists)
            lists == null -> flowOf(Kept(null, null, 0))
            target == ListTarget.OfTab(ListTarget.Tab.FAVOURITES) ->
                combine(lists.favourites, pulled.distinctUntilChanged()) { favourites, account ->
                    lastPulled = account
                    Kept(favourites, null, 0, pulled = account)
                }
            target == ListTarget.OfTab(ListTarget.Tab.PLAYLISTS) ->
                combine(lists.playlists, smartTick, pulled.distinctUntilChanged(), downloaded.distinctUntilChanged()) { playlists, tick, account, down ->
                    lastPulled = account
                    Kept(null, playlists, tick, pulled = account, downloaded = down)
                }
            target == ListTarget.OfTab(ListTarget.Tab.ALBUMS) || target == ListTarget.OfTab(ListTarget.Tab.ARTISTS) ->
                pulled.distinctUntilChanged().map { account ->
                    lastPulled = account
                    Kept(null, null, 0, pulled = account)
                }
            target is ListTarget.OfPlaylist -> lists.playlists.map { Kept(null, it, 0) }
            target == ListTarget.OfSmart(SmartList.DOWNLOADED) ->
                combine(smartTick, downloaded.distinctUntilChanged(), alsoReady.distinctUntilChanged(), alsoReadyOpen) { tick, down, also, open ->
                    Kept(null, null, tick, downloaded = down, alsoReady = also, alsoReadyOpen = open)
                }
            target is ListTarget.OfSmart -> smartTick.map { Kept(null, null, it) }
            else -> flowOf(Kept(null, null, 0))
        }
    }

    /**
     * The search page's words (a moment after the last key, at once when cleared), tab and whether they were searched for, the recent
     * searches and playlists; with YouTube Music, its results, its suggestions while typing, and where it stands (connection, account).
     */
    @OptIn(FlowPreview::class)
    private fun searchInputs(lists: UserLists?): Flow<Kept> {
        val query = searchInput.map { it.query.trim() }.distinctUntilChanged()
            .debounce { if (it.isEmpty()) 0L else SEARCH_SETTLE_MS }
        val choice = searchInput.map { it.filter to it.submitted }.distinctUntilChanged()
        val entries = recents?.entries ?: flowOf(emptyList())
        val on = recents?.enabled ?: flowOf(false)
        val playlists = lists?.playlists?.map { it.orEmpty() } ?: flowOf(emptyList())
        val local = combine(query, choice, entries, on, playlists) { q, (f, submitted), e, enabled, p ->
            Kept(null, p, 0, SearchInput(q, f, submitted), e, enabled)
        }
        val search = onlineSearch ?: return local
        val connected = online.distinctUntilChanged()
        val account = signedIn.distinctUntilChanged()
        // YouTube Music follows the words as typed (its suggestions) and as searched for (its results): its own pauses.
        val onlineResults = OnlineSearch.results(searchInput, connected, account, onlineRetries, onlineMore, search)
        val suggested = OnlineSearch.suggestions(searchInput, connected, search)
        val side = combine(connected, account) { c, a -> OnlineSide(available = true, connected = c, signedIn = a) }
        // Offline, the downloaded songs are searched as well as the phone's own (they play with no connection).
        val down = connected.flatMapLatest { on -> if (on) flowOf(emptyList()) else downloaded.distinctUntilChanged() }
        return combine(local, onlineResults, suggested, side, down) { kept, results, suggestions, where, d ->
            kept.copy(onlineResults = results, suggested = suggestions, side = where, downloaded = d)
        }
    }

    /** YouTube Music's Try again: its results asked for again, or (the next page failed) the next page. */
    fun retryOnline(more: Boolean = false) {
        if (more) onlineMore.value++ else onlineRetries.value++
    }

    /** The end of a YouTube Music tab's rows came into view: its next page. */
    fun loadMoreOnline() {
        onlineMore.value++
    }

    /**
     * Whether the phone is offline and, then, what plays: only for the pages that dim what does not (Favourites, Playlists, a
     * playlist's page), so the others never build again for it.
     */
    private fun offlineState(): Flow<Offline> {
        val dims = target == ListTarget.OfTab(ListTarget.Tab.FAVOURITES) || target == ListTarget.OfTab(ListTarget.Tab.PLAYLISTS) ||
            target is ListTarget.OfPlaylist || target is ListTarget.OfSmart
        if (!dims) return flowOf(Offline())
        return online.distinctUntilChanged().flatMapLatest { on ->
            if (on) flowOf(Offline()) else offlineReady.map { Offline(true, it) }
        }.distinctUntilChanged()
    }

    /** Opens or closes the Downloaded smart list's "Also ready offline" group. */
    fun toggleAlsoReady() {
        alsoReadyOpen.value = !alsoReadyOpen.value
    }

    /** The songs of the Downloaded smart list's "Also ready offline" group (its Download all). */
    fun alsoReadySongs(): List<Song> = model?.onlineSongs.orEmpty()

    /** The phone's artists and the account's together; one that is on the phone is listed once, as the phone's. */
    private fun withAccount(here: List<LibraryGroup>, account: List<LibraryGroup>): List<LibraryGroup> {
        if (account.isEmpty()) return here
        val names = here.mapTo(HashSet()) { it.title.lowercase() }
        return here + account.filter { it.title.lowercase() !in names }
    }

    /** How many folders are right inside [folder] in the tree. */
    private fun foldersIn(folder: LibraryGroup, library: LibraryState.Ready): Int =
        folder.path?.let { LibraryGroups.childFolders(it, library.folderTree).size } ?: 0

    /** The list; null while a store this page shows has not been read yet. */
    private suspend fun build(library: LibraryState.Ready, prefs: Prefs, kept: Kept, off: Offline = Offline()): ListUi? {
        val rev = ++revision
        val lists = built
        return when (val target = target) {
            is ListTarget.OfTab -> when (target.tab) {
                ListTarget.Tab.TRACKS -> ListUi.Ready(lists.tracks(library.songs, sortOf<TrackSort>(prefs.sort), prefs.reversed, rev))
                ListTarget.Tab.ALBUMS -> ListUi.Ready(
                    lists.albums(library.albums + kept.pulled.albums, sortOf<AlbumSort>(prefs.sort), prefs.reversed, prefs.grid, library::songsOf, rev),
                )
                ListTarget.Tab.ARTISTS -> ListUi.Ready(
                    lists.artists(withAccount(library.artists, kept.pulled.artists), sortOf<ArtistSort>(prefs.sort), prefs.reversed, prefs.grid, library::songsOf, rev),
                )
                ListTarget.Tab.FOLDERS -> ListUi.Ready(
                    lists.folders(
                        if (prefs.grid) LibraryGroups.topFolders(library.folderTree) else library.folders,
                        sortOf<FolderSort>(prefs.sort), prefs.reversed, library::songsOf, rev,
                        inside = if (prefs.grid) { folder -> foldersIn(folder, library) } else null,
                    ),
                )
                ListTarget.Tab.GENRES -> ListUi.Ready(
                    lists.genres(library.genres, sortOf<GenreSort>(prefs.sort), prefs.reversed, library::songsOf, rev),
                )
                ListTarget.Tab.COMPOSERS -> ListUi.Ready(
                    lists.genres(library.composers, sortOf<GenreSort>(prefs.sort), prefs.reversed, library::songsOf, rev),
                )
                ListTarget.Tab.FAVOURITES -> {
                    val favourites = kept.favourites ?: return null
                    val resolved = favourites.map { it to library.resolve(it.song) }
                    val account = kept.pulled
                    // Signed out the account has no likes here, and the YouTube Music filter is not offered: all shows.
                    val filter = if (prefs.filter == FavouriteFilters.YOUTUBE && !account.signedIn) FavouriteFilters.ALL else prefs.filter
                    val offline = off.offline || !account.connected
                    val model = lists.favourites(
                        resolved, sortOf<FavouriteSort>(prefs.sort), filter, rev, account.likes,
                        unavailable = { song -> offline && song.isOnline() && song.videoId !in off.ready && !cached(song.videoId) },
                        offline = offline,
                    )
                    ListUi.Ready(withDownload(model, DownloadCollection.FAVORITES_ID))
                }
                ListTarget.Tab.PLAYLISTS -> {
                    val playlists = kept.playlists ?: return null
                    val history = userLists?.listening().orEmpty()
                    val smart = listOf(
                        LibraryLists.Smart(SmartList.RECENTLY_ADDED, SmartList.recentlyAdded(library, nowSeconds())),
                        LibraryLists.Smart(SmartList.MOST_PLAYED, SmartList.fromListening(SmartList.MOST_PLAYED, history, library)),
                        LibraryLists.Smart(SmartList.RECENTLY_PLAYED, SmartList.fromListening(SmartList.RECENTLY_PLAYED, history, library)),
                        LibraryLists.Smart(SmartList.DOWNLOADED, kept.downloaded),
                    )
                    val account = kept.pulled
                    ListUi.Ready(
                        lists.playlists(
                            playlists, sortOf<PlaylistSort>(prefs.sort), smart, { p -> songsOf(p, library) }, rev,
                            online = account.playlists, offline = !account.connected,
                            downloaded = { id -> id in off.ready },
                        ),
                    )
                }
            }
            is ListTarget.OfGroup -> {
                val group = library.group(target.key) ?: return ListUi.Gone
                val songs = library.songsOf(group)
                when (group.kind) {
                    GroupKind.ALBUM -> {
                        val artist = group.subtitle.orEmpty()
                        val moreBy = library.albums.filter { it.subtitle.equals(artist, ignoreCase = true) }
                        val artistKey = artist.takeIf { it.isNotBlank() }?.let(LibraryGroups::artistKey)?.takeIf { library.group(it) != null }
                        ListUi.Ready(
                            lists.albumPage(group, songs, moreBy, rev), group,
                            PageInfo(
                                group.title, group.subtitle, artistKey, listOfNotNull(group.artUri), PageArt.COVER,
                                line = lists.albumInfo(group, songs), lineSpoken = lists.albumInfoSpoken(group, songs),
                            ),
                        )
                    }
                    GroupKind.ARTIST -> {
                        val own = songs.groupBy(LibraryGroups::albumKeyOf)
                        val albums = own.mapNotNull { (key, theirs) ->
                            val album = key?.let(library::group) ?: return@mapNotNull null
                            val ids = theirs.mapTo(HashSet()) { it.videoId }
                            album to library.songsOf(album).filter { it.videoId in ids }
                        }
                        ListUi.Ready(lists.artistPage(albums, own[null].orEmpty(), rev), group, PageInfo.named(group.title))
                    }
                    GroupKind.GENRE, GroupKind.COMPOSER ->
                        ListUi.Ready(lists.page(pageSort(prefs).apply(songs) { it }, revision = rev), group, PageInfo.named(group.title))
                    GroupKind.FOLDER -> {
                        val path = group.path.orEmpty()
                        // A folder that only holds others is there as a tree only: so are its folders.
                        val own = songs.filter { LibraryGroups.directoryOf(it) == path }
                        val tree = settings[Keys.FOLDERS_AS_TREE] || own.isEmpty()
                        val folders = LibraryGroups.childFolders(path, if (tree) library.folderTree else library.folders)
                        val below = if (tree) library.folderTree.firstOrNull { it.key == group.key }?.let(library::songsOf).orEmpty() else emptyList()
                        val inside: ((LibraryGroup) -> Int)? = if (tree) { folder -> foldersIn(folder, library) } else null
                        val way = if (tree) lists.wayTo(group, library.folderTree) else null
                        ListUi.Ready(
                            lists.page(pageSort(prefs).apply(own) { it }, folders, rev, below = below, inside = inside, way = way), group,
                            PageInfo.named(group.title),
                        )
                    }
                }
            }
            is ListTarget.OfArtistAlbums -> {
                val artist = library.group(target.key) ?: return ListUi.Gone
                val albums = library.songsOf(artist).mapNotNull(LibraryGroups::albumKeyOf).distinct().mapNotNull(library::group)
                ListUi.Ready(lists.artistAlbums(albums, sortOf<AlbumSort>(prefs.sort), rev), artist)
            }
            is ListTarget.OfPlaylist -> {
                val playlists = kept.playlists ?: return null
                val playlist = playlists.firstOrNull { it.id == target.id } ?: return ListUi.Gone
                val places = pageSort(prefs).apply(playlist.entries.map { it to library.resolve(it.song) }) { it.second }
                val resolved = places.map { it.second }
                ListUi.Ready(
                    withDownload(lists.playlistPage(playlist.copy(entries = places.map { it.first }), resolved, rev, off::unavailable), DownloadMarks.localPlaylistId(playlist.id)), null,
                    PageInfo(
                        playlist.title, null, null, lists.covers(playlist, resolved.filterNotNull()).take(1), PageArt.COVER, line = lists.text.songs(playlist.entries.size),
                    ),
                    playlist,
                )
            }
            ListTarget.OfSearch -> {
                val input = kept.input ?: return null
                if (input.query.isEmpty()) {
                    val browse = onlineSearch != null
                    ListUi.Ready(searchLists.recents(kept.recents, kept.recentsOn, rev, browse), search = SearchSummary("", emptyMap()))
                } else {
                    val (model, summary) = searchLists.results(
                        input, library, kept.playlists.orEmpty(), rev, kept.onlineResults, kept.suggested, kept.side,
                        downloaded = kept.downloaded,
                    )
                    ListUi.Ready(model, search = summary)
                }
            }
            is ListTarget.OfSmart -> {
                val history = userLists?.listening().orEmpty()
                val songs = when (target.list) {
                    SmartList.RECENTLY_ADDED -> SmartList.recentlyAdded(library, nowSeconds())
                    SmartList.DOWNLOADED -> kept.downloaded
                    else -> SmartList.fromListening(target.list, history, library)
                }.let { all -> pageSort(prefs).apply(all) { it } }
                val title = lists.text.smartTitle(target.list)
                // Recently played goes by day: today's songs, yesterday's, and so on back.
                val played = if (target.list == SmartList.RECENTLY_PLAYED) SmartList.lastPlayed(history) else emptyMap()
                val zone = ZoneId.systemDefault()
                val today = Instant.ofEpochSecond(nowSeconds()).atZone(zone).toLocalDate()
                val cards = if (target.list == SmartList.MOST_PLAYED) topCards(history, library) else emptyList()
                var model = lists.smartPage(songs, rev, off::unavailable, cards) { song ->
                    played[song.videoId]?.takeIf { it > 0 }?.let { lists.text.day(Instant.ofEpochMilli(it).atZone(zone).toLocalDate(), today) }
                }
                if (target.list == SmartList.DOWNLOADED && kept.alsoReady.isNotEmpty()) {
                    // Songs whole in the song cache play offline too: listed apart, after the downloads.
                    val group = com.fahadali.onemusic.ui.downloads.AlsoReady.items(kept.alsoReady, kept.alsoReadyOpen, alsoText)
                    val items = model.items.filter { it != LibraryItem.End } + group + LibraryItem.End
                    model = ListModel(model.revision, items, model.songs, onlineSongs = kept.alsoReady)
                }
                ListUi.Ready(model, null, PageInfo.named(title, line = lists.text.songs(songs.size)))
            }
        }
    }

    /** Most played's two cards: the artist played most, then the album, each opened through a song of theirs. */
    private fun topCards(history: List<StoredBucket>, library: LibraryState.Ready): List<LibraryItem.TopCard> {
        val text = built.text
        val artist = SmartList.mostOf(history, library, { ArtistCredit.primary(it.artist) }) { SongPages(it).hasArtist }
        val album = SmartList.mostOf(history, library, { entry -> entry.album?.takeIf { it.isNotBlank() }?.let { it + "\n" + ArtistCredit.primary(entry.artist) } }) {
            SongPages(it).hasAlbum && !it.albumName.isNullOrBlank()
        }
        return listOfNotNull(
            artist?.let { LibraryItem.TopCard(GroupKind.ARTIST, text.artistWord, LibraryGroups.artistOf(it), it.thumbnailUrl, it) },
            album?.let { LibraryItem.TopCard(GroupKind.ALBUM, text.albumWord, it.albumName.orEmpty(), it.thumbnailUrl, it) },
        )
    }

    /**
     * [model] with the Download button in its header when it lists YouTube Music songs (Favourites, one of the user's own playlists):
     * they download together as [key].
     */
    private fun withDownload(model: ListModel, key: String): ListModel {
        val online = model.items.asSequence().filterIsInstance<LibraryItem.SongRow>().map { it.song }.filter { it.isOnline() }
            .map { it.videoId }.distinct().toList()
        if (online.isEmpty()) return model
        return model.mapHeader { it.copy(download = key, downloadSongs = online) }
    }

    /** The YouTube Music songs the page's Download button takes: its rows' songs, in list order. */
    fun downloadSongs(): List<Song> =
        model?.items.orEmpty().asSequence().filterIsInstance<LibraryItem.SongRow>().map { it.song }.filter { it.isOnline() }
            .distinctBy { it.videoId }.toList()

    private fun songsOf(playlist: Playlist, library: LibraryState.Ready): List<Song> =
        playlist.entries.mapNotNull { library.resolve(it.song) }

    /** The name this page's order is kept under; null for a page with one order only (an album's, an artist's, history by day, search). */
    private val sortPage: String?
        // Worked out when asked: the page's list is asked for while this object is still being made.
        get() = when (val target = target) {
            is ListTarget.OfPlaylist -> target.id
            // An album's songs are in its own order, an artist's by album.
            is ListTarget.OfGroup -> target.key.takeIf { LibraryGroups.kindOf(it).let { kind -> kind != GroupKind.ALBUM && kind != GroupKind.ARTIST } }
            is ListTarget.OfSmart -> if (target.list == SmartList.RECENTLY_PLAYED) null else "smart:${target.list.name}"
            else -> null
        }

    /** The order this page's songs are in now. */
    private fun pageSort(prefs: Prefs) = PageSort(TrackSort.entries.firstOrNull { it.word == prefs.sort }, prefs.reversed)

    private fun prefs(): Flow<Prefs> {
        val keys = keysOf(target)
        if (keys == null) {
            val page = sortPage ?: return flowOf(Prefs("", reversed = false, grid = false))
            return settings.flow(Keys.PAGE_SORTS).map { PageSorts.of(page, it) }.distinctUntilChanged()
                .map { sort -> Prefs(sort.sort?.word.orEmpty(), sort.reversed, grid = false) }
        }
        val reversed = keys.reversed?.let(settings::flow) ?: flowOf(false)
        val grid = keys.grid?.let(settings::flow) ?: flowOf(false)
        val filter = if (target == ListTarget.OfTab(ListTarget.Tab.FAVOURITES)) settings.flow(Keys.FAVOURITES_FILTER) else flowOf(FavouriteFilters.ALL)
        return combine(settings.flow(keys.sort), reversed, grid, filter) { sort, rev, asGrid, f -> Prefs(sort, rev, asGrid, f) }
    }

    /** The stored sort and view of this page. */
    val prefsNow: Prefs
        get() {
            val keys = keysOf(target) ?: return sortPage?.let { PageSorts.of(it, settings[Keys.PAGE_SORTS]) }
                .let { Prefs(it?.sort?.word.orEmpty(), it?.reversed == true, grid = false) }
            return Prefs(
                settings[keys.sort], keys.reversed?.let { settings[it] } ?: false, keys.grid?.let { settings[it] } ?: false,
                settings[Keys.FAVOURITES_FILTER],
            )
        }

    /** Whether the sort can be turned round on this page. */
    val canReverse: Boolean get() = keysOf(target)?.reversed != null || sortPage != null

    /** Whether the page's songs can be put in another order. */
    val canSort: Boolean get() = sortPage != null

    /** Sorts the page by the sort named [word]. */
    fun setSort(word: String) {
        keysOf(target)?.let { settings[it.sort] = word }
        sortPage?.let { page -> PageSorts.set(settings, page, PageSort(TrackSort.entries.firstOrNull { it.word == word })) }
    }

    /** Turns the page's order round (or back). */
    fun setReversed(reversed: Boolean) {
        keysOf(target)?.reversed?.let { settings[it] = reversed }
        sortPage?.let { page -> PageSorts.set(settings, page, PageSorts.of(page, settings[Keys.PAGE_SORTS]).copy(reversed = reversed)) }
    }

    /** The Favourites tab shows only the songs on this phone ([phoneOnly]) or all. */
    fun setPhoneOnly(phoneOnly: Boolean) {
        settings[Keys.FAVOURITES_FILTER] = if (phoneOnly) FavouriteFilters.PHONE else FavouriteFilters.ALL
    }

    /** The Favourites tab shows only YouTube Music tracks ([youtubeOnly]) or all. */
    fun setYouTubeOnly(youtubeOnly: Boolean) {
        settings[Keys.FAVOURITES_FILTER] = if (youtubeOnly) FavouriteFilters.YOUTUBE else FavouriteFilters.ALL
    }

    /** The row of [item] was tapped: the page's songs play from it ("When you tap a song" decides how). */
    fun play(item: LibraryItem.SongRow) {
        if (item.missing) {
            viewModelScope.launch { events.send(Event.NotOnPhone) }
            return
        }
        if (item.unavailable) {
            viewModelScope.launch { events.send(Event.NotAvailableOffline) }
            return
        }
        val songs = (if (item.online) model?.onlineSongs else model?.songs) ?: return
        if (item.index !in songs.indices) return
        viewModelScope.launch {
            when (playback.play(songs, item.index, queueSource())) {
                QueueAddResult.FAILED -> events.send(Event.PlayFailed)
                QueueAddResult.ADDED, QueueAddResult.PLAYS_NEXT -> events.send(Event.Queued(moved = false))
                QueueAddResult.MOVED, QueueAddResult.ALREADY_QUEUED -> events.send(Event.Queued(moved = true))
                QueueAddResult.PLAYING -> Unit
            }
        }
    }

    /** Plays every song of the page, in order or shuffled. False when there is nothing to play. */
    fun playAll(shuffle: Boolean): Boolean {
        val songs = model?.songs.orEmpty()
        if (songs.isEmpty()) return false
        val start = if (shuffle) Random.nextInt(songs.size) else 0
        viewModelScope.launch {
            if (!playback.playAll(songs, start, shuffle, queueSource())) events.send(Event.PlayFailed)
        }
        return true
    }

    /** Plays the songs of [group] (an album, artist or folder row's Play), in its page's order. */
    fun playGroup(group: LibraryGroup) {
        viewModelScope.launch {
            val library = source.current() as? LibraryState.Ready ?: return@launch
            val songs = library.songsOf(group)
            if (songs.isEmpty()) return@launch
            if (!playback.playAll(songs, 0, shuffle = false, QueueSource(group.title, typeOf(group), group.key))) events.send(Event.PlayFailed)
        }
    }

    /** [song] into the queue, next or at its end. */
    fun addToQueue(song: Song, next: Boolean) {
        viewModelScope.launch {
            when (playback.addToQueue(song, next, queueSource())) {
                QueueAddResult.FAILED -> events.send(Event.PlayFailed)
                QueueAddResult.MOVED, QueueAddResult.ALREADY_QUEUED -> events.send(Event.Queued(moved = true))
                else -> events.send(Event.Queued(moved = false))
            }
        }
    }

    /** Every song of the page into the queue together, next or at its end. */
    fun addAllToQueue(next: Boolean) {
        val songs = model?.songs.orEmpty()
        if (songs.isEmpty()) return
        viewModelScope.launch {
            val result = playback.addAllToQueue(songs, next, queueSource())
            events.send(if (result.failed) Event.PlayFailed else Event.Queued(moved = false))
        }
    }

    /** The songs of [group] into the queue together, next or at its end. */
    fun addToQueue(group: LibraryGroup, next: Boolean) {
        viewModelScope.launch {
            val library = source.current() as? LibraryState.Ready ?: return@launch
            val songs = library.songsOf(group)
            if (songs.isEmpty()) return@launch
            val result = playback.addAllToQueue(songs, next, QueueSource(group.title, typeOf(group), group.key))
            events.send(if (result.failed) Event.PlayFailed else Event.QueuedMany(result))
        }
    }

    /** Leaves the folder at [path] (and every folder below it) out of the library. */
    fun hideFolder(path: String) {
        val hidden = settings[Keys.HIDDEN_FOLDERS]
        if (path !in hidden) settings[Keys.HIDDEN_FOLDERS] = hidden + path
        viewModelScope.launch { events.send(Event.FolderHidden(path)) }
    }

    /** Puts a hidden folder back. */
    fun showFolder(path: String) {
        val hidden = settings[Keys.HIDDEN_FOLDERS]
        if (path in hidden) settings[Keys.HIDDEN_FOLDERS] = hidden - path
    }

    // Favourites and playlists, from a row's menu or a page's.

    /** Whether [song] is a favourite now. */
    fun isFavourite(song: Song): Boolean = userLists?.favouriteKeys?.value?.contains(song.storeKey) == true

    /** Whether the song of [row] is a favourite now (a Favourites tab row always is, whatever URI it was kept under). */
    fun isFavourite(row: LibraryItem.SongRow): Boolean = row.favouriteKeys.isNotEmpty() || row.liked || isFavourite(row.song)

    /** Whether a YouTube Music account is signed in now (the Favourites tab offers its YouTube Music filter). */
    val signedInNow: Boolean get() = lastPulled.signedIn

    /** Pulls the account's library again (the Favourites or Playlists tab pulled down). */
    fun refreshOnline() = syncPulled()

    /** The song of [row] in or out of the favourites (on the Favourites tab, out with Undo, by the keys it was kept under). */
    fun toggleFavourite(row: LibraryItem.SongRow) {
        val lists = userLists ?: return
        val song = row.song
        viewModelScope.launch {
            if (row.liked && row.favouriteKeys.isEmpty()) {
                // A like of the account's, never kept by OneMusic: the heart taken off un-likes it there (not from the kept copy).
                if (lastPulled.fromCache) {
                    events.send(Event.LibraryNotReady)
                    return@launch
                }
                unlike(song)
                events.send(Event.Unliked)
                return@launch
            }
            if (row.favouriteKeys.isNotEmpty()) {
                val removed = lists.removeFavourites(row.favouriteKeys)
                if (removed.isNotEmpty()) events.send(Event.FavouritesRemoved(removed))
                return@launch
            }
            val on = lists.toggleFavourite(song)
            events.send(if (on == null) Event.NotSaved else Event.FavouriteToggled(on))
        }
    }

    fun undoFavourites(removed: List<IndexedValue<Favourite>>) {
        viewModelScope.launch { userLists?.restoreFavourites(removed) }
    }

    /** The Add to playlist page for [songs]. */
    fun addToPlaylist(songs: List<Song>) {
        if (songs.isEmpty()) return
        viewModelScope.launch { events.send(Event.AddToPlaylist(songs)) }
    }

    /** The Add to playlist page for the songs of [group]. */
    fun addToPlaylist(group: LibraryGroup) {
        viewModelScope.launch {
            val library = source.current() as? LibraryState.Ready ?: return@launch
            addToPlaylist(library.songsOf(group))
        }
    }

    /** Delete the files of [songs] (the page runs the system's dialog). */
    fun delete(songs: List<Song>) {
        val local = songs.filter { it.localUri != null }
        if (local.isEmpty()) return
        viewModelScope.launch { events.send(Event.Delete(local)) }
    }

    fun delete(group: LibraryGroup) {
        viewModelScope.launch {
            val library = source.current() as? LibraryState.Ready ?: return@launch
            delete(library.songsOf(group))
        }
    }

    /** Takes the row [item] out of the playlist this page shows (one copy), with Undo. */
    fun removeFromPlaylist(item: LibraryItem.SongRow) {
        val id = (target as? ListTarget.OfPlaylist)?.id ?: return
        val entry = item.entryId ?: return
        removeEntries(id, listOf(entry))
    }

    /** Takes the songs no longer on the phone out of the playlist this page shows, with Undo. */
    fun removeMissing() {
        val id = (target as? ListTarget.OfPlaylist)?.id ?: return
        val entries = model?.items?.filterIsInstance<LibraryItem.SongRow>()?.filter { it.missing }?.mapNotNull { it.entryId }.orEmpty()
        if (entries.isNotEmpty()) removeEntries(id, entries)
    }

    /** Whether the page lists songs that are no longer on the phone. */
    val hasMissing: Boolean get() = model?.items?.any { it is LibraryItem.SongRow && it.missing } == true

    private fun removeEntries(id: String, entries: List<String>) {
        val lists = userLists ?: return
        viewModelScope.launch {
            val removed = lists.removeEntries(id, entries)
            if (removed.isNotEmpty()) events.send(Event.EntriesRemoved(id, removed))
        }
    }

    fun undoEntries(id: String, removed: List<IndexedValue<PlaylistEntry>>) {
        viewModelScope.launch { userLists?.restoreEntries(id, removed) }
    }

    /** A new playlist named [title], with [songs] in it. */
    fun createPlaylist(title: String, songs: List<Song> = emptyList()) {
        val lists = userLists ?: return
        viewModelScope.launch {
            val id = lists.createPlaylist(title, songs)
            events.send(if (id == null) Event.NotSaved else Event.PlaylistCreated(id))
        }
    }

    fun renamePlaylist(id: String, title: String) {
        val lists = userLists ?: return
        viewModelScope.launch { if (!lists.renamePlaylist(id, title)) events.send(Event.NotSaved) }
    }

    /** Deletes the playlists [ids], with Undo. */
    fun deletePlaylists(ids: Collection<String>) {
        val lists = userLists ?: return
        viewModelScope.launch {
            val removed = lists.deletePlaylists(ids)
            if (removed.isNotEmpty()) events.send(Event.PlaylistsDeleted(removed))
        }
    }

    fun undoPlaylists(removed: List<IndexedValue<Playlist>>) {
        viewModelScope.launch { userLists?.restorePlaylists(removed) }
    }

    /** What this list's page is called where its name dialogs answer ([com.fahadali.onemusic.ui.library.PlaylistNameDialog]). */
    val nameKey: String get() = "names of $target"

    /** The names the user's playlists have now (a new one is "Playlist N" after them). */
    val playlistTitles: List<String> get() = userLists?.playlists?.value.orEmpty().map { it.title }

    /**
     * A drag was dropped: the playlist page's entries or the Playlists tab's own playlists (its custom order) are kept in the order
     * [rows] shows them now. Persisted once, on the drop.
     */
    fun saveOrder(rows: List<LibraryItem>) {
        val lists = userLists ?: return
        // Sorted some other way, what shows is not the playlist's order and must not become it.
        if (!canReorder) return
        viewModelScope.launch {
            when (val target = target) {
                is ListTarget.OfPlaylist ->
                    lists.reorderEntries(target.id, rows.filterIsInstance<LibraryItem.SongRow>().mapNotNull { it.entryId })
                ListTarget.OfTab(ListTarget.Tab.PLAYLISTS) ->
                    lists.reorderPlaylists(rows.filterIsInstance<LibraryItem.PlaylistRow>().mapNotNull { it.playlistId })
                else -> Unit
            }
        }
    }

    /** Whether rows can be dragged into a new order while selecting: a playlist's songs in its own order, or the playlists in Custom order. */
    val canReorder: Boolean
        get() = (target is ListTarget.OfPlaylist && !fillsItself && PageSorts.of(target.id, settings[Keys.PAGE_SORTS]) == PageSort()) ||
            (target == ListTarget.OfTab(ListTarget.Tab.PLAYLISTS) && sortOf<PlaylistSort>(settings[Keys.PLAYLISTS_SORT]) == PlaylistSort.CUSTOM)

    /** The page of a playlist that fills itself: its songs come and go by its rules. */
    val fillsItself: Boolean
        get() = target is ListTarget.OfPlaylist && userLists?.playlists?.value?.firstOrNull { it.id == target.id }?.rules != null

    // Selection mode.

    /** Selection mode on, with the row [id] selected (a long press), or nothing yet. */
    fun startSelection(id: Long? = null) {
        val item = id?.let { model?.byId?.get(it) }
        selection.start(item?.takeIf(LibraryItem::selectable)?.id)
    }

    fun endSelection() = selection.end()

    fun toggleSelected(id: Long) = selection.toggle(id)

    fun selectAll(all: Boolean) = selection.selectAll(model?.selectableIds.orEmpty(), all)

    /** The selected rows, in list order. */
    fun selectedItems(): List<LibraryItem> {
        val ids = selection.value.ids
        if (ids.isEmpty()) return emptyList()
        return model?.items?.filter { it.id in ids }.orEmpty()
    }

    /** The songs the selected rows stand for, in list order: a song itself, an album's tracks, a playlist's songs on this phone. */
    suspend fun selectedSongs(): List<Song> = songsOf(selectedItems())

    private suspend fun songsOf(items: List<LibraryItem>): List<Song> {
        val needsLibrary = items.any { it is LibraryItem.GroupRow || it is LibraryItem.Tile || it is LibraryItem.PlaylistRow }
        val library = if (needsLibrary) source.current() as? LibraryState.Ready else null
        val playlists = userLists?.playlists?.value.orEmpty()
        val out = ArrayList<Song>()
        for (item in items) when (item) {
            is LibraryItem.SongRow -> if (!item.missing) out += item.song
            is LibraryItem.GroupRow -> library?.let { out += it.songsOf(item.group) }
            is LibraryItem.Tile -> library?.let { out += it.songsOf(item.group) }
            is LibraryItem.PlaylistRow -> {
                val playlist = playlists.firstOrNull { it.id == item.playlistId }
                if (playlist != null && library != null) out += songsOf(playlist, library)
            }
            else -> Unit
        }
        // A song tagged with two genres or composers is in both.
        val several = items.any { it is LibraryItem.GroupRow && (it.group.kind == GroupKind.GENRE || it.group.kind == GroupKind.COMPOSER) }
        return if (several) out.distinctBy { it.videoId } else out
    }

    /** What the edit bar's buttons do with the selection. */
    enum class SelectionAction {
        PLAY, PLAY_NEXT, ADD_TO_QUEUE, ADD_TO_PLAYLIST, FAVOURITE, UNFAVOURITE, REMOVE, DELETE, SHARE, DOWNLOAD, REMOVE_DOWNLOAD,
    }

    /** Runs [action] on the selected rows and ends selection mode. */
    fun onSelection(action: SelectionAction) {
        val items = selectedItems()
        if (items.isEmpty()) return
        selection.end()
        act(items, action)
    }

    /** Runs [action] on [items] (a row's menu: one item). */
    fun act(items: List<LibraryItem>, action: SelectionAction) {
        viewModelScope.launch {
            when (action) {
                SelectionAction.PLAY -> {
                    val songs = songsOf(items)
                    if (songs.isNotEmpty() && !playback.playAll(songs, 0, false, queueSource())) events.send(Event.PlayFailed)
                }
                SelectionAction.PLAY_NEXT, SelectionAction.ADD_TO_QUEUE -> {
                    val songs = songsOf(items)
                    if (songs.isNotEmpty()) {
                        val result = playback.addAllToQueue(songs, action == SelectionAction.PLAY_NEXT, queueSource())
                        events.send(if (result.failed) Event.PlayFailed else Event.QueuedMany(result))
                    }
                }
                SelectionAction.ADD_TO_PLAYLIST ->
                    songsOf(items).takeIf { it.isNotEmpty() }?.let { events.send(Event.AddToPlaylist(it)) }
                SelectionAction.FAVOURITE -> {
                    val songs = songsOf(items)
                    val added = userLists?.addFavourites(songs) ?: 0
                    events.send(Event.FavouritesAdded(added, songs.size))
                }
                SelectionAction.UNFAVOURITE -> {
                    val rows = items.filterIsInstance<LibraryItem.SongRow>()
                    val pulledOnly = rows.filter { it.liked && it.favouriteKeys.isEmpty() }
                    val likes = if (lastPulled.fromCache) emptyList() else pulledOnly
                    if (pulledOnly.isNotEmpty() && likes.isEmpty()) events.send(Event.LibraryNotReady)
                    likes.forEach { unlike(it.song) }
                    if (likes.isNotEmpty() && likes.size == rows.size) events.send(Event.Unliked)
                    val keys = (rows - pulledOnly.toSet()).flatMap { it.favouriteKeys.ifEmpty { listOf(it.song.storeKey) } }
                    val removed = userLists?.removeFavourites(keys).orEmpty()
                    if (removed.isNotEmpty()) events.send(Event.FavouritesRemoved(removed))
                }
                SelectionAction.REMOVE -> when (val target = target) {
                    is ListTarget.OfPlaylist -> {
                        val entries = items.filterIsInstance<LibraryItem.SongRow>().mapNotNull { it.entryId }
                        val removed = userLists?.removeEntries(target.id, entries).orEmpty()
                        if (removed.isNotEmpty()) events.send(Event.EntriesRemoved(target.id, removed))
                    }
                    ListTarget.OfTab(ListTarget.Tab.PLAYLISTS) -> {
                        val ids = items.filterIsInstance<LibraryItem.PlaylistRow>().mapNotNull { it.playlistId }
                        val removed = userLists?.deletePlaylists(ids).orEmpty()
                        if (removed.isNotEmpty()) events.send(Event.PlaylistsDeleted(removed))
                    }
                    else -> Unit
                }
                SelectionAction.DELETE ->
                    songsOf(items).filter { it.localUri != null }.takeIf { it.isNotEmpty() }?.let { events.send(Event.Delete(it)) }
                SelectionAction.SHARE ->
                    songsOf(items).filter { it.localUri != null || it.isOnline() }.takeIf { it.isNotEmpty() }?.let { events.send(Event.Share(it)) }
                SelectionAction.DOWNLOAD -> {
                    val songs = songsOf(items).filter { it.isOnline() }
                    // One of the user's own playlists, from its menu: downloaded as a whole (its songs on the phone are offline already).
                    val playlist = (items.singleOrNull() as? LibraryItem.PlaylistRow)?.takeIf { it.playlistId != null }
                    val collection = playlist?.let { row ->
                        com.fahadali.onemusic.engine.download.DownloadCollection(
                            id = com.fahadali.onemusic.ui.downloads.DownloadMarks.localPlaylistId(row.playlistId!!),
                            title = row.title,
                            thumbnailUrl = songs.firstOrNull()?.thumbnailUrl,
                            kind = com.fahadali.onemusic.engine.download.DownloadCollection.KIND_LOCAL_PLAYLIST,
                        )
                    }
                    events.send(Event.Download(songs, collection))
                }
                SelectionAction.REMOVE_DOWNLOAD -> {
                    val ids = songsOf(items).filter { it.isOnline() }.mapTo(LinkedHashSet()) { it.videoId }
                    if (ids.isNotEmpty()) events.send(Event.RemoveDownloads(ids))
                }
            }
        }
    }

    private fun queueSource(): QueueSource {
        val ready = ready
        return when (val target = target) {
            is ListTarget.OfGroup, is ListTarget.OfArtistAlbums -> {
                val group = ready?.group
                if (group == null) QueueSource(sourceTitle(null), PlaybackSourceType.LIBRARY)
                else QueueSource(sourceTitle(group.title), typeOf(group), group.key)
            }
            is ListTarget.OfPlaylist -> QueueSource(sourceTitle(ready?.page?.title), PlaybackSourceType.PLAYLIST, target.id)
            is ListTarget.OfSmart -> QueueSource(sourceTitle(ready?.page?.title), PlaybackSourceType.PLAYLIST, target.list.key)
            ListTarget.OfTab(ListTarget.Tab.FAVOURITES) -> QueueSource(sourceTitle(null), PlaybackSourceType.FAVOURITES)
            ListTarget.OfSearch -> QueueSource(sourceTitle(null), PlaybackSourceType.SEARCH)
            else -> QueueSource(sourceTitle(null), PlaybackSourceType.LIBRARY)
        }
    }

    private class PrefKeys(val sort: ChoiceKey, val reversed: BooleanKey?, val grid: BooleanKey?)

    private fun keysOf(target: ListTarget): PrefKeys? = when (target) {
        is ListTarget.OfTab -> when (target.tab) {
            ListTarget.Tab.TRACKS -> PrefKeys(Keys.TRACKS_SORT, Keys.TRACKS_DESCENDING, null)
            ListTarget.Tab.ALBUMS -> PrefKeys(Keys.ALBUMS_SORT, Keys.ALBUMS_DESCENDING, Keys.ALBUMS_AS_GRID)
            ListTarget.Tab.ARTISTS -> PrefKeys(Keys.ARTISTS_SORT, Keys.ARTISTS_DESCENDING, Keys.ARTISTS_AS_GRID)
            ListTarget.Tab.FOLDERS -> PrefKeys(Keys.FOLDERS_SORT, Keys.FOLDERS_DESCENDING, Keys.FOLDERS_AS_TREE)
            ListTarget.Tab.GENRES -> PrefKeys(Keys.GENRES_SORT, Keys.GENRES_DESCENDING, null)
            ListTarget.Tab.COMPOSERS -> PrefKeys(Keys.COMPOSERS_SORT, Keys.COMPOSERS_DESCENDING, null)
            ListTarget.Tab.FAVOURITES -> PrefKeys(Keys.FAVOURITES_SORT, null, null)
            ListTarget.Tab.PLAYLISTS -> PrefKeys(Keys.PLAYLISTS_SORT, null, null)
        }
        is ListTarget.OfArtistAlbums -> PrefKeys(Keys.ARTIST_ALBUMS_SORT, null, null)
        else -> null
    }

    // The search page.

    /** The words typed on the search page (new words are not searched for until [submit]). */
    fun setQuery(query: String) {
        val now = searchInput.value
        if (now.query == query) return
        searchInput.value = now.copy(query = query, submitted = false)
    }

    /** Which results the search page shows; the tab is kept for the next search. */
    fun setFilter(filter: SearchFilter) {
        searchInput.value = searchInput.value.copy(filter = filter)
        if (target == ListTarget.OfSearch) settings[Keys.SEARCH_FILTER] = filter.word
    }

    /**
     * The words typed are searched for (the keyboard's search key, a suggestion, a recent search): the results show, and the words go
     * into the recent searches.
     */
    fun submit() {
        val words = searchInput.value.query.trim()
        if (words.isEmpty()) return
        searchInput.value = searchInput.value.copy(submitted = true)
        viewModelScope.launch { recents?.recordQuery(words) }
    }

    /** The words typed were searched for: they go into the recent searches ([submit] also shows the results). */
    fun recordQuery() {
        val words = searchInput.value.query.trim()
        if (words.isEmpty()) return
        viewModelScope.launch { recents?.recordQuery(words) }
    }

    /** A YouTube Music album, artist or playlist was opened from the search page: it goes into the recent searches. */
    fun recordPage(page: BrowseItem) {
        val entry = SearchEntry(SearchKind.BROWSE, page.browseId, page.title, OnlineShelves.artistOf(page.subtitle).takeIf { page.subtitle.isNotBlank() }, page.thumbnailUrl)
        viewModelScope.launch { recents?.record(entry) }
    }

    /** A YouTube Music page opened from one of the search's cards ([browseId], with the card's [title], line and picture). */
    fun recordPage(browseId: String, title: String, subtitle: String, art: String?) {
        viewModelScope.launch { recents?.record(SearchEntry(SearchKind.BROWSE, browseId, title, subtitle.takeIf { it.isNotBlank() }, art)) }
    }

    /** Plays [song] alone (the top result's Play). */
    fun playOne(song: Song) {
        viewModelScope.launch {
            if (playback.play(listOf(song), 0, queueSource()) == QueueAddResult.FAILED) events.send(Event.PlayFailed)
        }
    }

    /** A result was tapped: it goes into the recent searches. */
    fun recordResult(item: LibraryItem) {
        val entry = when (item) {
            // A YouTube Music song is kept by its address; the entry's title, artist and picture make the song again.
            is LibraryItem.SongRow -> if (item.online) {
                SearchEntry(SearchKind.TRACK, onlineKey(item.song), item.song.title, item.song.artist, item.song.thumbnailUrl)
            } else {
                SearchEntry(SearchKind.TRACK, item.song.storeKey, item.song.title, item.song.artist, item.song.thumbnailUrl)
            }
            is LibraryItem.OnlineRow -> return recordPage(item.page)
            is LibraryItem.TopResult -> {
                item.page?.let { return recordPage(it) }
                val song = item.song ?: return
                SearchEntry(SearchKind.TRACK, onlineKey(song), song.title, song.artist, song.thumbnailUrl)
            }
            is LibraryItem.GroupRow -> SearchEntry(
                when (item.group.kind) {
                    GroupKind.ALBUM -> SearchKind.ALBUM
                    GroupKind.ARTIST -> SearchKind.ARTIST
                    GroupKind.FOLDER -> SearchKind.FOLDER
                    // The search lists neither.
                    GroupKind.GENRE, GroupKind.COMPOSER -> return
                },
                item.group.key, item.group.title, item.group.subtitle, item.group.artUri,
            )
            is LibraryItem.PlaylistRow -> SearchEntry(SearchKind.PLAYLIST, item.playlistId ?: item.key, item.title)
            // A recent search used again moves to the top.
            is LibraryItem.Recent -> item.entry
            else -> return
        }
        viewModelScope.launch { recents?.record(entry) }
    }

    /** How a YouTube Music song is kept in the recent searches: its address (its bare id if it has no proper one). */
    private fun onlineKey(song: Song): String = if (YouTubeUris.isVideoId(song.videoId)) YouTubeUris.watchString(song.videoId) else song.videoId

    fun removeRecent(entry: SearchEntry) {
        viewModelScope.launch { recents?.remove(entry) }
    }

    fun clearRecents() {
        viewModelScope.launch { recents?.clear() }
    }

    /**
     * A recent song was tapped: it plays (if it is still on the phone, or a YouTube Music song, rebuilt from the entry), and moves
     * to the top of the recent searches.
     */
    fun playRecent(entry: SearchEntry) {
        viewModelScope.launch {
            val library = source.current() as? LibraryState.Ready
            val song = entry.toSong() ?: library?.byId?.get(entry.key) ?: library?.songs?.firstOrNull { it.localUri == entry.key }
            if (song == null) {
                events.send(Event.NotOnPhone)
                return@launch
            }
            recents?.record(entry)
            if (playback.play(listOf(song), 0, queueSource()) == QueueAddResult.FAILED) events.send(Event.PlayFailed)
        }
    }

    companion object {
        private val NOTHING_ID = LibraryItem.groupId("filter:nothing")
        /** How long the search page waits after the last key before it searches. */
        const val SEARCH_SETTLE_MS = 150L

        /** How long a page waits for a read it asked for once the permission turned out to be missing, before showing itself empty. */
        const val NO_ACCESS_WAIT_MS = 5_000L

        /** No songs (no permission): favourites and playlists show their songs as not on the phone. */
        private val EMPTY_LIBRARY = LibraryState.Ready(emptyList(), emptyList(), emptyList(), emptyList(), 0, fromCache = false)

        fun typeOf(group: LibraryGroup): PlaybackSourceType = when (group.kind) {
            GroupKind.ALBUM -> PlaybackSourceType.ALBUM
            GroupKind.ARTIST -> PlaybackSourceType.ARTIST
            GroupKind.FOLDER -> PlaybackSourceType.FOLDER
            GroupKind.GENRE -> PlaybackSourceType.GENRE
            GroupKind.COMPOSER -> PlaybackSourceType.COMPOSER
        }
    }
}
