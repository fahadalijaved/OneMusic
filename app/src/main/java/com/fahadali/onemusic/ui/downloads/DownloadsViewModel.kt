package com.fahadali.onemusic.ui.downloads

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.fahadali.onemusic.engine.download.DownloadProgress
import com.fahadali.onemusic.engine.download.DownloadSnapshot
import com.fahadali.onemusic.engine.download.DownloadStore
import com.fahadali.onemusic.engine.download.DownloadUsage
import com.fahadali.onemusic.engine.download.Downloads
import com.fahadali.onemusic.engine.download.WaitReason
import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.OfflineReason
import com.fahadali.onemusic.engine.runtime.network
import com.fahadali.onemusic.engine.runtime.offlineReason
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.throttleLatest
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.ListPlayback
import com.fahadali.onemusic.ui.library.list.SelectionState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The Downloads page's state: the list ([DownloadsPage]) built off the main thread whenever the downloads, the network, Wi-Fi only,
 * the sort or the storage numbers change, and while songs come in at most every [PROGRESS_MS] (a row's line and ring then change in
 * place, twice a second at most). What the page's buttons do goes to [downloads]; Play and Shuffle to [playback].
 *
 * [setNotificationsOff] is told by the page (on resume) whether the app may notify: the hint row shows only while it may not and
 * something runs.
 */
class DownloadsViewModel(
    private val downloads: DownloadsPort,
    private val playback: ListPlayback,
    private val text: DownloadText,
    network: Flow<NetworkState>,
    offlineReason: Flow<OfflineReason>,
    wifiOnly: Flow<Boolean>,
    private val sortKey: MutableStateFlow<String>,
    private val songCache: Flow<Long?>,
    handle: SavedStateHandle? = null,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
    private val saveSort: (String) -> Unit = {},
    private val allowMetered: () -> Unit = {},
    /** The songs whole in the song cache and not downloaded, most recently played first ([AlsoReady]). */
    alsoReady: Flow<List<Song>> = flowOf(emptyList()),
    private val alsoText: AlsoReadyText = object : AlsoReadyText {},
) : ViewModel() {

    /** What the page needs of the downloads (the engine's [Downloads] in the app; a fake in tests). */
    interface DownloadsPort {
        val snapshot: StateFlow<DownloadSnapshot>
        val progress: StateFlow<Map<String, DownloadProgress>>
        val stoppedFor: StateFlow<WaitReason?>

        /** The songs whole in the song cache: their downloads wait for no network. */
        val cached: Flow<Set<String>> get() = flowOf(emptySet())
        suspend fun usage(): DownloadUsage
        fun pause(ids: Set<String>)
        fun resume(ids: Set<String>)
        suspend fun pauseAll()
        fun resumeAll()
        fun retry(ids: Set<String>)
        fun cancel(ids: Set<String>)

        /** How many downloads are not in [to] (and are this install's to move). */
        fun movableTo(to: DownloadStore.Location): Int = 0

        /** Moves them there; how many moved. */
        suspend fun move(to: DownloadStore.Location): Int = 0
    }

    /** Something the page says once. */
    sealed interface Event {
        data object PlayFailed : Event
    }

    val selection = SelectionState(handle)

    private val notificationsOff = MutableStateFlow(false)
    private val relinkOffered = MutableStateFlow(false)
    private val usage = MutableStateFlow<DownloadUsage?>(null)

    /** The "Also ready offline" group is open (closed at first). */
    private val alsoReadyOpen = MutableStateFlow(handle?.get<Boolean>(KEY_ALSO_OPEN) ?: false)
    private val savedState = handle
    private val events = Channel<Event>(Channel.BUFFERED)
    val eventFlow: Flow<Event> = events.receiveAsFlow()

    private var revision = 0L

    /** The page as it stands; [DownloadsPage.Page.LOADING] until the downloads are read. */
    val page: StateFlow<DownloadsPage.Page> = run {
        val numbers = combine(usage, songCache) { use, cache ->
            use?.takeIf { it.totalBytes > 0 }?.let { StorageBar.Numbers(it.downloadBytes, cache ?: 0L, it.freeBytes, it.totalBytes) }
        }
        val holds = combine(network, offlineReason, wifiOnly, downloads.stoppedFor, downloads.cached.distinctUntilChanged()) { net, reason, wifi, stopped, cached ->
            Holds(net, reason, wifi, stopped, cached)
        }
        val view = combine(sortKey, notificationsOff, numbers, relinkOffered) { sort, off, num, relink -> View(sort, off, num, relink) }
        val also = combine(alsoReady.distinctUntilChanged(), alsoReadyOpen) { songs, open -> songs to open }
        combine(downloads.snapshot, downloads.progress.throttleLatest(PROGRESS_MS), holds, view, also) { snapshot, progress, h, v, a ->
            DownloadsPage.Input(
                snapshot, progress, h.network, h.reason, h.wifiOnly, h.stopped, v.sort, v.notificationsOff, v.numbers, a.first, a.second,
                v.relinkOffered, cached = h.cached,
            )
        }
            .distinctUntilChanged()
            .map { DownloadsPage.build(it, text, revision++, alsoText) }
            .flowOn(worker)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), DownloadsPage.Page.LOADING)
    }

    private data class Holds(
        val network: NetworkState,
        val reason: OfflineReason,
        val wifiOnly: Boolean,
        val stopped: WaitReason?,
        val cached: Set<String>,
    )
    private data class View(val sort: String, val notificationsOff: Boolean, val numbers: StorageBar.Numbers?, val relinkOffered: Boolean)

    init {
        // The storage numbers again whenever what is downloaded changes (measured on the downloads' own thread).
        viewModelScope.launch {
            downloads.snapshot.map { Triple(it.loaded, it.count, it.totalBytes) }.distinctUntilChanged().collect { (loaded, _, _) ->
                if (loaded) refreshUsage()
            }
        }
    }

    /** Measures the storage again (the page came back: something else may have filled the phone). */
    fun refreshUsage() {
        viewModelScope.launch { usage.value = runCatching { downloads.usage() }.getOrNull() ?: usage.value }
    }

    fun setNotificationsOff(off: Boolean) {
        notificationsOff.value = off
    }

    /** Whether the page offers to find downloads from before a reinstall (worked out by the page on resume). */
    fun setRelinkOffered(offered: Boolean) {
        relinkOffered.value = offered
    }

    val sort: String get() = sortKey.value

    fun setSort(sort: String) {
        sortKey.value = sort
        saveSort(sort)
    }

    /** A download's ring: pause a running or waiting one, resume a paused one, try a failed one again. */
    fun toggle(row: DownloadRows.Row) {
        val id = setOf(row.job.videoId)
        when (row.mark) {
            DownloadMark.PAUSED -> downloads.resume(id)
            DownloadMark.FAILED -> downloads.retry(id)
            else -> downloads.pause(id)
        }
    }

    fun retry(row: DownloadRows.Row) = downloads.retry(setOf(row.job.videoId))

    fun cancel(row: DownloadRows.Row) = downloads.cancel(setOf(row.job.videoId))

    /** In progress' action as the page shows it. */
    fun bulk(action: DownloadsPage.Bulk) {
        when (action) {
            DownloadsPage.Bulk.PAUSE_ALL -> pauseAll()
            DownloadsPage.Bulk.RESUME_ALL -> downloads.resumeAll()
            DownloadsPage.Bulk.RETRY_FAILED -> retryFailed()
        }
    }

    fun pauseAll() {
        viewModelScope.launch { downloads.pauseAll() }
    }

    fun resumeAll() = downloads.resumeAll()

    fun retryFailed() {
        val failed = page.value.rows.values.filter { it.mark == DownloadMark.FAILED }.mapTo(HashSet()) { it.job.videoId }
        if (failed.isNotEmpty()) downloads.retry(failed)
    }

    /** "Use mobile data": the downloads waiting for Wi-Fi go on mobile data this time. */
    fun useMobileData() = allowMetered()

    /** The video ids of the selected rows. */
    fun selectedIds(): Set<String> {
        val ids = selection.value.ids
        return page.value.model.items.asSequence().filterIsInstance<LibraryItem.SongRow>().filter { it.id in ids && !it.transfer }
            .mapTo(LinkedHashSet()) { it.song.videoId }
    }

    /** The albums and playlists selected (their ids). */
    fun selectedCollections(): Set<String> {
        val ids = selection.value.ids
        return page.value.collections.filterKeys { it in ids }.values.mapTo(LinkedHashSet()) { it.id }
    }

    /** The bytes the selected downloads take. */
    fun selectedBytes(): Long {
        val songs = downloads.snapshot.value.songs
        return selectedIds().sumOf { songs[it]?.sizeBytes ?: 0L }
    }

    /** Plays the downloaded songs from [item]. */
    fun play(item: LibraryItem.SongRow) {
        val songs = page.value.model.songs
        if (item.index < 0 || item.index >= songs.size) return
        viewModelScope.launch {
            if (playback.play(songs, item.index, source()) == com.fahadali.onemusic.engine.playback.client.QueueAddResult.FAILED) {
                events.send(Event.PlayFailed)
            }
        }
    }

    /** Opens or closes the "Also ready offline" group. */
    fun toggleAlsoReady() {
        alsoReadyOpen.value = !alsoReadyOpen.value
        savedState?.set(KEY_ALSO_OPEN, alsoReadyOpen.value)
    }

    /** The songs of the "Also ready offline" group (Download all). */
    fun alsoReadySongs(): List<Song> = page.value.model.onlineSongs

    /** Plays the "Also ready offline" songs from [item]. */
    fun playAlsoReady(item: LibraryItem.SongRow) {
        val songs = page.value.model.onlineSongs
        if (item.index !in songs.indices) return
        viewModelScope.launch {
            if (playback.play(songs, item.index, source()) == com.fahadali.onemusic.engine.playback.client.QueueAddResult.FAILED) {
                events.send(Event.PlayFailed)
            }
        }
    }

    /** Play or Shuffle: every downloaded song. */
    fun playAll(shuffle: Boolean) = play(page.value.model.songs, shuffle)

    /** Plays the selected songs (selection mode's Play), in list order. */
    fun playSelected() {
        val ids = selectedIds() + selectedCollections().flatMap { id -> songsOf(id).map { it.videoId } }
        val songs = page.value.model.songs.filter { it.videoId in ids }
        selection.end()
        play(songs, shuffle = false)
    }

    /** Plays [songs] of a downloaded album or playlist. */
    fun play(songs: List<Song>, shuffle: Boolean) {
        if (songs.isEmpty()) return
        viewModelScope.launch {
            if (!playback.playAll(songs, 0, shuffle, source())) events.send(Event.PlayFailed)
        }
    }

    /** The downloaded songs of the collection [id], in its order. */
    fun songsOf(id: String): List<Song> {
        val snapshot = downloads.snapshot.value
        val collection = snapshot.collections[id] ?: return emptyList()
        return collection.songIds.mapNotNull { snapshot.songs[it]?.takeIf { s -> !s.missing }?.song?.toSong() }
    }

    private fun source() = QueueSource(text.downloaded, PlaybackSourceType.PLAYLIST, SOURCE_KEY)

    companion object {
        /** How often a running download's line and ring change at most. */
        const val PROGRESS_MS = 500L
        private const val STOP_MS = 5_000L
        const val SOURCE_KEY = "downloads"
        private const val KEY_ALSO_OPEN = "downloads:alsoReadyOpen"

        /** The engine's downloads as the page needs them. */
        fun portOf(downloads: Downloads, cached: Flow<Set<String>> = flowOf(emptySet())): DownloadsPort = object : DownloadsPort {
            override val snapshot get() = downloads.snapshot
            override val cached get() = cached
            override val progress get() = downloads.progress
            override val stoppedFor get() = downloads.stoppedFor
            override suspend fun usage() = downloads.usage()
            override fun pause(ids: Set<String>) {
                downloads.pause(ids)
            }
            override fun resume(ids: Set<String>) {
                downloads.resume(ids)
            }
            override suspend fun pauseAll() = downloads.pauseAll()
            override fun resumeAll() {
                downloads.resumeAll()
            }
            override fun retry(ids: Set<String>) {
                downloads.retry(ids)
            }
            override fun cancel(ids: Set<String>) {
                downloads.cancel(ids)
            }
            override fun movableTo(to: DownloadStore.Location) = downloads.movableTo(to)
            override suspend fun move(to: DownloadStore.Location) = downloads.move(to)
        }

        val Factory: ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                val app = checkNotNull(extras[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY])
                val graph = app.graph
                val settings = graph.settings
                val cache = graph.songCacheWork
                cache.refresh()
                return DownloadsViewModel(
                    downloads = graph.downloadsPort,
                    playback = graph.listPlayback,
                    text = ResourceDownloadText(app.resources),
                    network = graph.runtime.network,
                    offlineReason = graph.runtime.offlineReason,
                    wifiOnly = settings.flow(Keys.DOWNLOAD_WIFI_ONLY),
                    sortKey = MutableStateFlow(settings[Keys.DOWNLOADS_SORT]),
                    songCache = cache.state.map { (it as? com.fahadali.onemusic.ui.settings.SongCacheWork.State.Used)?.bytes },
                    handle = extras.createSavedStateHandle(),
                    saveSort = { settings[Keys.DOWNLOADS_SORT] = it },
                    allowMetered = { graph.downloads.allowMetered() },
                    alsoReady = graph.offlineLists.alsoReady,
                    alsoText = ResourceAlsoReadyText(app.resources),
                ) as T
            }
        }
    }
}
