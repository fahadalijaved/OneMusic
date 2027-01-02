package com.fahadali.onemusic

import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import androidx.reflect.DeviceInfo
import com.fahadali.onemusic.downloads.DownloadHost
import com.fahadali.onemusic.engine.account.ACCOUNT_STATE
import com.fahadali.onemusic.engine.account.AccountManager
import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.account.Accounts
import com.fahadali.onemusic.engine.account.AccountsFile
import com.fahadali.onemusic.engine.account.account
import com.fahadali.onemusic.engine.backup.LocalBackup
import com.fahadali.onemusic.engine.download.DownloadCollection
import com.fahadali.onemusic.engine.download.DownloadDestination
import com.fahadali.onemusic.engine.download.DownloadPaths
import com.fahadali.onemusic.engine.download.DownloadRelink
import com.fahadali.onemusic.engine.download.Downloads
import com.fahadali.onemusic.engine.download.OfflineReady
import com.fahadali.onemusic.engine.download.OggRemuxer
import com.fahadali.onemusic.engine.download.SmartDownloads
import com.fahadali.onemusic.engine.download.SongAlbums
import com.fahadali.onemusic.engine.download.SongCacheCopies
import com.fahadali.onemusic.engine.download.tag.MediaTagger
import com.fahadali.onemusic.engine.library.FavouritesStore
import com.fahadali.onemusic.engine.library.LibrarySnapshot
import com.fahadali.onemusic.engine.library.LibrarySort
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.library.LocalLibrary
import com.fahadali.onemusic.engine.library.MediaStoreReader
import com.fahadali.onemusic.engine.library.Pins
import com.fahadali.onemusic.engine.library.PlaylistStore
import com.fahadali.onemusic.engine.library.TrackSort
import com.fahadali.onemusic.engine.library.sortOf
import com.fahadali.onemusic.engine.lyrics.LyricsCache
import com.fahadali.onemusic.engine.lyrics.LyricsChoices
import com.fahadali.onemusic.engine.lyrics.LyricsRepository
import com.fahadali.onemusic.engine.lyrics.LyricsResult
import com.fahadali.onemusic.engine.lyrics.LyricsTrack
import com.fahadali.onemusic.engine.download.tag.LyricsRetag
import com.fahadali.onemusic.engine.download.tag.LyricsTag
import com.fahadali.onemusic.engine.lyrics.embedded.EmbeddedLyrics
import com.fahadali.onemusic.engine.lyrics.source.KuGouSource
import com.fahadali.onemusic.engine.lyrics.source.NetEaseSource
import com.fahadali.onemusic.engine.lyrics.source.LrcLibSource
import com.fahadali.onemusic.engine.lyrics.source.LrcRedSource
import com.fahadali.onemusic.engine.lyrics.source.YouTubeMusicSource
import com.fahadali.onemusic.engine.lyrics.translate.LyricsTranslation
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.net.Http
import com.fahadali.onemusic.engine.cast.CastSession
import com.fahadali.onemusic.engine.cast.NetworkCastFinder
import com.fahadali.onemusic.engine.party.PartySession
import com.fahadali.onemusic.engine.playback.NotificationIcons
import com.fahadali.onemusic.engine.playback.PlaybackDependencies
import com.fahadali.onemusic.engine.playback.ServiceHost
import com.fahadali.onemusic.engine.playback.SleepTimer
import com.fahadali.onemusic.engine.playback.cache.AudioCache
import com.fahadali.onemusic.engine.playback.client.BulkQueueResult
import com.fahadali.onemusic.engine.playback.client.PlaybackActions
import com.fahadali.onemusic.engine.playback.client.PlaybackClient
import com.fahadali.onemusic.engine.playback.client.QueueAddResult
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.playback.stream.YouTubeResolver
import com.fahadali.onemusic.engine.runtime.NETWORK_REPORTED
import com.fahadali.onemusic.engine.runtime.NetworkMonitor
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.OFFLINE_REASON
import com.fahadali.onemusic.engine.runtime.OfflineGate
import com.fahadali.onemusic.engine.runtime.OfflineReason
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.runtime.network
import com.fahadali.onemusic.engine.scrobble.LastFm
import com.fahadali.onemusic.engine.scrobble.ScrobbleFeature
import com.fahadali.onemusic.engine.scrobble.ScrobbleLogins
import com.fahadali.onemusic.engine.scrobble.ScrobbleOutbox
import com.fahadali.onemusic.engine.scrobble.Scrobbler
import com.fahadali.onemusic.engine.search.SearchHistoryStore
import com.fahadali.onemusic.ui.shell.MainTab
import com.fahadali.onemusic.ui.shell.TabSettings
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.sound.BluetoothCodecFeature
import com.fahadali.onemusic.engine.sound.BluetoothCodecs
import com.fahadali.onemusic.engine.soundtrack.Soundtracks
import com.fahadali.onemusic.engine.stats.ListeningStore
import com.fahadali.onemusic.engine.stats.StoredBucket
import com.fahadali.onemusic.engine.stats.YouTubeTrackEnricher
import com.fahadali.onemusic.engine.store.KeystoreCodec
import com.fahadali.onemusic.engine.store.SecretStore
import com.fahadali.onemusic.engine.update.AppUpdates
import com.fahadali.onemusic.engine.youtube.LikeSync
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import com.fahadali.onemusic.engine.youtube.PlaybackTracker
import com.fahadali.onemusic.engine.youtube.cache.AccountKeys
import com.fahadali.onemusic.engine.youtube.cache.OnlineCache
import com.fahadali.onemusic.engine.youtube.explore.ExploreFetchers
import com.fahadali.onemusic.engine.youtube.explore.OnlineExplore
import com.fahadali.onemusic.engine.youtube.home.HomeFetchers
import com.fahadali.onemusic.engine.youtube.home.OnlineHome
import com.fahadali.onemusic.engine.youtube.library.LibraryFetchers
import com.fahadali.onemusic.engine.youtube.library.OnlineLibrary
import com.fahadali.onemusic.engine.youtube.model.OnlineSearchFilter
import com.fahadali.onemusic.engine.youtube.model.SearchResult
import com.fahadali.onemusic.engine.youtube.model.UiState
import com.fahadali.onemusic.engine.youtube.pages.OnlinePages
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import com.fahadali.onemusic.engine.youtube.pages.PageFetchers
import com.fahadali.onemusic.engine.youtube.pages.PageState
import com.fahadali.onemusic.engine.youtube.releases.NewReleases
import com.fahadali.onemusic.engine.youtube.stream.StreamResolver
import com.fahadali.onemusic.lyrics.LiveLyrics
import com.fahadali.onemusic.lyrics.LiveLyricsNotification
import com.fahadali.onemusic.lyrics.LiveLyricsTitle
import com.fahadali.onemusic.open.CarFolders
import com.fahadali.onemusic.open.MusicRequests
import com.fahadali.onemusic.sleep.SleepTimerNotification
import com.fahadali.onemusic.tags.SongEdits
import com.fahadali.onemusic.tags.SongFileEditor
import com.fahadali.onemusic.tags.TagFiles
import com.fahadali.onemusic.tags.TagLibFiles
import com.fahadali.onemusic.ui.common.CastNotices
import com.fahadali.onemusic.ui.common.PartyNotices
import com.fahadali.onemusic.ui.common.UnplayableNotices
import com.fahadali.onemusic.ui.downloads.DownloadMarks
import com.fahadali.onemusic.ui.downloads.DownloadsViewModel
import com.fahadali.onemusic.ui.downloads.OfflineLists
import com.fahadali.onemusic.ui.library.LibrarySource
import com.fahadali.onemusic.ui.library.UserLists
import com.fahadali.onemusic.ui.library.list.ListPlayback
import com.fahadali.onemusic.ui.library.list.SmartList
import com.fahadali.onemusic.ui.library.smart.SmartPlaylists
import com.fahadali.onemusic.ui.permissions.Permissions
import com.fahadali.onemusic.ui.search.OnlineSearch
import com.fahadali.onemusic.ui.search.OnlineSongSearch
import com.fahadali.onemusic.ui.settings.PlaylistTransfer
import com.fahadali.onemusic.ui.settings.SongCache
import com.fahadali.onemusic.ui.settings.SongCacheWork
import com.fahadali.onemusic.ui.settings.StorageWork
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.shell.OfflineNotice
import com.fahadali.onemusic.ui.youtube.SavedHere
import com.fahadali.onemusic.update.UpdateCenter
import com.fahadali.onemusic.widget.WidgetFeature
import com.fahadali.onemusic.youtube.AndroidWebCookies
import com.fahadali.onemusic.youtube.YouTubeSetup
import dev.oneuiproject.oneui.R as OneUiR
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random

/**
 * The app's objects, made by hand (no DI framework): one per process, each created the first time something asks for it.
 * Screens reach it through [Context.graph] and hand what they need to their view models.
 */
class AppGraph(private val app: Application) {

    /** Every stored setting ([com.fahadali.onemusic.engine.settings.Keys]). The only writer of its prefs file. Backed up. */
    val settings: SettingsStore by lazy { SettingsStore.open(app) }

    /** This phone's own state ([com.fahadali.onemusic.engine.settings.DeviceKeys]): the first run, permission answers. Not backed up. */
    val device: SettingsStore by lazy { SettingsStore.open(app, SettingsStore.DEVICE_FILE) }

    /** Values shared while the app runs, never stored. */
    val runtime: RuntimeState by lazy { RuntimeState() }

    /** The sleep timer, set from the player and run by the playback service. */
    val sleepTimer: SleepTimer by lazy { SleepTimer(SystemClock::elapsedRealtime) }

    /** The session server that comes with the app (server/README.md). The manifest names it too, for its invitations. */
    var ownPartyServer: String = "onemusic-listen.duckdns.org"

    /** The server sessions are on: the one set in Settings, else the app's own; empty when there is neither. */
    val partyServer: String get() = settings[Keys.PARTY_SERVER].ifEmpty { ownPartyServer }

    /** Listening together with other phones, over [partyServer]. On the main thread, as the player is. */
    var party: PartySession by lazyVar {
        PartySession(MainScope(), { PartySession.address(partyServer) }, SystemClock::elapsedRealtime) { Http.client }
    }

    /** Playing on a TV or speaker on the same Wi-Fi. */
    var cast: CastSession by lazyVar { CastSession(NetworkCastFinder(app)) }

    /**
     * The playback service stays for as long as this phone listens together, also while nothing plays and another app is in front (the
     * code is being sent to somebody): it is what keeps the phone in the session.
     */
    private suspend fun holdWhileTogether() {
        party.state.map { it.inParty }.distinctUntilChanged().collectLatest { on ->
            if (on) playbackClient.acquire().use { awaitCancellation() }
        }
    }

    /** What the playback service takes from the app. */
    val playbackDependencies: PlaybackDependencies by lazy {
        PlaybackDependencies(
            settings = settings,
            runtime = runtime,
            sleepTimer = sleepTimer,
            icons = NotificationIcons(
                small = OneUiR.drawable.ic_oui_audio_outline,
                shuffleOn = OneUiR.drawable.ic_oui_shuffle,
                shuffleOff = OneUiR.drawable.ic_oui_shuffle_off,
                repeatOff = OneUiR.drawable.ic_oui_repeat_off,
                repeatAll = OneUiR.drawable.ic_oui_repeat_all,
                repeatOne = OneUiR.drawable.ic_oui_repeat_1,
                favouriteOn = OneUiR.drawable.ic_oui_heart,
                favouriteOff = OneUiR.drawable.ic_oui_heart_outline,
            ),
            sessionActivity = ::openApp,
            // Nothing saved to resume (a fresh install, the saved queue cleared): a headset's play or the system's resume card plays
            // the Tracks tab from the top. Without the music permission the list is empty and nothing plays.
            resumptionFallback = { tracksInTabOrder() },
            favourites = favourites,
            listening = listening,
            audioCache = audioCache,
            streamSources = listOf(YouTubeResolver()),
            loudnessDb = StreamResolver::loudnessDbFor,
            startOnline = { youtube.start() },
            likeSync = likeSync,
            trackEnricher = YouTubeTrackEnricher(appScope),
            downloads = downloads,
            lyrics = lyricsRepository,
            party = party,
            cast = cast,
            spokenSongs = { musicRequests.songsFor(it) },
            carLibrary = CarFolders(app, lists = { userLists }, library = { librarySource.current() }, downloaded = ::downloadedSongs),
            appFeatures = {
                listOf(
                    WidgetFeature(WidgetFeature.HomeScreen(app), favourites),
                    ScrobbleFeature(scrobbler),
                    BluetoothCodecFeature(bluetoothCodecs),
                    LiveLyrics(lyricsRepository, lyricsChoices, ::liveLyricsUnchosen, ::liveLyricsIn) { downloads.fileFor(it)?.uri },
                    SleepTimerNotification(app, sleepTimer) { openApp(app) },
                )
            },
        )
    }

    /**
     * The song cache (noBackupFilesDir/audio_cache), sized by Settings. Made on the main thread by the playback service, which touches
     * no disk; its folders are found and the cache opened on first use, off the main thread.
     */
    private val audioCacheHolder = lazy { AudioCache.open(app, settings, appScope) }
    val audioCache: AudioCache by audioCacheHolder

    /**
     * The search page's YouTube Music: results by tab (signed in, as YouTube Music's own app searches, so results follow the account),
     * their next pages, suggestions and the things they name, each on the IO threads. The top result's stream is looked up as soon as
     * it shows. The app's search is the same in every build. Tests put a stand-in here before a screen starts.
     */
    var onlineSongSearch: OnlineSongSearch by lazyVar {
        object : OnlineSongSearch {
            override suspend fun songs(query: String): Result<List<Song>> = withContext(Dispatchers.IO) {
                OnlineMusic.searchSongs(query).map { it.distinctBy(Song::videoId).take(OnlineSearch.MAX_SONGS) }
            }

            override suspend fun page(query: String, filter: OnlineSearchFilter): Result<OnlineMusic.SearchPage> =
                withContext(Dispatchers.IO) { OnlineMusic.searchPage(query, filter, anonymous = false).map(::onlineOnly) }

            override suspend fun more(token: String, filter: OnlineSearchFilter): Result<OnlineMusic.SearchPage> =
                withContext(Dispatchers.IO) { OnlineMusic.searchContinuation(token, filter).map(::onlineOnly) }

            override suspend fun suggestions(input: String): Result<List<String>> =
                withContext(Dispatchers.IO) { OnlineMusic.searchSuggestions(input) }

            override suspend fun typeahead(input: String): Result<List<SearchResult>> =
                withContext(Dispatchers.IO) { OnlineMusic.searchTypeahead(input).map { onlineOnly(it).rows } }

            override fun warm(song: Song) {
                if (runtime.network.value == NetworkState.OFFLINE) return
                appScope.launch(Dispatchers.IO) { runCatching { StreamResolver.resolve(song.videoId) } }
            }

            /** The page without rows that are not YouTube Music's own (nothing else can be played from a search). */
            private fun onlineOnly(page: OnlineMusic.SearchPage) = page.copy(
                rows = page.rows.filter { row ->
                    when (row) {
                        is SearchResult.TopTrack -> row.song.isOnline()
                        is SearchResult.Track -> row.song.isOnline()
                        is SearchResult.Browse -> true
                    }
                },
            )
        }
    }

    /** The heart on a YouTube Music track, on the signed-in account too. */
    val likeSync: LikeSync by lazy { LikeSync(appScope, signedIn = { runtime.account.value is AccountState.SignedIn }) }

    /**
     * The YouTube Music pages' kept copies (home, explore, each account's library, the pages last opened), in the cache folder: the
     * system may clear them, and the pages fetch them again.
     */
    var onlineCache: OnlineCache by lazyVar { OnlineCache(app.cacheDir, appScope) }

    /** The YouTube Music tab's home feed. Tests put one on fakes here before a screen starts. */
    var onlineHome: OnlineHome by lazyVar {
        OnlineHome(HomeFetchers.online(), onlineCache.homeSnapshots, appScope, accountKey = { AccountKeys.of(runtime.account.value) })
    }

    /** One country's charts (YouTube Music's Charts page). Tests put a stand-in here. */
    var onlineCharts: suspend (String) -> Result<com.fahadali.onemusic.engine.youtube.explore.ChartsPage> by lazyVar {
        { country: String -> com.fahadali.onemusic.engine.youtube.OnlineMusic.charts(country) }
    }

    /** What goes with a song (the player's menu > Related). Tests put a stand-in here. */
    var onlineRelated: suspend (String) -> Result<List<com.fahadali.onemusic.engine.youtube.model.HomeShelf>> by lazyVar {
        { videoId: String -> OnlineMusic.related(videoId) }
    }

    /** Every card of a shelf, from the page YouTube has for it (Show all). Tests put a stand-in here. */
    var onlineShelfMore: suspend (String, String?) -> Result<List<com.fahadali.onemusic.engine.youtube.model.ShelfItem>> by lazyVar {
        { browseId: String, params: String? -> OnlineMusic.shelfMore(browseId, params) }
    }

    /** Explore: moods and genres, new releases, charts. */
    var onlineExplore: OnlineExplore by lazyVar { OnlineExplore(ExploreFetchers.online(), onlineCache.exploreSnapshots, appScope) }

    /** The signed-in account's YouTube Music library, pulled after start and again on each change of account. */
    var onlineLibrary: OnlineLibrary by lazyVar {
        OnlineLibrary(
            LibraryFetchers.online(), onlineCache, accountManager.state, appScope,
            online = { runtime.network.value != NetworkState.OFFLINE },
        )
    }

    /** Album, playlist and artist pages from YouTube Music. */
    var onlinePages: OnlinePages by lazyVar {
        OnlinePages(
            PageFetchers.online(), onlineCache,
            accountKey = { AccountKeys.of(runtime.account.value) },
            online = { runtime.network.value != NetworkState.OFFLINE },
        )
    }

    /**
     * After YouTube is set up (after the first frame), off the main thread: the account's library is pulled, and pulled again on
     * each change of account (a sign-out forgets what was kept of it).
     */
    fun followOnlineLibrary() {
        librarySyncedAt.set(android.os.SystemClock.elapsedRealtime())
        appScope.launch { onlineLibrary.follow() }
    }

    /** When the account's library was last pulled (the clock since boot); the pull after start counts from the graph's making. */
    private val librarySyncedAt = java.util.concurrent.atomic.AtomicLong(android.os.SystemClock.elapsedRealtime())

    /** Pulls the account's library now (pull to refresh on Favourites or Playlists). */
    fun syncOnlineLibrary() {
        librarySyncedAt.set(android.os.SystemClock.elapsedRealtime())
        onlineLibrary.refresh()
    }

    /** While the app is open: the library pulled again once [LIBRARY_SYNC_MS] have passed since the last pull (never in the background). */
    fun syncOnlineLibraryIfDue() {
        if (runtime.account.value !is AccountState.SignedIn || runtime.network.value == NetworkState.OFFLINE) return
        if (android.os.SystemClock.elapsedRealtime() - librarySyncedAt.get() >= LIBRARY_SYNC_MS) syncOnlineLibrary()
    }

    /** The screens' connection to playback ([PlaybackClient]). Tests put one on a still player here before a screen starts. */
    var playbackClient: PlaybackClient by lazyVar { PlaybackClient(app, MainScope()) }

    /** What the screens ask of playback. */
    val playbackActions: PlaybackActions by lazy { PlaybackActions(playbackClient, settings) }

    /** Work that outlives any screen (the library's reads, the stores' writes). Never cancelled. */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The songs on this phone, read from MediaStore and followed; grouped into albums, artists and folders. */
    val library: LocalLibrary by lazy {
        LocalLibrary(MediaStoreReader(app), settings, appScope, File(app.cacheDir, LibrarySnapshot.FILE_NAME))
    }

    /** Lyrics already fetched (cacheDir/lyrics), held to 8 MiB at start. */
    private val lyricsCache: LyricsCache by lazy { LyricsCache(File(app.cacheDir, LyricsCache.DIRECTORY)) }

    /** Each song's lyrics offset and chosen source (filesDir/lyrics/choices.json). Backed up. */
    var lyricsChoices: LyricsChoices by lazyVar { LyricsChoices(File(app.filesDir, LyricsChoices.FILE_NAME), appScope) }

    /**
     * Where lyrics come from: the song's own file, then the sources turned on in Settings, kept in [lyricsCache]. Nothing is asked
     * while the phone is offline (no network, a captive portal, or Offline mode).
     */
    var lyricsRepository: LyricsRepository by lazyVar {
        LyricsRepository(
            sources = listOf(YouTubeMusicSource(), LrcLibSource(), LrcRedSource(), KuGouSource(), NetEaseSource()),
            embedded = EmbeddedLyrics(::openSongFile),
            cache = lyricsCache,
            choices = lyricsChoices,
            settings = settings,
            offline = { runtime[OFFLINE_REASON] != OfflineReason.NONE },
        )
    }

    /**
     * Lyrics translated or written in Latin letters (Settings > Lyrics > Translation, off by default: lines go to Google Translate),
     * kept in cacheDir/lyrics/translations.
     */
    var lyricsTranslation: LyricsTranslation by lazyVar { LyricsTranslation(File(app.cacheDir, LyricsTranslation.DIRECTORY)) }

    /** A song's file for reading its tags: a media store or document address, or a path. IO threads only. */
    private fun openSongFile(uri: String): InputStream? = when {
        uri.startsWith("content://") -> app.contentResolver.openInputStream(Uri.parse(uri))
        uri.startsWith("file://") -> Uri.parse(uri).path?.let { File(it).inputStream() }
        uri.startsWith("/") -> File(uri).inputStream()
        else -> null
    }

    /**
     * "Add lyrics to downloaded songs" (Settings > Lyrics): this install's downloads get the lyrics their files lack, one at a time,
     * in the background job ([DownloadHost.JOB_LYRICS_RETAG]). Its journal (filesDir/lyrics/retag.json) is never backed up.
     */
    val lyricsRetag: LyricsRetag by lazy {
        LyricsRetag(
            files = LyricsRetag.Files.of(downloads),
            tagger = { downloadTagger },
            lyricsFor = { song -> (lyricsRepository.forTrack(LyricsTrack.of(song)) as? LyricsResult.Found)?.let { LyricsTag.embeddable(it.lines) } },
            journalFile = File(app.filesDir, LyricsRetag.FILE_NAME),
            scratchDir = File(app.cacheDir, LyricsRetag.SCRATCH_DIR),
            scope = appScope,
        )
    }

    /** At start, off the main thread: the lyrics cache is held to its size. */
    fun startLyrics() {
        appScope.launch(Dispatchers.IO) { lyricsCache.trim() }
    }

    /** The last Spotify scan stays on this device. */
    val spotifyLibrary by lazy { com.fahadali.onemusic.ui.spotify.SpotifyLibrary(app.noBackupFilesDir, appScope) }

    /** The user's playlists (filesDir/playlists.json). */
    val playlists: PlaylistStore by lazy {
        PlaylistStore(File(app.filesDir, PlaylistStore.FILE_NAME), appScope).also { store ->
            // The first saved batch counts, even if a long scan is stopped later. Never undo a subsequent hide.
            if (!device[DeviceKeys.SPOTIFY_TAB_REVEALED]) appScope.launch(Dispatchers.Main) {
                store.playlists.firstOrNull { rows -> rows.orEmpty().any { it.spotifyId != null && it.entries.isNotEmpty() } }
                    ?: return@launch
                val tabs = TabSettings(settings)
                tabs.save(tabs.current.withTab(MainTab.SPOTIFY, true))
                device[DeviceKeys.SPOTIFY_TAB_REVEALED] = true
            }
        }
    }

    /** Save on a YouTube Music page, for a listener without an account. */
    val savedHere: SavedHere by lazy {
        SavedHere(playlists, appScope, whole = { source, art -> onlinePages.whole(source, art) }) { title, saved ->
            val said = app.getString(if (saved) R.string.page_saved_here_named else R.string.page_save_failed_named, title)
            appScope.launch(Dispatchers.Main) { Toast.makeText(app, said, Toast.LENGTH_SHORT).show() }
        }
    }

    /** The user's favourite songs (filesDir/favourites.json). */
    val favourites: FavouritesStore by lazy { FavouritesStore(File(app.filesDir, FavouritesStore.FILE_NAME), appScope) }

    /** Recent searches (filesDir/search-history.json), recorded while Settings allow it. */
    val searchHistory: SearchHistoryStore by lazy {
        SearchHistoryStore(File(app.filesDir, SearchHistoryStore.FILE_NAME), appScope, enabled = { settings[Keys.SEARCH_HISTORY_ENABLED] })
    }

    /** Listening history, a file per month (filesDir/listening/). */
    val listening: ListeningStore by lazy { ListeningStore(File(app.filesDir, ListeningStore.DIRECTORY), appScope) }

    /** The YouTube engine's phone side: the clock and logs at start, InnerTubeX and its BotGuard page after the first frame. */
    val youtube: YouTubeSetup by lazy {
        YouTubeSetup(app, settings, runtime, appScope, holdsBytes = { id -> audioCacheHolder.isInitialized() && audioCache.holdsBytes(id) })
    }

    /**
     * The downloads (filesDir/downloads): their records, the queue, and the files in Music/OneMusic or the app's folder. Reading them
     * starts with the first use, off the main thread. A download asked for starts the foreground service ([downloadHost]).
     */
    var downloads: Downloads by lazyVar {
        Downloads(
            dir = { DownloadPaths.root(app) },
            settings = settings,
            runtime = runtime,
            scope = appScope,
            destination = DownloadDestination.Phone(app),
            tagger = { downloadTagger },
            // Kept once: a song's copy in the song cache goes when its download is in place.
            discardCached = { id -> audioCache.discard(id, keepComplete = false) },
            // A song whole in the song cache is downloaded from that copy, with no data (Opus moved into Ogg where Android can).
            // Whole in the song cache is an in-memory read; such a download waits for no network.
            cacheCopies = SongCacheCopies.of(whole = { id -> id in audioCache.fullyCached.value }, copy = { id -> audioCache.completeCopyOf(id) }),
            remuxer = OggRemuxer.Platform,
            // Lyrics go into each file as it is saved (Settings > Lyrics > Save lyrics with downloads).
            lyrics = LyricsTag(repository = { lyricsRepository }, settings = settings),
            albums = SongAlbums.YouTube,
        ).also { made ->
            made.onWork = { downloadHost.start() }
            made.start()
        }
    }

    /**
     * Smart downloads: Favourites, On repeat and the downloaded playlists followed, kept downloaded within the cap, by the background
     * job only ([DownloadHost.JOB_SMART]). A followed playlist with many new songs asks first, by a notification.
     */
    var smartDownloads: SmartDownloads by lazyVar {
        SmartDownloads(
            downloads = downloads,
            settings = settings,
            device = device,
            sources = object : SmartDownloads.Sources {
                override suspend fun favourites(): List<Song> =
                    favourites.load().map { it.song }.filter { it.isOnline }.map { it.toSong("") }

                override suspend fun listening(): List<StoredBucket> = listening.exportAll()

                // One that fills itself changes all the time: what was downloaded of it stays, and is all of it.
                override suspend fun localPlaylist(id: String): List<Song>? =
                    playlists.get(id)?.takeIf { it.rules == null }?.entries?.map { it.song.toSong("") }

                override suspend fun firstPage(browseId: String) = OnlineMusic.browseSongs(browseId)

                override suspend fun morePage(token: String) = OnlineMusic.moreSongs(token)

                override fun askToFollow(collection: DownloadCollection, count: Int) {
                    val notifications = com.fahadali.onemusic.downloads.DownloadNotifications(app) { System.currentTimeMillis() }
                    notifications.ensureChannel()
                    val manager = app.getSystemService(android.app.NotificationManager::class.java) ?: return
                    if (!manager.areNotificationsEnabled()) return
                    runCatching {
                        manager.notify(
                            com.fahadali.onemusic.downloads.DownloadNotifications.askId(collection.id),
                            notifications.followAsk(collection.id, collection.title, count),
                        )
                    }
                }
            },
        )
    }

    private val downloadTagger: MediaTagger by lazy {
        MediaTagger(File(DownloadPaths.root(app), DownloadPaths.ART), app.cacheDir, mayFetch = { runtime.network.value != NetworkState.OFFLINE })
    }

    /**
     * Every list's download badges, worked out off the main thread from [downloads] (at most twice a second while something runs),
     * while a list follows them.
     */
    var downloadMarks: StateFlow<DownloadMarks> by lazyVar { DownloadMarks.follow(downloadsPort, appScope) }

    /** The downloads as the screens read and steer them (the Downloads page, the menus, the settings rows). */
    var downloadsPort: DownloadsViewModel.DownloadsPort by lazyVar { DownloadsViewModel.portOf(downloads, audioCache.fullyCached) }

    /** Where downloads run: the foreground service after a tap, the background job otherwise. */
    var downloadHost: DownloadHost by lazyVar { DownloadHost(app, wifiOnly = { settings[Keys.DOWNLOAD_WIFI_ONLY] }) }

    /**
     * Which songs play with no connection: songs on the phone, downloads, and YouTube Music songs whole in the song cache. Opens the
     * song cache (off the main thread) so the last ones are known.
     */
    var offlineReady: OfflineReady by lazyVar {
        audioCache.warmUp()
        OfflineReady(downloads.snapshot, audioCache.fullyCached, appScope)
    }

    /**
     * What plays offline besides the downloads, as the screens list it: songs whole in the song cache ("Also ready offline"), and
     * the songs played lately that play offline (the YouTube Music tab's Ready offline shelf).
     */
    var offlineLists: OfflineLists by lazyVar {
        val ready = offlineReady
        OfflineLists.of(audioCache.fullyCached, audioCache::songsOf, downloadsPort.snapshot, ready.readyIds, { userLists.listening() }, appScope)
    }

    /** What the app treats as offline: no network, a captive portal, or Offline mode ([DeviceKeys.OFFLINE_MODE]). */
    private val offlineGate: OfflineGate by lazy { OfflineGate(runtime) }

    /** When the main screen says "You're offline": once per process, when the phone goes offline after it was seen online. */
    val offlineNotice: OfflineNotice = OfflineNotice()

    /** Offline mode as stored has been applied to the network state. */
    private val offlineModeRead = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Where the signed-in accounts are kept: encrypted, in noBackupFilesDir (never in a backup). */
    val secretsFile: File get() = SecretStore.fileIn(app.noBackupFilesDir)

    /** The signed-in YouTube Music accounts, and the only writer of the session YouTube requests are signed with. */
    val accountManager: AccountManager by lazy {
        val file = secretsFile
        val store = SecretStore(file, AccountsFile.serializer(), ::AccountsFile, appScope, codec = KeystoreCodec(file.name))
        AccountManager(store, AndroidWebCookies(), appScope)
    }

    /** What the screens ask of the accounts. Tests put a stand-in here before a screen starts. */
    var accounts: Accounts by lazyVar { accountManager }

    /**
     * At start, off the main thread: the stored account is read and used, a refusal from YouTube goes to the account manager, and the
     * network is followed. Local playback never waits for any of it.
     */
    fun startOnline() {
        appScope.launch {
            OnlineMusic.onUnauthorized = { accountManager.onUnauthorized() }
            PlaybackTracker.online = { runtime.network.value != NetworkState.OFFLINE }
            Http.offlineMode = { runtime[OFFLINE_REASON] == OfflineReason.OFFLINE_MODE }
            NetworkMonitor.start(app, runtime, offlineGate)
            launch { followOfflineMode() }
            // Going offline after being online, once Android has said what the network is and Offline mode is applied.
            launch {
                kotlinx.coroutines.flow.combine(runtime.flow(NETWORK_REPORTED), offlineModeRead, runtime.network) { reported, read, state ->
                    if (reported && read) state == NetworkState.OFFLINE else null
                }.filterNotNull().distinctUntilChanged().collect { offlineNotice.onNetwork(it) }
            }
            UnplayableNotices.follow(app, runtime, this)
            com.fahadali.onemusic.ui.common.OfflineSkipNotices.follow(app, runtime, this)
            PartyNotices.follow(app, party, this)
            CastNotices.follow(app, cast, this)
            launch(Dispatchers.Main) { holdWhileTogether() }
            launch { runtime.network.collect { if (it != NetworkState.OFFLINE) party.nudge() } }
            launch { accountManager.state.collect { runtime[ACCOUNT_STATE] = it } }
            accountManager.restore()
        }
    }

    /** Offline mode into the gate; turning it off hands waiting downloads to the background job. */
    private suspend fun followOfflineMode() {
        var was = false
        device.flow(DeviceKeys.OFFLINE_MODE).collect { on ->
            offlineGate.onOfflineMode(on)
            offlineModeRead.value = true
            if (was && !on) handOverDownloads()
            was = on
        }
    }

    /**
     * At start, off the main thread: partials untouched for a week and this app's media store rows a kill left pending go, and
     * downloads still journaled are handed to the background job (never to the foreground service: nothing was tapped).
     */
    fun startDownloads() {
        appScope.launch(Dispatchers.IO) {
            runCatching { if (downloads.reclaim()) handOverDownloads() }
                .onFailure { android.util.Log.w("OM/Download", "could not look at the downloads at start: ${it::class.simpleName}") }
            // After a reinstall (no records at all): the files in Music/OneMusic are found again by the id in their tags.
            runCatching { relinkDownloads() }
                .onFailure { android.util.Log.w("OM/Download", "could not find earlier downloads: ${it::class.simpleName}") }
            // Smart downloads: its periodic job, and a run soon (on Wi-Fi, charging) when the last was more than a day ago.
            runCatching {
                val on = settings[Keys.SMART_DOWNLOADS]
                downloadHost.followSmart(on)
                if (on && smartDownloads.catchUpDue()) downloadHost.runSmartNow(needsCharging = true)
            }.onFailure { android.util.Log.w("OM/Download", "could not schedule Smart downloads: ${it::class.simpleName}") }
            // Also when a restored backup turns it on.
            settings.flow(Keys.SMART_DOWNLOADS).drop(1).collect { downloadHost.followSmart(it) }
        }
    }

    /** The queue to the jobs that may fetch it: the listener's songs to the resume job, Smart downloads' to its own drain. IO. */
    private suspend fun handOverDownloads() {
        val work = downloads.queuedWork()
        if (work.listener) downloadHost.schedule()
        if (work.smart && settings[Keys.SMART_DOWNLOADS]) downloadHost.scheduleSmartDrain()
    }

    /**
     * Turns Smart downloads on or off, with its jobs (scheduled off the main thread). Off keeps what it downloaded, and calls off the
     * songs it had queued: only its own job would ever fetch them.
     */
    fun setSmartDownloads(on: Boolean) {
        settings[Keys.SMART_DOWNLOADS] = on
        appScope.launch(Dispatchers.IO) {
            downloadHost.followSmart(on)
            if (!on) {
                val queued = downloads.snapshot.value.jobs.values.filter { it.origin == com.fahadali.onemusic.engine.download.DownloadOrigin.SMART }
                if (queued.isNotEmpty()) downloads.cancel(queued.mapTo(HashSet()) { it.videoId })
            }
        }
    }

    /**
     * Finds downloads made before a reinstall, when there are no records and the app may read Music; off the main thread. The number
     * found again (0 when there were records, no access, or nothing tagged).
     */
    suspend fun relinkDownloads(): Int = withContext(Dispatchers.IO) {
        if (!Permissions.hasMusic(app) || !downloads.indexEmpty()) return@withContext 0
        downloads.relink(DownloadRelink(DownloadRelink.Phone(app), app.packageName))
    }

    /** The favourites, playlists and listening history as the library pages use them. */
    val userLists: UserLists by lazy {
        followMoves()
        UserLists.withLikes(UserLists.of(favourites, playlists, listening, settings), likeSync)
    }

    /**
     * Each fresh read of the library (not the last start's snapshot) re-keys favourites and playlist entries it finds under another
     * URI, so hearts, removing and "no duplicates" go by the song as it is on the phone now. Runs off the main thread; collecting
     * the library's state does not start a read of its own.
     */
    private fun followMoves() {
        appScope.launch {
            library.state
                .filterIsInstance<LibraryState.Ready>()
                .filter { !it.fromCache }
                .distinctUntilChangedBy { it.revision }
                .collectLatest { ready ->
                    favourites.follow(ready)
                    playlists.follow(ready)
                }
        }
    }

    /** Backing up and restoring all of the above with the settings, to a file the user picks. */
    val backup: LocalBackup by lazy { LocalBackup(settings, playlists, favourites, searchHistory, listening) }

    /** Settings > Storage and data's backup, restore and clearing jobs, in [appScope] so leaving the page never cuts one short. */
    val storageWork: StorageWork by lazy { StorageWork(app, appScope, { backup }, { listening }, { searchHistory }, { playlistTransfer }) }

    /** Playlists from and for other players' files (Settings > Storage and data). */
    private val playlistTransfer: PlaylistTransfer by lazy { PlaylistTransfer(app, playlists, favourites) { librarySource.current() } }

    /** How a Bluetooth headset plays (the output chooser). */
    val bluetoothCodecs: BluetoothCodecs by lazy { BluetoothCodecs(app) }

    /** When Now Playing was last asked for from outside the main screen (uptime); 0 once it has opened. */
    val playerAskedAt = kotlinx.coroutines.flow.MutableStateFlow(0L)

    /** Opens Now Playing on the main screen as soon as that shows ([MainActivity] takes the request once). */
    fun askForPlayer() {
        playerAskedAt.value = SystemClock.uptimeMillis()
    }

    /** The app's own newer versions. */
    var updates: UpdateCenter by lazyVar {
        if (AppUpdates.isAlpha(BuildConfig.VERSION_NAME)) device[DeviceKeys.UPDATE_TESTER] = true
        val updates = AppUpdates(Http.client, BuildConfig.VERSION_NAME, tests = { device[DeviceKeys.UPDATE_TESTER] && device[DeviceKeys.UPDATE_TESTS] })
        UpdateCenter(app, appScope, settings, device, updates, network = { runtime.network.value })
    }

    /** Playlists that fill themselves by rules. */
    val smartPlaylists: SmartPlaylists by lazy { SmartPlaylists(playlists, userLists, librarySource, { downloadsPort.snapshot }) }

    /** What followed artists put out ([ReleaseAlerts]). */
    val newReleases: NewReleases by lazy {
        NewReleases(File(app.filesDir, NewReleases.FILE_NAME), appScope, page = { OnlineMusic.artistLanding(it).getOrNull() })
    }

    /** Music put together from what the listener plays most; only for the day, so among the caches. */
    var soundtracks: Soundtracks by lazyVar {
        Soundtracks(
            File(app.cacheDir, Soundtracks.FILE_NAME), appScope,
            history = listening::exportAll, favourites = { favourites.load().map { it.song } },
        )
    }

    /** The pages pinned to the top of the YouTube Music tab. */
    val pins: Pins by lazy { Pins(settings) }

    /** Reads and writes song files' tags. Tests put a stand-in here: TagLib is made for phones. */
    var tagFiles: TagFiles by lazyVar { TagLibFiles }

    /** Edit song info. */
    val songEdits: SongEdits by lazy { SongEdits(SongFileEditor(app, tagFiles), library, playbackActions) }

    /** Last.fm and ListenBrainz. */
    val scrobbler: Scrobbler by lazy {
        val file = File(app.noBackupFilesDir, Scrobbler.SECRETS_FILE)
        Scrobbler(
            settings,
            SecretStore(file, ScrobbleLogins.serializer(), ::ScrobbleLogins, appScope, codec = KeystoreCodec(file.name)),
            ScrobbleOutbox(File(app.noBackupFilesDir, ScrobbleOutbox.FILE_NAME), appScope),
            Http.client,
            LastFm.Keys(BuildConfig.LASTFM_API_KEY, BuildConfig.LASTFM_SECRET),
            BuildConfig.VERSION_NAME,
            unknownArtist = { setOf(app.getString(com.fahadali.onemusic.engine.R.string.library_unknown_artist), app.getString(R.string.unknown_artist), "<unknown>") },
        )
    }

    /**
     * Plays the page [id] of YouTube Music from its first song, or with [shuffle] in a mixed order, without opening it. The first part of a long one is enough to begin, the
     * queue gets the rest as it plays. What was kept of the page plays when the network is slow, and without one what is downloaded of it.
     */
    private suspend fun playOnlinePage(id: String, source: QueueSource, shuffle: Boolean): Boolean {
        val here = downloadsPort.snapshot.value
        if (runtime.network.value == NetworkState.OFFLINE) {
            val downloaded = here.collections[id]?.songIds.orEmpty().mapNotNull { here.songs[it]?.takeIf { song -> !song.missing }?.song?.toSong() }
            return playbackActions.playContext(downloaded, startOf(downloaded, shuffle), source, shuffle = shuffle)
        }
        youtube.start()
        var kept: List<Song> = emptyList()
        fun songsOf(state: PageState) = (((state as? PageState.Ready)?.page?.songs) as? UiState.Success)?.data.orEmpty()
        val page = withTimeoutOrNull(PAGE_WAIT_MS) {
            onlinePages.open(OnlineTarget.of(id)).onEach { state -> songsOf(state).takeIf { it.isNotEmpty() }?.let { kept = it } }
                .firstOrNull { it is PageState.Failed || it is PageState.Ready && !it.fromCache }
        }
        val more = (page as? PageState.Ready)?.page?.continuation
        return playbackActions.playContext(kept, startOf(kept, shuffle), source, continuationToken = more, shuffle = shuffle)
    }

    /** A shuffled queue begins with the song it is started at: any of them, then. */
    private fun startOf(songs: List<Song>, shuffle: Boolean): Int = if (shuffle && songs.isNotEmpty()) Random.nextInt(songs.size) else 0

    /** What other apps and assistants ask to play. */
    val musicRequests: MusicRequests by lazy {
        MusicRequests(
            app = app,
            library = { librarySource.current() },
            playlists = { playlists.load() },
            online = { words ->
                if (runtime.network.value == NetworkState.OFFLINE) {
                    emptyList()
                } else {
                    youtube.start()
                    onlineSongSearch.songs(words).getOrDefault(emptyList())
                }
            },
            play = { songs, source -> playbackActions.playContext(songs, 0, source, shuffle = false) },
            resume = { playbackActions.play() },
            favourites = {
                userLists.load()
                userLists.favourites.value.orEmpty()
            },
            smart = { list ->
                val ready = librarySource.current() as? LibraryState.Ready
                when {
                    list == SmartList.DOWNLOADED -> SmartList.downloaded(downloadsPort.snapshot.value)
                    ready == null -> emptyList()
                    list == SmartList.RECENTLY_ADDED -> SmartList.recentlyAdded(ready, System.currentTimeMillis() / 1000)
                    else -> SmartList.fromListening(list, userLists.listening(), ready)
                }
            },
            page = ::playOnlinePage,
            shuffled = { songs, source -> playbackActions.playContext(songs, startOf(songs, shuffle = true), source, shuffle = true) },
            song = { id ->
                if (runtime.network.value == NetworkState.OFFLINE) null else {
                    youtube.start()
                    OnlineMusic.trackLinks(id).getOrNull()
                }
            },
        )
    }

    /**
     * Storage and data's song cache rows (its size, clearing it), in [appScope]; the cache is opened by the first of them, off the
     * main thread. Tests put one on a stand-in cache here before the page starts.
     */
    var songCacheWork: SongCacheWork by lazyVar { SongCacheWork(appScope) { SongCache.of({ audioCache }, { lyricsCache }, { lyricsTranslation }) } }

    /** The library pages' songs, albums, artists and folders: the phone's library. Tests put a fixed library here before a screen starts. */
    var librarySource: LibrarySource by lazyVar { LibrarySource.of(library) }

    /** What the library pages ask of playback. */
    val listPlayback: ListPlayback by lazy {
        object : ListPlayback {
            override suspend fun play(songs: List<Song>, index: Int, source: QueueSource): QueueAddResult =
                playbackActions.playFromList(songs, index, source)

            override suspend fun playAll(songs: List<Song>, start: Int, shuffle: Boolean, source: QueueSource): Boolean =
                playbackActions.playContext(songs, start, source, shuffle = shuffle)

            override suspend fun addToQueue(song: Song, next: Boolean, source: QueueSource): QueueAddResult =
                playbackActions.addToQueue(song, next, source)

            override suspend fun addAllToQueue(songs: List<Song>, next: Boolean, source: QueueSource): BulkQueueResult =
                playbackActions.addAllToQueue(songs, next, source)
        }
    }

    /** The downloaded songs, the newest first. */
    private fun downloadedSongs(): List<Song> = downloadsPort.snapshot.value.songs.values.sortedByDescending { it.addedAt }.map { it.song.toSong() }

    /** The Tracks tab's songs in its order (its sort as stored); none without the music permission. */
    private suspend fun tracksInTabOrder(): List<Song> {
        val ready = librarySource.current() as? LibraryState.Ready ?: return emptyList()
        return withContext(Dispatchers.Default) {
            LibrarySort().tracks(ready.songs, sortOf<TrackSort>(settings[Keys.TRACKS_SORT]), settings[Keys.TRACKS_DESCENDING])
        }
    }

    /** Where the live lyrics stand while nobody has chosen; asked anew each time, as notifications may be allowed at any moment. */
    fun liveLyricsUnchosen(): LiveLyrics.Place? = LiveLyrics.Place.unchosen(DeviceInfo.isOneUI(), LiveLyricsNotification.allowed(app))

    private fun liveLyricsIn(place: LiveLyrics.Place, host: ServiceHost): LiveLyrics.Sink = when (place) {
        LiveLyrics.Place.CONTROLS -> LiveLyricsTitle(host)
        LiveLyrics.Place.CARD -> LiveLyricsNotification(app) { openApp(app) }
    }

    /**
     * Tapping the notification, the lock screen's player or the Now Bar: Now Playing, over the main screen. A running app comes back
     * with its main screen (pages opened over it close) and Now Playing opens from there ([MainActivity.EXTRA_OPEN_PLAYER]); a
     * stopped one starts with it.
     */
    private fun openApp(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_OPEN_PLAYER, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}

/**
 * A `var` made the first time it is read, unless something set it before. Safe to read from any thread: the first reads on the main
 * thread and on the app's background threads at once make one object, not two.
 */
private fun <T> lazyVar(make: () -> T) = object : kotlin.properties.ReadWriteProperty<Any?, T> {
    // Read from any thread (the downloads are made by whichever of the app's start and a screen gets there first): made once.
    @Volatile
    private var value: Any? = UNSET

    @Suppress("UNCHECKED_CAST")
    override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>): T {
        value.takeIf { it !== UNSET }?.let { return it as T }
        return synchronized(this) {
            if (value === UNSET) value = make()
            value as T
        }
    }

    override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: T) {
        this.value = value
    }
}

private val UNSET = Any()

/** The account's library is pulled again at most this often while the app is open (owner decision: 30 minutes). */
const val LIBRARY_SYNC_MS = 30 * 60 * 1000L

/** How long a page asked for from the home screen may take before what was kept of it plays. */
private const val PAGE_WAIT_MS = 5_000L

/** The process's [AppGraph]. */
val Context.graph: AppGraph get() = (applicationContext as OneMusicApp).graph
