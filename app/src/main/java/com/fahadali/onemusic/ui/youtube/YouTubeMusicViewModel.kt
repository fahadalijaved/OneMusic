package com.fahadali.onemusic.ui.youtube

import android.app.Application
import android.content.res.Resources
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.Pin
import com.fahadali.onemusic.engine.youtube.cache.AccountKeys
import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.account.account
import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.client.PlaybackActions
import com.fahadali.onemusic.engine.playback.client.PlayerSnapshot
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.network
import com.fahadali.onemusic.engine.runtime.OfflineReason
import com.fahadali.onemusic.engine.runtime.offlineReason
import com.fahadali.onemusic.engine.download.DownloadCollection
import com.fahadali.onemusic.ui.listening.ListeningBrief
import com.fahadali.onemusic.ui.shelf.LivePins
import com.fahadali.onemusic.ui.shelf.PageItem
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.youtube.home.HomeState
import com.fahadali.onemusic.engine.youtube.home.OnlineHome
import com.fahadali.onemusic.engine.youtube.model.MoodGenre
import com.fahadali.onemusic.graph
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** The song playing now, and whether the music is running: the card of it lights (its bars move while it runs). */
data class NowPlaying(val song: Song?, val running: Boolean)

/**
 * The YouTube Music tab: the home feed ([OnlineHome]) as drawn for the account, the network and the Suggest music videos setting
 * ([YouTubeMusicPage], worked out off the main thread), and what its buttons do. The feed starts for each account once that account
 * is known (never while the stored one is still being read), and loads again when the network comes back to a page that has nothing
 * or failed.
 */
class YouTubeMusicViewModel(
    private val home: OnlineHome,
    private val accounts: StateFlow<AccountState>,
    network: StateFlow<NetworkState>,
    showVideos: Flow<Boolean>,
    player: Flow<PlayerSnapshot>,
    private val text: YouTubeMusicText,
    private val art: ArtSizes,
    private val play: suspend (Song, QueueSource) -> Boolean,
    private val queueTitle: String,
    mapping: CoroutineDispatcher = Dispatchers.Default,
    /** Why the phone is offline (Offline mode or no connection). */
    offlineReason: Flow<OfflineReason> = flowOf(OfflineReason.NONE),
    /** The YouTube Music songs that play offline (downloaded or whole in the song cache). */
    readyIds: Flow<Set<String>> = flowOf(emptySet()),
    /** The albums and playlists downloaded whole. */
    collections: Flow<List<DownloadCollection>> = flowOf(emptyList()),
    /** The songs played lately that play offline. */
    recentReady: Flow<List<Song>> = flowOf(emptyList()),
    /** The pages pinned to the top. */
    pins: Flow<List<Pin>> = flowOf(emptyList()),
    /** Your listening in a line, as it stands when asked. */
    private val listening: suspend () -> PageItem.Listening? = { null },
) : ViewModel() {

    private val heard = MutableStateFlow<PageItem.Listening?>(null)

    /** What the screen does once. */
    sealed interface Event {
        /** A song would not start. */
        data object PlayFailed : Event
    }

    private val events = Channel<Event>(Channel.BUFFERED)
    val event: Flow<Event> = events.receiveAsFlow()

    private val offlineFlag = network.map { it == NetworkState.OFFLINE }.distinctUntilChanged()

    /** What plays offline, followed only while the phone is offline (online it changes nothing on the tab). */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val offlineView: Flow<OfflineView> = offlineFlag.flatMapLatest { offline ->
        if (!offline) {
            flowOf(OfflineView())
        } else {
            combine(offlineReason, readyIds, collections, recentReady) { reason, ids, downloaded, recent ->
                OfflineView(reason == OfflineReason.OFFLINE_MODE, ids + downloaded.map { it.id }, downloaded, recent)
            }
        }
    }.distinctUntilChanged()

    /** The tab as drawn; null until the first build. */
    val ui: StateFlow<YouTubeMusicUi?> = combine(
        home.state,
        accounts,
        offlineFlag,
        showVideos.distinctUntilChanged(),
        offlineView,
    ) { state: HomeState, account, offline, videos, off -> YouTubeMusicInput(state, account, offline, videos, off) }
        .combine(pins.distinctUntilChanged()) { input, pinned -> input.copy(pins = pinned) }
        .combine(heard) { input, now -> input.copy(listening = now) }
        .distinctUntilChanged()
        .map { YouTubeMusicPage.build(it, text, art) }
        .flowOn(mapping)
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The song playing now. */
    val nowPlaying: StateFlow<NowPlaying> = player
        .map { NowPlaying(it.current, it.playWhenReady) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, NowPlaying(null, false))

    init {
        // The feed is the account's: started once the account is known, and again for each other one.
        viewModelScope.launch {
            accounts
                .map { if (it is AccountState.Restoring) null else AccountKeys.of(it) }
                .distinctUntilChanged()
                .collect { key -> if (key != null) home.start() }
        }
        // Back online: a page that has nothing to show, or whose last load failed, loads again.
        viewModelScope.launch {
            var wasOffline = network.value == NetworkState.OFFLINE
            network.collect { now ->
                val offline = now == NetworkState.OFFLINE
                if (wasOffline && !offline && accounts.value !is AccountState.Restoring) {
                    val state = home.state.value
                    if (state.shelves.isEmpty() || state.failure != null || state.fromCache) home.refresh()
                }
                wasOffline = offline
            }
        }
    }

    /** Pulled down, or the ⋮ Refresh: the feed again (what is on screen stays until the new one is in). */
    fun refresh() = home.refresh()

    /** The list's end came on screen: the next page, if there is one. */
    fun loadMore() {
        if (ui.value?.canLoadMore == true) home.loadMore()
    }

    /** The song whose play the lead recently played shelf last caught up with (by id); null before the tab was first shown. */
    private var recentsAfter: String? = null
    private var shownOnce = false

    /**
     * The tab came on screen. After a play since it was last shown (the song playing now is another), only the lead recently played
     * shelf is fetched again ([OnlineHome.refreshRecents]); the rest of the page stays. Signed out there is no history to show.
     */
    fun onShown() {
        viewModelScope.launch { heard.value = listening() }
        val playing = nowPlaying.value.song?.videoId
        val first = !shownOnce
        shownOnce = true
        if (first || playing == recentsAfter) {
            recentsAfter = playing
            return
        }
        recentsAfter = playing
        if (accounts.value is AccountState.SignedIn && playing != null) home.refreshRecents()
    }

    /** The failed next part's Try again; with a mood chosen, that mood's. */
    fun retryMore() {
        val mood = home.state.value.mood
        if (mood != null) home.choose(mood) else home.loadMore(retry = true)
    }

    /** The feed for [mood]; null: the whole feed. */
    fun choose(mood: MoodGenre?) = home.choose(mood)

    /** Plays [song] alone, named after the tab in the queue. */
    fun play(song: Song) {
        viewModelScope.launch {
            if (!play(song, QueueSource(queueTitle, PlaybackSourceType.HOME))) events.send(Event.PlayFailed)
        }
    }

    companion object {
        fun factory(): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]!!
                create(app)
            }
        }

        private fun create(app: Application): YouTubeMusicViewModel {
            val graph = app.graph
            val actions: PlaybackActions = graph.playbackActions
            return YouTubeMusicViewModel(
                home = graph.onlineHome,
                accounts = graph.runtime.account,
                network = graph.runtime.network,
                showVideos = graph.settings.flow(Keys.HOME_SHOW_VIDEOS),
                player = graph.playbackClient.snapshot,
                text = ResourceShelfText(app.resources),
                art = artSizes(app.resources),
                play = { song, source -> actions.playOne(song, source) },
                queueTitle = app.getString(R.string.tab_youtube_music),
                offlineReason = graph.runtime.offlineReason,
                readyIds = graph.offlineReady.readyIds,
                collections = graph.downloadsPort.snapshot.map { snapshot ->
                    snapshot.collections.values.filter { c -> c.songIds.any(snapshot::isDownloaded) }.sortedByDescending { it.addedAt }
                }.distinctUntilChanged(),
                recentReady = graph.offlineLists.recentReady,
                listening = { ListeningBrief.now(app)?.let { PageItem.Listening(it.line, it.bars, it.now) } },
                pins = LivePins.of(graph.pins.all, graph.librarySource.state, graph.userLists.playlists, graph.settings.flow(Keys.FOLDERS_AS_TREE)) { n -> app.resources.getQuantityString(R.plurals.tracks_count, n, n) },
            )
        }

        /** The picture sizes of this screen's cards, in pixels. */
        fun artSizes(res: Resources): ArtSizes {
            val density = res.displayMetrics.density
            return ArtSizes(
                card = res.getDimensionPixelSize(R.dimen.shelf_tile),
                wide = (WIDE_DP * density).roundToInt(),
                row = res.getDimensionPixelSize(R.dimen.track_art),
            )
        }

        private const val WIDE_DP = 240
    }
}

/** The tab's words, from the app's strings. */
class ResourceShelfText(private val res: Resources) : YouTubeMusicText {
    override fun showAll(title: String) = res.getString(R.string.ytm_show_all_description, title)
    override fun moreFor(title: String) = res.getString(R.string.row_more, title)
    override val expired: String = res.getString(R.string.account_expired)
    override val pinned: String = res.getString(R.string.pins_title)
    override val readyOffline: String = res.getString(R.string.ytm_ready_offline)
    override fun collectionKind(kind: String): String =
        res.getString(if (kind == DownloadCollection.KIND_ALBUM) R.string.card_kind_album else R.string.card_kind_playlist)
}
