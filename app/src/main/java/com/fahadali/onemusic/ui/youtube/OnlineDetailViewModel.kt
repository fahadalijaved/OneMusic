package com.fahadali.onemusic.ui.youtube

import android.content.res.Resources
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.client.QueueAddResult
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.network
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.model.DetailPage
import com.fahadali.onemusic.engine.youtube.model.UiState
import com.fahadali.onemusic.engine.youtube.model.WatchTarget
import com.fahadali.onemusic.engine.youtube.pages.OnlinePages
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import com.fahadali.onemusic.engine.youtube.pages.PageState
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.ListModel
import com.fahadali.onemusic.ui.library.list.ListPlayback
import com.fahadali.onemusic.ui.library.list.PageArt
import com.fahadali.onemusic.ui.library.list.PageInfo
import com.fahadali.onemusic.ui.library.list.SelectionState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

/** What an online page shows: its header at once (the tapped card's title and picture), then its rows, or why there are none. */
sealed interface OnlineDetailUi {
    val info: PageInfo

    data class Loading(override val info: PageInfo) : OnlineDetailUi

    /**
     * The page. [fromCache]: the kept copy (offline, or while the network's is fetched); [owned]: the account's own playlist;
     * [local]: an artist's songs on this phone, which their rows play; [here]: whether it is one of the playlists on this phone.
     */
    data class Ready(
        override val info: PageInfo,
        val model: ListModel,
        val fromCache: Boolean = false,
        val owned: Boolean = false,
        val page: DetailPage? = null,
        val local: List<Song> = emptyList(),
        val kind: BrowseType = BrowseType.OTHER,
        val signedIn: Boolean = false,
        val here: SavedHere.State = SavedHere.State.NOT,
    ) : OnlineDetailUi

    /** Nothing in it. [gone]: YouTube Music says nothing about it either, as for a playlist that is private or deleted. */
    data class Empty(override val info: PageInfo, val playlist: Boolean, val gone: Boolean = false) : OnlineDetailUi
    data class Offline(override val info: PageInfo) : OnlineDetailUi
    data class Failed(override val info: PageInfo) : OnlineDetailUi
}

/** Something the page says once (a toast or a snackbar). */
enum class OnlineDetailEvent { PLAY_FAILED, SAVE_FAILED, SUBSCRIBE_FAILED, RENAME_FAILED, DELETE_FAILED, REMOVE_FAILED, REORDER_FAILED, DELETED, NOT_CACHED, SAVED_HERE, UNSAVED_HERE, CHANGED_HERE }

/**
 * The account's calls an online page makes (plain functions, so the page tests with fakes): Save to library, Subscribe, the account's
 * own playlist's Rename, Delete and Remove a song, and a watch queue (an artist's Shuffle).
 */
data class OnlinePageCalls(
    val setSaved: suspend (playlistId: String, saved: Boolean) -> Result<Unit> = { id, on -> OnlineMusic.setSaved(id, on) },
    val setSubscribed: suspend (channelId: String, on: Boolean) -> Result<Unit> = { id, on -> OnlineMusic.setSubscribed(id, on) },
    val rename: suspend (playlistId: String, title: String) -> Result<Unit> = { id, title -> OnlineMusic.renamePlaylist(id, title) },
    val delete: suspend (playlistId: String) -> Result<Unit> = { OnlineMusic.deletePlaylist(it) },
    val remove: suspend (playlistId: String, entries: List<Pair<String, String>>) -> Result<Unit> = { id, e -> OnlineMusic.removeFromPlaylist(id, e) },
    /** The account's own playlist from the [current] order of its entries (their set-video-ids) to [target]. */
    val reorder: suspend (playlistId: String, current: List<String>, target: List<String>) -> Result<Unit> =
        { id, current, target -> OnlineMusic.reorderPlaylist(id, current, target) },
    val watch: suspend (WatchTarget) -> Result<List<Song>> = { OnlineMusic.watchQueue(it) },
)

/**
 * An album's, a playlist's or an artist's page on YouTube Music ([OnlinePageItems]), as [OnlinePages] loads it: the seed (the card's
 * title and picture) first, then the page, built again off the main thread whenever the network, the account, the filter or the
 * listener's own changes (Save, Subscribe, a rename, a removed song) change it. Everything it is opened with is in the saved state
 * ([SavedStateHandle]), with the filter, so a page made again after the process was gone loads the same page (the kept copy first).
 *
 * A tap plays the rows as shown (the filter applied) from the row tapped, as "When you tap a song" says; Save and Subscribe change at
 * once and are put back if the account's call fails.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OnlineDetailViewModel(
    private val handle: SavedStateHandle,
    private val pages: OnlinePages,
    private val playback: ListPlayback,
    private val text: OnlinePageText,
    private val shelfText: ShelfText,
    private val art: ArtSizes,
    network: StateFlow<NetworkState>,
    signedIn: Flow<Boolean>,
    private val cached: (String) -> Boolean,
    localSongs: (String) -> Flow<List<Song>>,
    private val calls: OnlinePageCalls = OnlinePageCalls(),
    /** A shelf's song card: that song alone (as on the YouTube Music tab). */
    private val playOne: suspend (Song, QueueSource) -> Boolean = { _, _ -> false },
    /** Save for a listener without an account. */
    private val here: SavedHere? = null,
    mapping: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    val target: OnlineTarget = targetOf(handle)

    private val attempt = MutableStateFlow(0)
    private val events = Channel<OnlineDetailEvent>(Channel.BUFFERED)
    private val saved = MutableStateFlow<Boolean?>(null)
    private val subscribed = MutableStateFlow<Boolean?>(null)
    private val removed = MutableStateFlow<Set<String>>(emptySet())
    private val renamed = MutableStateFlow(handle.get<String>(KEY_RENAMED))

    /** The listener's own order of the account's playlist (its entries' keys), while YouTube has not sent the page again. */
    private val order = MutableStateFlow<List<String>?>(null)

    /** The toolbar's filter, kept through a restart of the page. */
    val query: StateFlow<String> = handle.getStateFlow(KEY_QUERY, "")

    /** The rows selected (selection mode), kept through folding and a restart of the page. */
    val selection = SelectionState(handle)

    /** What the page says once. */
    val eventFlow: Flow<OnlineDetailEvent> = events.receiveAsFlow()

    private data class Extras(
        val query: String,
        val saved: Boolean?,
        val subscribed: Boolean?,
        val removed: Set<String>,
        val renamed: String?,
        val order: List<String>? = null,
    )

    private data class Loaded(val state: PageState, val offline: Boolean, val signedIn: Boolean, val extras: Extras, val local: List<Song>, val here: SavedHere.Pages = SavedHere.Pages())

    private val extras: Flow<Extras> = combine(query, saved, subscribed, removed, renamed) { q, s, sub, r, n -> Extras(q, s, sub, r, n) }
        .combine(order) { extra, o -> extra.copy(order = o) }

    private val local: Flow<List<Song>> =
        if (target.kind == BrowseType.ARTIST) localSongs(target.title.orEmpty()).onStart { emit(emptyList()) } else flowOf(emptyList())

    private var revision = 1L

    val ui: StateFlow<OnlineDetailUi> = attempt
        .flatMapLatest { pages.open(target) }
        .combine(network) { state, net -> state to (net == NetworkState.OFFLINE) }
        .combine(signedIn.onStart { emit(false) }) { (state, offline), account -> Triple(state, offline, account) }
        .combine(extras) { (state, offline, account), extra -> Loaded(state, offline, account, extra, emptyList()) }
        .combine(local) { loaded, songs -> loaded.copy(local = songs) }
        .combine(here?.pages ?: flowOf(SavedHere.Pages())) { loaded, now -> loaded.copy(here = now) }
        .map(::toUi)
        .flowOn(mapping)
        .stateIn(viewModelScope, SharingStarted.Eagerly, OnlineDetailUi.Loading(seed()))

    fun retry() {
        attempt.value++
    }

    fun setQuery(words: String) {
        handle[KEY_QUERY] = words
    }

    /**
     * A row was tapped ([index]: its place in what plays; -1, a song not kept on the phone while offline). An online row plays the
     * rows as shown from it; a row of the artist's songs on this phone plays those.
     */
    fun play(song: Song, index: Int) {
        if (index < 0) {
            events.trySend(OnlineDetailEvent.NOT_CACHED)
            return
        }
        val ready = ui.value as? OnlineDetailUi.Ready ?: return
        val songs = if (song.isOnline()) ready.model.songs else ready.local
        if (index !in songs.indices) return
        launchPlay { playback.play(songs, index, source(ready)) != QueueAddResult.FAILED }
    }

    /** Play or Shuffle: the page's songs as shown, from the top. An artist's Shuffle is the artist's own shuffled catalogue. */
    fun playAll(shuffle: Boolean) {
        val ready = ui.value as? OnlineDetailUi.Ready ?: return
        val shuffleTarget = ready.page?.shuffle
        if (shuffle && ready.kind == BrowseType.ARTIST && shuffleTarget != null) {
            launchPlay {
                val songs = calls.watch(shuffleTarget).getOrNull().orEmpty()
                if (songs.isEmpty()) playback.playAll(ready.model.songs, 0, shuffle = true, source(ready))
                else playback.playAll(songs, 0, shuffle = false, source(ready))
            }
            return
        }
        val songs = ready.model.songs
        if (songs.isEmpty()) return
        launchPlay { playback.playAll(songs, 0, shuffle, source(ready)) }
    }

    /** The songs of the selected rows, in the page's order. */
    fun selectedSongs(): List<Song> {
        val ids = selection.value.ids
        val rows = (ui.value as? OnlineDetailUi.Ready)?.model?.items ?: return emptyList()
        return rows.filterIsInstance<LibraryItem.SongRow>().filter { it.id in ids }.map { it.song }
    }

    /** Selection mode's Play: those songs, in that order. */
    fun playSelected() {
        val ready = ui.value as? OnlineDetailUi.Ready ?: return
        val songs = selectedSongs()
        selection.end()
        if (songs.isNotEmpty()) launchPlay { playback.playAll(songs, 0, shuffle = false, source(ready)) }
    }

    /** A shelf's song card was tapped. */
    fun playOne(song: Song) {
        val ready = ui.value as? OnlineDetailUi.Ready ?: return
        launchPlay { playOne(song, source(ready)) }
    }

    /** The artist's radio (Play radio): YouTube Music's radio for them, as a queue of its own. */
    fun playRadio() {
        val ready = ui.value as? OnlineDetailUi.Ready ?: return
        val radio = ready.page?.radio ?: radioSeed()?.let { WatchTarget(playlistId = "RDAMVM${it.videoId}", videoId = it.videoId) } ?: return
        launchPlay {
            val songs = calls.watch(radio).getOrNull().orEmpty()
            songs.isNotEmpty() && playback.playAll(songs, 0, shuffle = false, source(ready))
        }
    }

    /** The song an artist's radio starts from: their first top song. */
    fun radioSeed(): Song? = (ui.value as? OnlineDetailUi.Ready)?.page?.songs?.let { (it as? UiState.Success)?.data?.firstOrNull() }

    /** Save to library (Favourite): changed at once, put back if the account's call fails. */
    fun toggleSaved() {
        val ready = ui.value as? OnlineDetailUi.Ready ?: return
        val page = ready.page ?: return
        val state = page.library?.takeIf { ready.signedIn } ?: return toggleSavedHere(ready)
        val now = !(saved.value ?: state.saved)
        saved.value = now
        viewModelScope.launch {
            if (calls.setSaved(state.playlistId, now).isFailure) {
                saved.value = !now
                events.send(OnlineDetailEvent.SAVE_FAILED)
            }
        }
    }

    /** Without an account: into the playlists on this phone, or out of them (a question first if the listener has changed it since). */
    private fun toggleSavedHere(ready: OnlineDetailUi.Ready) {
        val here = here ?: return
        val page = ready.page ?: return
        when (ready.here) {
            SavedHere.State.SAVING -> Unit
            SavedHere.State.SAVED -> viewModelScope.launch {
                changedHere = here.changed(page.browseId)?.title
                if (changedHere == null) removeHere() else events.send(OnlineDetailEvent.CHANGED_HERE)
            }
            SavedHere.State.NOT -> {
                // The page has all its songs once nothing more is behind them; the kept copy only has the first.
                val songs = (page.songs as? UiState.Success)?.data?.takeIf { !ready.fromCache && page.continuation == null }
                val job = here.save(page.browseId, ready.info.title, page.thumbnailUrl, songs) ?: return
                viewModelScope.launch {
                    savedHereAs = job.await()
                    events.send(if (savedHereAs == null) OnlineDetailEvent.SAVE_FAILED else OnlineDetailEvent.SAVED_HERE)
                }
            }
        }
    }

    /** Takes the playlist saved from this page out of the playlists. */
    fun removeHere() {
        val source = (ui.value as? OnlineDetailUi.Ready)?.page?.browseId ?: return
        viewModelScope.launch {
            removedHere = here?.remove(source).orEmpty()
            if (removedHere.isNotEmpty()) events.send(OnlineDetailEvent.UNSAVED_HERE)
        }
    }

    fun undoRemoveHere() {
        val back = removedHere
        removedHere = emptyList()
        viewModelScope.launch { here?.restore(back) }
    }

    /** The playlist this page was saved as (the snackbar's View), and the name of the one the listener has changed since. */
    var savedHereAs: String? = null
        private set
    var changedHere: String? = null
        private set
    private var removedHere: List<IndexedValue<Playlist>> = emptyList()

    override fun onCleared() {
        (ui.value as? OnlineDetailUi.Ready)?.page?.let { here?.leave(it.browseId) }
    }

    /** Subscribe to the artist: changed at once, put back if the account's call fails. */
    fun toggleSubscribed() {
        val page = (ui.value as? OnlineDetailUi.Ready)?.page ?: return
        val state = page.subscription ?: return
        val now = !(subscribed.value ?: state.subscribed)
        subscribed.value = now
        viewModelScope.launch {
            if (calls.setSubscribed(state.channelId, now).isFailure) {
                subscribed.value = !now
                events.send(OnlineDetailEvent.SUBSCRIBE_FAILED)
            }
        }
    }

    /** Renames the account's own playlist: at once, back if the call fails. */
    fun rename(title: String) {
        val name = title.trim().takeIf { it.isNotEmpty() } ?: return
        val before = renamed.value
        setRenamed(name)
        viewModelScope.launch {
            if (calls.rename(playlistId(), name).isFailure) {
                setRenamed(before)
                events.send(OnlineDetailEvent.RENAME_FAILED)
            }
        }
    }

    /** Deletes the account's own playlist; the page closes when it is gone. */
    fun delete() {
        viewModelScope.launch {
            events.send(if (calls.delete(playlistId()).isSuccess) OnlineDetailEvent.DELETED else OnlineDetailEvent.DELETE_FAILED)
        }
    }

    /** Takes [song] out of the account's own playlist: gone at once, back if the call fails. */
    fun remove(song: Song) {
        val entry = song.setVideoId ?: return
        val key = entryKey(song)
        removed.value = removed.value + key
        viewModelScope.launch {
            if (calls.remove(playlistId(), listOf(song.videoId to entry)).isFailure) {
                removed.value = removed.value - key
                events.send(OnlineDetailEvent.REMOVE_FAILED)
            }
        }
    }

    /**
     * The account's own playlist dragged into a new order: [keys] are its songs' entry keys as they show now. In that order at once;
     * back as it was, with a snackbar, if the account's call fails.
     */
    fun reorder(keys: List<String>) {
        val songs = allSongs().filterNot { entryKey(it) in removed.value }
        val before = order.value ?: songs.map(::entryKey)
        if (keys == before || keys.size != songs.size) return
        val byKey = songs.associateBy(::entryKey)
        val current = before.mapNotNull { byKey[it]?.setVideoId }
        val target = keys.mapNotNull { byKey[it]?.setVideoId }
        // Every entry needs its id in the playlist to be moved there.
        if (current.size != songs.size || target.size != songs.size) return
        val previous = order.value
        order.value = keys
        viewModelScope.launch {
            if (calls.reorder(playlistId(), current, target).isFailure) {
                order.value = previous
                events.send(OnlineDetailEvent.REORDER_FAILED)
            }
        }
    }

    /** The page's songs (all of them, the filter aside): Add to playlist takes these. */
    fun allSongs(): List<Song> {
        val ready = ui.value as? OnlineDetailUi.Ready ?: return emptyList()
        return (ready.page?.songs as? UiState.Success)?.data.orEmpty()
    }

    private fun setRenamed(name: String?) {
        renamed.value = name
        handle[KEY_RENAMED] = name
    }

    private fun playlistId(): String = target.browseId.removePrefix("VL")

    private fun launchPlay(block: suspend () -> Boolean) {
        viewModelScope.launch { if (!block()) events.send(OnlineDetailEvent.PLAY_FAILED) }
    }

    private fun source(ready: OnlineDetailUi.Ready) = QueueSource(ready.info.title, PlaybackSourceType.BROWSE, target.browseId)

    private fun toUi(loaded: Loaded): OnlineDetailUi {
        val seed = seed(loaded.extras.renamed)
        return when (val state = loaded.state) {
            is PageState.Loading -> OnlineDetailUi.Loading(seed)
            is PageState.Offline -> OnlineDetailUi.Offline(seed)
            is PageState.Failed -> OnlineDetailUi.Failed(seed)
            is PageState.Ready -> {
                val raw = state.page
                when (val songs = raw.songs) {
                    is UiState.Loading -> return OnlineDetailUi.Loading(seed)
                    is UiState.Error -> return OnlineDetailUi.Failed(seed)
                    is UiState.Success -> Unit
                }
                val shownList = (raw.songs as UiState.Success).data.filterNot { entryKey(it) in loaded.extras.removed }
                val list = loaded.extras.order?.let { keys ->
                    val place = keys.withIndex().associate { it.value to it.index }
                    shownList.sortedBy { place[entryKey(it)] ?: Int.MAX_VALUE }
                } ?: shownList
                val page = raw.copy(
                    title = loaded.extras.renamed ?: raw.title.ifBlank { target.title.orEmpty() },
                    songs = UiState.Success(list),
                )
                val kind = if (page.type != BrowseType.OTHER) page.type else target.kind
                if (list.isEmpty() && kind != BrowseType.ARTIST) {
                    return OnlineDetailUi.Empty(seed, playlist = kind == BrowseType.PLAYLIST, gone = shownList.isEmpty() && raw.subtitle.isBlank())
                }
                val here = loaded.here.of(page.browseId)
                val owned = state.owned == true
                val input = OnlinePageInput(
                    page = page,
                    kind = kind,
                    owned = owned,
                    signedIn = loaded.signedIn,
                    offline = loaded.offline,
                    cached = cached,
                    query = loaded.extras.query,
                    local = loaded.local,
                    saved = if (loaded.signedIn) loaded.extras.saved else here == SavedHere.State.SAVED,
                    saving = !loaded.signedIn && here == SavedHere.State.SAVING,
                    subscribed = loaded.extras.subscribed,
                )
                val built = OnlinePageItems.build(input, text, shelfText, art, revision++)
                OnlineDetailUi.Ready(built.info, built.list, state.fromCache, owned, page, built.localSongs, kind, loaded.signedIn, here)
            }
        }
    }

    private fun seed(renamed: String? = null) = PageInfo(
        title = renamed ?: target.title.orEmpty(),
        subtitle = null,
        subtitleKey = null,
        arts = listOfNotNull(target.art),
        art = artOf(target.kind),
    )

    companion object {
        const val KEY_KIND = "online:kind"
        const val KEY_ID = "online:browseId"
        const val KEY_PARAMS = "online:params"
        const val KEY_TITLE = "online:title"
        const val KEY_ART = "online:art"
        private const val KEY_QUERY = "online:query"
        private const val KEY_RENAMED = "online:renamed"

        fun targetOf(handle: SavedStateHandle) = OnlineTarget(
            kind = handle.get<String>(KEY_KIND)?.let { runCatching { BrowseType.valueOf(it) }.getOrNull() } ?: BrowseType.OTHER,
            browseId = handle.get<String>(KEY_ID).orEmpty(),
            params = handle[KEY_PARAMS],
            title = handle[KEY_TITLE],
            art = handle[KEY_ART],
        )

        fun artOf(kind: BrowseType) = if (kind == BrowseType.ARTIST) PageArt.CIRCLE else PageArt.COVER

        /** A playlist entry's key: the same song twice in a playlist is two entries. */
        fun entryKey(song: Song): String = song.setVideoId ?: song.videoId

        /** The songs on this phone credited to [artist] (one of the names in their credit, case aside). */
        fun byArtist(state: LibraryState, artist: String): List<Song> {
            if (state !is LibraryState.Ready || artist.isBlank()) return emptyList()
            val wanted = artist.trim().lowercase(Locale.ROOT)
            return state.songs.filter { song ->
                song.artist.lowercase(Locale.ROOT).split(',', '&', ';', '/').any { it.trim() == wanted }
            }
        }

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]!!
                val graph = app.graph
                val res = app.resources
                OnlineDetailViewModel(
                    handle = createSavedStateHandle(),
                    pages = graph.onlinePages,
                    playback = graph.listPlayback,
                    text = ResourcePageText(res),
                    shelfText = ResourceShelfText(res),
                    art = YouTubeMusicViewModel.artSizes(res),
                    network = graph.runtime.network,
                    signedIn = graph.accountManager.state.map { it is AccountState.SignedIn },
                    cached = { id -> graph.offlineReady.isReady(id) },
                    localSongs = { name -> graph.librarySource.state.map { byArtist(it, name) } },
                    playOne = { song, source -> graph.playbackActions.playOne(song, source) },
                    here = graph.savedHere,
                )
            }
        }
    }
}

class ResourcePageText(private val res: Resources) : OnlinePageText {
    override val album: String get() = res.getString(R.string.page_album)
    override val playlist: String get() = res.getString(R.string.page_playlist)
    override val artist: String get() = res.getString(R.string.page_artist)
    override fun songCount(count: Int): String = res.getQuantityString(R.plurals.tracks_count, count, count)
    override fun episodeCount(count: Int): String = res.getQuantityString(R.plurals.episodes_count, count, count)
    override fun disc(number: Int): String = res.getString(R.string.page_disc, number)
    override val topSongs: String get() = res.getString(R.string.page_top_songs)
    override val onThisPhone: String get() = res.getString(R.string.page_on_this_phone)
    override val notCached: String get() = res.getString(R.string.page_not_cached)
    override val nothingMatches: String get() = res.getString(R.string.page_filter_nothing)
}
