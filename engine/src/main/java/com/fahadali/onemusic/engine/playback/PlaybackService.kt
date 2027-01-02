package com.fahadali.onemusic.engine.playback

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.FlagSet
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.fahadali.onemusic.engine.R
import com.fahadali.onemusic.engine.cast.CastClock
import com.fahadali.onemusic.engine.cast.CastServer
import com.fahadali.onemusic.engine.cast.CastSync
import com.fahadali.onemusic.engine.cast.insideOf
import com.fahadali.onemusic.engine.direct.DirectOutput
import com.fahadali.onemusic.engine.direct.DirectOutputFeature
import com.fahadali.onemusic.engine.lyrics.LyricsPrefetch
import com.fahadali.onemusic.engine.lyrics.LyricsResult
import com.fahadali.onemusic.engine.lyrics.LyricsTrack
import com.fahadali.onemusic.engine.lyrics.letters.HindiLetters
import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.party.PartySync
import com.fahadali.onemusic.engine.playback.cache.ReadAheadFeature
import com.fahadali.onemusic.engine.playback.stream.StreamLoadingFeature
import com.fahadali.onemusic.engine.playback.queue.BoundedQueuePlanner
import com.fahadali.onemusic.engine.playback.queue.LastPlayed
import com.fahadali.onemusic.engine.playback.queue.QueueCoordinator
import com.fahadali.onemusic.engine.playback.queue.QueueShuffle
import com.fahadali.onemusic.engine.playback.queue.queueHistoryTrimCount
import com.fahadali.onemusic.engine.playback.queue.rotateExpiredHistory
import com.fahadali.onemusic.engine.playback.stream.StreamingMediaSources
import com.fahadali.onemusic.engine.playback.stream.status.StreamStatus
import com.fahadali.onemusic.engine.playback.stream.status.StreamStatusFeature
import com.fahadali.onemusic.engine.playback.stream.status.StreamTraffic
import com.fahadali.onemusic.engine.playback.stream.UnplayableNotice
import com.fahadali.onemusic.engine.playback.video.Counterparts
import com.fahadali.onemusic.engine.playback.video.PictureUris
import com.fahadali.onemusic.engine.playback.video.VideoMediaSources
import com.fahadali.onemusic.engine.playback.video.VideoModeFeature
import com.fahadali.onemusic.engine.playback.video.VideoOffer
import com.fahadali.onemusic.engine.playback.video.VideoQuality
import com.fahadali.onemusic.engine.playback.video.VideoStreams
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.OFFLINE_REASON
import com.fahadali.onemusic.engine.runtime.OfflineReason
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.runtime.network
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.sound.DeckSound
import com.fahadali.onemusic.engine.sound.SongLoudness
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.stats.ListeningFeature
import com.fahadali.onemusic.engine.stats.ListeningRecorder
import com.google.common.collect.ImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * OneMusic's playback: an ExoPlayer deck behind the media session's two player layers ([SwappablePlayer] over [SessionPlayer]; a
 * [Crossfade] brings a second deck and moves the session to it), with the notification, the lock screen's and the Now Bar's
 * controls, headset buttons and resuming after a restart.
 *
 * The service keeps to the player and the session. The queue's bounded contexts ([BoundedContexts]), the queue page's edits
 * ([QueueEditor]), failure handling ([PlaybackRecovery]) and the parts that only follow playback ([ServiceFeature]s: the sleep timer,
 * saving the queue, the settings that apply to a playing deck) are their own classes. What it needs from the app comes through
 * [PlaybackDependencies].
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService(), ServiceHost {

    private lateinit var deps: PlaybackDependencies

    override val context: Context get() = this
    override val settings: SettingsStore get() = deps.settings
    override val runtime: RuntimeState get() = deps.runtime
    override val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var deck: ExoPlayer? = null
    override val player: ExoPlayer get() = checkNotNull(deck) { "the service has no player" }

    /** The session's inner layer around [deck]. */
    private var inner: SessionPlayer? = null

    /** The layer the session holds for its whole life. */
    private var facade: SwappablePlayer? = null
    override val sessionPlayer: Player get() = checkNotNull(facade) { "the service has no session yet" }

    override fun sayForTitle(line: String?): Boolean {
        val facade = facade ?: return false
        val inCar = line != null && session?.run { connectedControllers.any { isCar(it) } } == true
        facade.say(line.takeUnless { inCar })
        return !inCar
    }

    private fun MediaSession.isCar(controller: MediaSession.ControllerInfo) = isAutomotiveController(controller) || isAutoCompanionController(controller)

    private val eventFlow = MutableSharedFlow<PlaybackEvent>(extraBufferCapacity = EVENT_BUFFER)
    override val events: SharedFlow<PlaybackEvent> = eventFlow.asSharedFlow()

    private var session: MediaLibrarySession? = null

    /** Whatever listens to the deck the session is on, in the order added: it moves with the session ([handOver]). */
    private val deckListeners = mutableListOf<Player.Listener>()
    private val deckAnalytics = mutableListOf<AnalyticsListener>()

    /** A listening session with other phones, when this one can be in any ([PlaybackDependencies.party]). */
    private var partySync: PartySync? = null
    override val party: PartyGate get() = partySync ?: PartyGate.None

    /** A TV or speaker on the Wi-Fi that the songs sound on ([PlaybackDependencies.cast]). */
    private var castSync: CastSync? = null
    private val castClock = CastClock { SystemClock.elapsedRealtimeNanos() / 1000 }

    // A later phase's seam; not active yet.
    private val remote: RemoteOutput = RemoteOutput.None
    private lateinit var transition: Crossfade
    private lateinit var pauseFade: PauseFade

    private lateinit var bounded: BoundedContexts
    internal lateinit var queueEditor: QueueEditor
        private set
    private lateinit var recovery: PlaybackRecovery

    /** Notices of unplayable tracks published so far, to tell two for the same track apart. */
    private var unplayableNotices = 0L
    private lateinit var lastPlayed: LastPlayedFeature
    private var deckSound: DeckSound? = null

    /** The network's side of every YouTube track, for the stream status. */
    private val traffic = StreamTraffic(SystemClock::elapsedRealtime)

    /** The current song's stream status, sent to the app's own controllers ([SessionCommands.STREAM_STATUS]). */
    private lateinit var streamStatus: StreamStatusFeature
    private lateinit var effects: AudioEffectSession

    /** Music videos' pictures and the Song / Video switch; null without the YouTube Music engine. */
    private var videoMode: VideoModeFeature? = null
    private val features = mutableListOf<ServiceFeature>()
    private val repeatPersistence by lazy { RepeatPersistence(deps.settings) { !party.inParty } }

    override fun onCreate() {
        super.onCreate()
        deps = (application as PlaybackDependencies.Provider).playbackDependencies
        PlaybackSetup.init(this, deps.settings)
        deps.startOnline()

        setMediaNotificationProvider(
            LockScreenNotifications(
                DefaultMediaNotificationProvider.Builder(this)
                    .setChannelId(CHANNEL_ID)
                    .setChannelName(R.string.playback_channel_name)
                    .build()
                    .apply { setSmallIcon(deps.icons.small) },
            ) { deps.settings[Keys.LOCK_SCREEN_CONTROLS] },
        )

        effects = AudioEffectSession(this)
        val cache = deps.audioCache
        // Where both decks read from: files, the song cache and YouTube Music's streams.
        val sources: MediaSource.Factory? = if (deps.online) {
            val streams = VideoStreams()
            videoMode = VideoModeFeature(
                counterparts = Counterparts.Online,
                pictures = streams,
                preferSongs = { deps.settings[Keys.PREFER_AUDIO_VERSIONS] },
                maxHeight = { VideoQuality.maxHeightFor(deps.runtime.network.value, deps.settings[Keys.STREAM_QUALITY_MOBILE]) },
                clock = SystemClock::elapsedRealtime,
                publish = { sendVideoOffer(it, null) },
                elsewhere = { deps.cast?.away == true },
            )
            VideoMediaSources(
                StreamingMediaSources.factory(this, deps.streamSources, cache, traffic, deps.downloads),
                VideoMediaSources.pictureSources(streams),
            )
        } else if (cache != null) {
            StreamingMediaSources.factory(this, deps.streamSources, cache, traffic, deps.downloads)
        } else {
            null
        }
        val sound = DeckSound(deps.settings, deps.runtime, SongLoudness(this), deps.loudnessDb)
        sound.start(scope, getSystemService(AudioManager::class.java))
        deckSound = sound
        fun newDeck(ownsSession: Boolean): ExoPlayer =
            if (sources != null) {
                PlayerFactory.build(this, ownsSession, sources, sound = sound, tv = castClock)
            } else {
                PlayerFactory.build(this, ownsSession, sound = sound, tv = castClock)
            }
        val exo = newDeck(true)
        deck = exo
        partySync = deps.party?.takeIf { deps.online }?.let { PartySync(scope, it, { deck }, SystemClock::elapsedRealtime, partyHooks) }
        castSync = deps.cast?.let { cast ->
            CastSync(
                scope = scope,
                session = cast,
                deck = { deck },
                clock = castClock,
                server = CastServer(StreamingMediaSources.dataSources(this, deps.streamSources, cache, downloads = deps.downloads), contentResolver::openInputStream),
                inspect = { insideOf(this, it) },
                nowMs = SystemClock::elapsedRealtime,
                hooks = castHooks,
                stopsAfterSong = { deps.sleepTimer.afterTrack.value },
            )
        }
        // Not in a party, where all phones stop together; nor where the deck's volume isn't what is heard.
        pauseFade = PauseFade(
            scope,
            allowed = { deps.settings[Keys.PAUSE_FADE] && !party.inParty && !DirectOutput.status.value.active && deps.cast?.away != true },
            length = { deps.settings[Keys.PAUSE_FADE_MS].toLong() },
        )
        transition = Crossfade(
            scope = scope,
            settings = deps.settings,
            sleepTimer = deps.sleepTimer,
            deck = { deck },
            buildSpare = { newDeck(false).also { PlayerFactory.applySettings(it, deps.settings) } },
            // Not in a party, where every phone reaches the next song at the same moment. Not to a DAC that gets the samples as they are:
            // it has room for one song, and a fade would change them. Nor on a TV, which plays one song at a time.
            blends = { !party.inParty && PictureUris.pictureHeightOf(it.localConfiguration?.uri?.toString()) == null && !DirectOutput.status.value.active && deps.cast?.away != true },
            handOver = ::handOver,
            sound = sound,
            pausing = { pauseFade.pausing },
        )
        bounded = BoundedContexts(
            scope = scope,
            player = { deck },
            party = party,
            remote = remote,
            transition = transition,
            continuation = null,
            isUndoRestoring = { queueEditor.isRestoring(it) },
            onShuffleChanged = ::publishButtons,
        )
        lastPlayed = LastPlayedFeature(bounded, party)
        queueEditor = QueueEditor(
            context = this,
            scope = scope,
            player = { deck },
            sessionPlayer = { inner },
            bounded = bounded,
            party = party,
            remote = remote,
            transition = transition,
            settings = deps.settings,
            runtime = deps.runtime,
            saveQueueNow = { lastPlayed.saveQueueNow(it) },
            publishQueueRefresh = ::publishQueueRefresh,
        )
        recovery = PlaybackRecovery(
            scope = scope,
            player = { deck },
            isOffline = { deps.runtime.network.value == NetworkState.OFFLINE },
            awaitOnline = { deps.runtime.network.first { it != NetworkState.OFFLINE } },
            manualOffline = { deps.runtime[OFFLINE_REASON] == OfflineReason.OFFLINE_MODE },
            discard = { mediaId, keepComplete -> cache?.let { withContext(Dispatchers.IO) { it.discard(mediaId, keepComplete) } } },
            onUnplayable = { title, reason ->
                deps.runtime[PlaybackRuntime.UNPLAYABLE_NOTICE] = UnplayableNotice(title, UnplayableNotice.kindOf(reason), ++unplayableNotices)
            },
        )
        QueueShuffle.isTransitioning = transition::isTransitioning

        deps.runtime[PlaybackRuntime.AUDIO_SESSION_ID] = exo.audioSessionId
        PlayerFactory.applySettings(exo, deps.settings)
        QueueShuffle.setEnabled(deps.settings[Keys.SHUFFLE_ENABLED])
        lastPlayed.restore(exo)
        addDeckListener(listener)
        addDeckListener(repeatPersistence)

        val sessionPlayer = newSessionPlayer(exo)
        inner = sessionPlayer
        val outer = SwappablePlayer(sessionPlayer)
        outer.onVideoOutput = { attached -> videoMode?.onSurface(attached) }
        facade = outer
        outer.addListener(pausedRest)
        session = MediaLibrarySession.Builder(this, outer, SessionCallback(this))
            .setId(SESSION_ID)
            .setSessionActivity(deps.sessionActivity(this))
            .setBitmapLoader(ReadableCover(CacheBitmapLoader(DataSourceBitmapLoader.Builder(this).build())))
            .setSessionExtras(slotReservations())
            .build()
        refreshButtons()

        // Shuffle is changed by the queue edit itself (here, or by a page through a command): the buttons and the controllers follow.
        scope.launch {
            QueueShuffle.enabled.collect { enabled ->
                refreshButtons()
                inner?.onShuffleChanged(enabled)
                tellCars()
            }
        }

        features += PlayerSettingsFeature()
        features += bluetoothStart
        features += DirectOutputFeature { cameOrWent -> inner?.onOwnVolumeChanged(cameOrWent) }
        features += SleepTimerFeature(deps.sleepTimer)
        features += lastPlayed
        deps.favourites?.let { features += FavouritesFeature(it) }
        deps.listening?.let { store ->
            store.warmUp()
            features += ListeningFeature(
                ListeningRecorder(
                    store,
                    clock = SystemClock::elapsedRealtime,
                    enabled = { !deps.settings[Keys.HISTORY_PAUSED] },
                    enricher = deps.trackEnricher,
                ),
            )
        }
        cache?.let { features += ReadAheadFeature(it, downloaded = { id -> deps.downloads?.fileFor(id) != null }) }
        features += StreamLoadingFeature(isDownloaded = { id -> deps.downloads?.fileFor(id) != null })
        // Offline the queue steps over what is not on the phone: downloads and songs whole in the song cache play.
        features += OfflineSkipFeature(isReady = { id -> deps.downloads?.fileFor(id) != null || cache?.fullyCached?.value?.contains(id) == true })
        streamStatus = StreamStatusFeature(
            traffic = traffic,
            cache = cache,
            clock = SystemClock::elapsedRealtime,
            recovery = { recovery.state to recovery.attempt },
            publish = { sendStreamStatus(it, null) },
            downloads = deps.downloads,
        )
        features += streamStatus
        if (deps.online) {
            features += onlineFeatures(deps.settings, clearContext = { bounded.clear() }, keepVideo = { videoMode?.keepsVideo(it) == true }, holdAutoplay = deps.sleepTimer.afterQueue)
        }
        videoMode?.let { features += it }
        deps.lyrics?.let { lyrics ->
            features += LyricsPrefetch(lyrics) { item ->
                val song = item.toSong()
                LyricsTrack.of(song, downloadedUri = deps.downloads?.fileFor(song.videoId)?.uri)
            }
        }
        features += deps.appFeatures()
        features.forEach { it.onAttach(this) }
        partySync?.let {
            addDeckListener(it)
            it.attach()
        }
        castSync?.let {
            addDeckListener(it)
            it.attach()
        }
        transition.start()

        // Lock-screen controls turned on or off in Settings: the notification is posted again with its new visibility.
        scope.launch { deps.settings.flow(Keys.LOCK_SCREEN_CONTROLS).drop(1).collect { triggerNotificationUpdate() } }

        // One progress tick for every feature, only while sound comes out.
        scope.launch {
            while (isActive) {
                delay(PlaybackEvent.PROGRESS_TICK_MS)
                if (deck?.isPlaying == true) eventFlow.tryEmit(PlaybackEvent.Tick)
            }
        }
    }

    private val buttonStart by lazy { ButtonStart(this, scope, CHANNEL_ID, deps.icons.small, ::isPlaybackOngoing) }
    private val pausedRest by lazy { PausedRest(this) { facade } }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val answer = super.onStartCommand(intent, flags, startId)
        if (intent?.action == Intent.ACTION_MEDIA_BUTTON) buttonStart.onButton()
        return answer
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    /**
     * Swiped away from Recents: playback stops with it, unless Settings say to keep playing ([Keys.STOP_ON_TASK_REMOVED]). A widget's
     * settings tidied away by Android are not the app swiped away: the song goes on.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (SideWindow.isOne(this, rootIntent)) return
        buttonStart.settle()
        super.onTaskRemoved(rootIntent)
        if (deps.settings[Keys.STOP_ON_TASK_REMOVED]) {
            if (party.inParty) deps.party?.leave()
            deck?.stop()
            stopSelf()
        }
    }

    override fun onDestroy() {
        pausedRest.release()
        castSync?.detach()
        partySync?.detach()
        features.asReversed().forEach { it.onDetach() }
        features.clear()
        videoMode = null
        transition.release()
        recovery.release()
        queueEditor.release()
        effects.close()
        deckSound?.release()
        deck?.let {
            lastPlayed.saveQueue(it)
            lastPlayed.savePlaybackState(it)
        }
        bounded.cancelJobs()
        scope.cancel()
        QueueShuffle.isTransitioning = null
        session?.release()
        session = null
        deckListeners.toList().forEach(::removeDeckListener)
        // Releases the inner layer and with it the deck, once.
        facade?.release()
        facade = null
        inner = null
        deck = null
        deps.runtime[PlaybackRuntime.AUDIO_SESSION_ID] = 0
        super.onDestroy()
    }

    /** What a listening session puts aside here, and gives back. */
    private val partyHooks = object : PartySync.Hooks {
        override fun beforeEnter() {
            // In a session every phone plays for itself.
            castSync?.comeHome()
            deck?.takeIf { it.mediaItemCount > 0 }?.let { lastPlayed.saveQueueNow(it) }
        }

        override fun onEnter() {
            val exo = deck ?: return
            transition.cancelVisual()
            exo.repeatMode = Player.REPEAT_MODE_OFF
            exo.skipSilenceEnabled = false
            exo.playbackParameters = PlaybackParameters.DEFAULT
            videoMode?.onParty()
        }

        override fun onLeave(ownQueue: Boolean) {
            val exo = deck ?: return
            PlayerFactory.applySettings(exo, deps.settings)
            if (ownQueue) {
                bounded.forget()
                lastPlayed.restore(exo)
            } else {
                // Theirs from now on, in place of what was saved before the session.
                if (!bounded.active) bounded.clear()
                lastPlayed.saveQueue(exo)
            }
            videoMode?.onParty()
            refreshButtons()
        }

        override fun onTaken() = bounded.forget()
        override fun onLetGo(rows: List<MediaItem>) = bounded.letGo(rows)

        override fun onCleared() {
            if (bounded.active) bounded.ended = true
        }

        override fun onShownChanged() {
            facade?.refresh()
        }
    }

    /** What is put aside while the songs sound on a TV, and taken up again: there they play as they are, one after the other. */
    private val castHooks = object : CastSync.Hooks {
        override val mayLeave: Boolean get() = !party.inParty

        override fun onAway() {
            val exo = deck ?: return
            transition.cancelVisual()
            exo.skipSilenceEnabled = false
            exo.playbackParameters = PlaybackParameters.DEFAULT
            // The phone is quiet: other apps may sound, and headphones pulled out change nothing.
            SwappablePlayer.setSessionOwner(exo, PlayerFactory.AUDIO_ATTRIBUTES, owns = false)
            videoMode?.onElsewhere()
            facade?.refresh()
        }

        override fun onBack() {
            val exo = deck ?: return
            PlayerFactory.applySettings(exo, deps.settings)
            SwappablePlayer.setSessionOwner(exo, PlayerFactory.AUDIO_ATTRIBUTES, owns = true)
            videoMode?.onElsewhere()
            facade?.refresh()
        }

        override fun onVolume(cameOrWent: Boolean) {
            inner?.onOwnVolumeChanged(cameOrWent)
        }

        override fun onShownChanged() {
            facade?.refresh()
        }
    }

    override fun addDeckListener(listener: Player.Listener) {
        deckListeners += listener
        deck?.addListener(listener)
    }

    override fun removeDeckListener(listener: Player.Listener) {
        deckListeners -= listener
        deck?.removeListener(listener)
    }

    override fun addDeckAnalytics(listener: AnalyticsListener) {
        deckAnalytics += listener
        deck?.addAnalyticsListener(listener)
    }

    override fun removeDeckAnalytics(listener: AnalyticsListener) {
        deckAnalytics -= listener
        deck?.removeAnalyticsListener(listener)
    }

    /**
     * A crossfade starts: the session, audio focus and everything listening move from the [outgoing] deck, which only plays its song
     * out now, to the [incoming] one, already playing the next song with the same queue around it. Listeners then hear what they
     * would have heard had one player moved on by itself.
     */
    private fun handOver(outgoing: ExoPlayer, incoming: ExoPlayer) {
        val facade = facade ?: return
        facade.adopt(
            outgoing,
            incoming,
            PlayerFactory.AUDIO_ATTRIBUTES,
            moveListeners = {
                for (hears in deckListeners) {
                    outgoing.removeListener(hears)
                    incoming.addListener(hears)
                }
                for (hears in deckAnalytics) {
                    outgoing.removeAnalyticsListener(hears)
                    incoming.addAnalyticsListener(hears)
                }
                deck = incoming
            },
            wrap = { newSessionPlayer(it).also { player -> inner = player } },
        )
        val changed = Player.Events(
            FlagSet.Builder().addAll(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_MEDIA_METADATA_CHANGED, Player.EVENT_IS_PLAYING_CHANGED).build(),
        )
        for (hears in deckListeners.toList()) {
            hears.onMediaItemTransition(incoming.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
            hears.onIsPlayingChanged(incoming.isPlaying)
            hears.onEvents(incoming, changed)
        }
    }

    private fun newSessionPlayer(exo: ExoPlayer) = SessionPlayer(
        exo,
        party = party,
        remote = remote,
        transition = transition,
        cast = deps.cast,
        fade = pauseFade,
        onUserIntent = {
            queueEditor.invalidate()
            party.onLocalIntent()
            recovery.onListenerAction()
        },
        shuffleEnabled = { QueueShuffle.enabled.value },
        onShuffleRequest = ::toggleShuffle,
        onRowsMoved = bounded::letGo,
    )

    /**
     * Keeps Previous and Next in their places even when there is nowhere to go. Without these, Media3 and the system's media controls
     * move the first custom button into an unavailable Previous or Next slot: on the last song of a queue, Shuffle would sit where
     * Next was. Queue refreshes copy these extras before adding theirs, so they stay set.
     */
    private fun slotReservations() = Bundle().apply {
        putBoolean(MediaConstants.EXTRAS_KEY_SLOT_RESERVATION_SEEK_TO_PREV, true)
        putBoolean(MediaConstants.EXTRAS_KEY_SLOT_RESERVATION_SEEK_TO_NEXT, true)
    }

    /** The session's Favourite, Shuffle and Repeat buttons as they stand now. */
    internal fun buttons(): List<CommandButton> = MediaButtonPreferences.buttons(
        this,
        deps.icons,
        QueueShuffle.enabled.value,
        deck?.repeatMode ?: Player.REPEAT_MODE_OFF,
        favourite = favouriteSong()?.let { song -> deps.favourites?.isFavourite(song) },
    )

    /** The current song, if the Favourite button applies to it: favourites are there and it is a file or a YouTube Music track. */
    private fun favouriteSong(): Song? {
        if (deps.favourites == null) return null
        return deck?.currentMediaItem?.toSong()?.takeIf(::canFavourite)
    }

    /** The Favourite button: the current song into or out of the favourites; the buttons follow once the store has it. */
    fun toggleFavourite() {
        val store = deps.favourites ?: return
        val song = favouriteSong() ?: return
        scope.launch {
            store.toggle(song)?.let { favourite -> deps.likeSync?.changed(song, favourite) }
            refreshButtons()
        }
    }

    override fun refreshButtons() = publishButtons()

    /**
     * In a bounded context AutoPlay waits for its last track, and for its continuation to have nothing more to give; one the listener
     * cleared has nothing more to give.
     */
    override fun autoplayAllowed(): Boolean {
        if (!bounded.active || bounded.ended) return true
        val window = bounded.window ?: return true
        val state = bounded.registry.snapshot()?.continuationState ?: return true
        return BoundedQueuePlanner.autoplayEligible(window, state, deck?.repeatMode == Player.REPEAT_MODE_ALL)
    }

    /**
     * Publishes [buttons] to every controller, and to the notification's controller on its own: only that call republishes the
     * platform session's state at once, which is what the system's media controls draw.
     */
    private fun publishButtons() {
        val session = session ?: return
        val buttons = buttons()
        session.setMediaButtonPreferences(buttons)
        session.mediaNotificationControllerInfo?.let { session.setMediaButtonPreferences(it, buttons) }
    }

    /** A row's tier changed in place: controllers rebuild that row (see PlaybackClient's queue refresh). */
    private fun publishQueueRefresh(entryId: String, mediaId: String, tier: QueueTier) {
        val session = session ?: return
        val extras = Bundle(session.sessionExtras)
        extras.putLong(EXTRA_QUEUE_REFRESH_REVISION, extras.getLong(EXTRA_QUEUE_REFRESH_REVISION, 0L) + 1L)
        extras.putString(EXTRA_QUEUE_REFRESH_ENTRY_ID, entryId)
        extras.putString(EXTRA_QUEUE_REFRESH_MEDIA_ID, mediaId)
        extras.putString(EXTRA_QUEUE_REFRESH_TIER, tier.name)
        session.setSessionExtras(extras)
    }

    // The stream status: sent only to OneMusic's own screens, never to the system's media controls or the notification.

    private fun isAppScreen(session: MediaSession, controller: MediaSession.ControllerInfo): Boolean =
        controller.packageName == packageName && !session.isMediaNotificationController(controller) &&
            controller.controllerVersion != MediaSession.ControllerInfo.LEGACY_CONTROLLER_VERSION

    /** A controller came or went: the status is worked out only while one of the app's own screens listens. */
    internal fun onControllersChanged(connected: MediaSession.ControllerInfo?, gone: MediaSession.ControllerInfo? = null) {
        val session = session ?: return
        // A car shows the song's name, not the line that stood there a moment ago.
        if (connected != null && session.isCar(connected)) facade?.say(null)
        if (!::streamStatus.isInitialized) return
        streamStatus.setWatching(session.connectedControllers.any { it != gone && isAppScreen(session, it) })
        // A screen that has just connected hears the status at once, not at the next change.
        if (connected != null && isAppScreen(session, connected)) {
            sendStreamStatus(streamStatus.current, connected)
            videoMode?.let { sendVideoOffer(it.current, connected) }
        }
    }

    /** The Song / Video switch's state, to the app's own screens only ([SessionCommands.VIDEO_OFFER]). */
    private fun sendVideoOffer(offer: VideoOffer, to: MediaSession.ControllerInfo?) {
        val session = session ?: return
        val args = offer.toBundle()
        val command = SessionCommands.command(SessionCommands.VIDEO_OFFER)
        if (to != null) {
            session.sendCustomCommand(to, command, args)
            return
        }
        for (controller in session.connectedControllers) {
            if (isAppScreen(session, controller)) session.sendCustomCommand(controller, command, args)
        }
    }

    private fun sendStreamStatus(status: StreamStatus, to: MediaSession.ControllerInfo?) {
        val session = session ?: return
        val args = status.toBundle()
        val command = SessionCommands.command(SessionCommands.STREAM_STATUS)
        if (to != null) {
            session.sendCustomCommand(to, command, args)
            return
        }
        for (controller in session.connectedControllers) {
            if (isAppScreen(session, controller)) session.sendCustomCommand(controller, command, args)
        }
    }

    // The session's custom commands (SessionCallback).

    internal fun startBoundedContext(handoffToken: String?) {
        if (refused()) return
        party.onLocalIntent()
        // It goes to the player itself, past SessionPlayer: what failed before is not held against the list chosen now.
        recovery.onListenerAction()
        bounded.start(handoffToken)
    }

    /** Runs a queue edit of the queue page's ([QueueEditor.run]); a party hears of it. */
    internal suspend fun editQueue(action: String, args: Bundle): Boolean {
        if (refused()) return false
        party.onLocalIntent()
        return queueEditor.run(action, args).also { done -> if (done) party.onLocalIntent() }
    }

    internal fun clearBoundedContext() = bounded.clear()

    /** Now Playing's Song / Video switch for the current track. */
    internal fun setVideoMode(video: Boolean) {
        videoMode?.setMode(video)
    }

    /** Now Playing is open: the current song's music video is looked up ahead. */
    internal fun prepareVideo() {
        videoMode?.prepare()
    }

    /** The radio of [seed] ([RadioFeature]); [RadioResult.FAILED] without the YouTube Music engine. */
    internal suspend fun startRadio(seed: Song): RadioResult {
        if (refused()) return RadioResult.FAILED
        recovery.onListenerAction()
        return features.filterIsInstance<RadioFeature>().firstOrNull()?.start(seed) ?: RadioResult.FAILED
    }

    /** Shuffle from any surface: a bounded context reorders its window, any other queue is reordered in place. */
    /** Whether only a party's host may do this, which the listener is then told. */
    private fun refused(): Boolean = party.controlsLocked.also { if (it) party.onRefused() }

    internal fun toggleShuffle() {
        if (refused()) return
        party.onLocalIntent()
        transition.cancelVisual()
        if (bounded.toggleShuffle()) return
        // A party's queue is the party's, not the album last played here.
        if (party.inParty) QueueShuffle.clearCanonicalContext()
        deck?.let(QueueShuffle::toggle)
        refreshButtons()
    }

    /** [song]'s info was edited: the queue shows it, now and further down, and with [fileMoved] its file is opened again ([EditedSong]). */
    internal fun songChanged(song: Song, fileMoved: Boolean) {
        val exo = deck ?: return
        bounded.songChanged(song)
        EditedSong.apply(exo, song, fileMoved)
        lastPlayed.saveQueue(exo)
    }

    /** Shuffle or repeat asked for from a car over Bluetooth ([CarModes]). */
    internal fun setCarModes(args: Bundle) {
        CarModes.shuffleIn(args)?.let { on -> if (on != QueueShuffle.enabled.value) toggleShuffle() }
        CarModes.repeatIn(args)?.let { mode -> facade?.repeatMode = mode }
    }

    private fun tellCars() {
        session?.broadcastCustomCommand(SessionCommands.command(CarModes.ACTION), CarModes.state(QueueShuffle.enabled.value, deck?.repeatMode ?: Player.REPEAT_MODE_OFF))
    }

    /** Repeat's next setting, through the session's player as the listener's own change. */
    internal fun cycleRepeat() {
        val player = facade ?: return
        player.repeatMode = nextRepeatMode(player.repeatMode)
    }

    /** The live queue around its current track, for resuming; null when the player holds nothing. */
    internal fun liveQueue(): MediaSession.MediaItemsWithStartPosition? {
        val exo = deck ?: return null
        val count = exo.mediaItemCount
        if (count == 0) return null
        val currentIndex = exo.currentMediaItemIndex.coerceIn(0, count - 1)
        val range = LastPlayed.window(count, currentIndex)
        return MediaSession.MediaItemsWithStartPosition(
            ImmutableList.copyOf(range.map(exo::getMediaItemAt)),
            currentIndex - range.first,
            exo.currentPosition.coerceAtLeast(0L),
        )
    }

    private val bluetoothStart = BluetoothStart()

    /** A play button that a car or headset pressed by itself as it connected, with that turned off in Settings. */
    internal fun refusesButton(intent: Intent): Boolean = deck?.playWhenReady != true && bluetoothStart.refuses(intent)

    /** The track that played last, as the system's resume card shows it. */
    internal fun recentItem(): MediaItem? =
        deck?.currentMediaItem ?: LastPlayed.load()?.let { it.songs.getOrNull(it.index)?.toMediaItem() }

    internal suspend fun resumptionFallback(): List<Song> = deps.resumptionFallback()

    internal fun carLibrary(): CarLibrary? = deps.carLibrary

    /** The songs an assistant's request means. */
    internal suspend fun songsFor(request: SpokenRequest): List<Song> = deps.spokenSongs(request)

    private var lyricsAnswer: Job? = null

    /** One UI asked for the playing song's lyrics ([SystemLyrics]): looked up as Now Playing's are, and sent once. */
    internal fun answerLyrics(requested: String?) {
        val lyrics = deps.lyrics ?: return
        val item = deck?.currentMediaItem ?: return
        val mediaId = item.mediaId
        if (!SystemLyrics.isFor(requested, mediaId)) return
        lyricsAnswer?.cancel()
        lyricsAnswer = scope.launch {
            val song = item.toSong()
            val found = lyrics.forTrack(LyricsTrack.of(song, downloadedUri = deps.downloads?.fileFor(song.videoId)?.uri)) as? LyricsResult.Found
            if (deck?.currentMediaItem?.mediaId != mediaId) return@launch
            session?.broadcastCustomCommand(
                SessionCommands.command(SystemLyrics.RESULT),
                SystemLyrics.answer(mediaId, SystemLyrics.text(HindiLetters.write(found?.lines.orEmpty(), HindiLetters.Letters.of(deps.settings[Keys.LYRICS_HINDI])))),
            )
        }
    }

    private val listener = object : Player.Listener {

        override fun onEvents(player: Player, events: Player.Events) {
            val active = deck ?: return
            if (player === active) {
                if (events.onlyVolume()) return
                effects.update(active)
                queueEditor.onEvents(active)
                transition.onDeckEvents(active, events)
            } else {
                queueEditor.checkValidity()
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val exo = deck ?: return
            if (isPlaying) recovery.onPlaying(exo.currentMediaItem?.mediaId)
            eventFlow.tryEmit(PlaybackEvent.PlayingChanged(isPlaying))
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                queueEditor.invalidate()
                transition.onSeek()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            queueEditor.invalidate()
            val exo = deck ?: return
            onTrackBecameCurrent(
                exo,
                mediaItem,
                previousEnded = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT,
            )
            // Rows of the user's queue that have played leave it, so repeat-all loops only the context.
            if (!queueEditor.isRestoring(exo)) QueueCoordinator.consumePlayedUserQueue(exo)
        }

        override fun onPlayerError(error: PlaybackException) {
            val exo = deck ?: return
            // A music video's picture that fails gives way to the song's audio alone, before any other recovery.
            if (videoMode?.onPlayerError(error) == true) return
            recovery.recoverFrom(error, exo)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) eventFlow.tryEmit(PlaybackEvent.QueueEnded)
        }

        /**
         * Repeat itself is stored by [RepeatPersistence]. Entering repeat-all with a bounded context lines up the context's next
         * cycle before the player can wrap into history.
         */
        override fun onRepeatModeChanged(repeatMode: Int) {
            queueEditor.invalidate()
            if (repeatMode == Player.REPEAT_MODE_ALL && bounded.active) bounded.scheduleTopUp()
            refreshButtons()
            tellCars()
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            queueEditor.checkValidity()
            if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) eventFlow.tryEmit(PlaybackEvent.QueueChanged)
        }
    }

    /**
     * Another track became current: a bounded context's cursor follows, history beyond what is kept leaves the player (rotated to
     * the end under repeat-all, so the loop goes on), the context is topped up, and features hear of it.
     */
    private fun onTrackBecameCurrent(exo: ExoPlayer, item: MediaItem?, previousEnded: Boolean) {
        bounded.syncCursor(exo, item)
        if (bounded.active && !party.inParty) bounded.saveSnapshot(exo)
        val expired = queueHistoryTrimCount(exo.currentMediaItemIndex)
        if (expired > 0 && !queueEditor.isRestoring(exo)) {
            when {
                // The window owns a bounded context's cycles: rotated rows would come back ahead of its cursor.
                bounded.active && !bounded.ended -> exo.removeMediaItems(0, expired)
                // A sleep timer waits for the end of the queue: rows put back there would never let it come.
                exo.repeatMode == Player.REPEAT_MODE_ALL -> if (!deps.sleepTimer.afterQueue.value) exo.rotateExpiredHistory(expired)
                else -> exo.removeMediaItems(0, expired)
            }
        }
        bounded.scheduleTopUp()
        recovery.onTrackBecameCurrent(item?.mediaId)
        // Straight on from the song before: nothing else says that this one began to play.
        if (previousEnded && exo.isPlaying) recovery.onPlaying(item?.mediaId)
        eventFlow.tryEmit(PlaybackEvent.TrackChanged(item, previousEnded))
    }

    companion object {
        /** The playback notification's channel. */
        const val CHANNEL_ID = "onemusic_playback"

        /** The media session's id. */
        const val SESSION_ID = "onemusic"

        private const val EVENT_BUFFER = 64
    }
}
