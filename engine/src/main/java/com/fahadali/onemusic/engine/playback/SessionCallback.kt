package com.fahadali.onemusic.engine.playback

import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.fahadali.onemusic.engine.R
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.queue.BoundedQueuePlanner
import com.fahadali.onemusic.engine.playback.queue.LastPlayed
import com.fahadali.onemusic.engine.playback.stream.YouTubeUris
import com.google.common.collect.ImmutableList
import androidx.core.os.bundleOf
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The media session's answers to its controllers: who may connect and with which commands, the custom commands, turning
 * controllers' items into playable ones, and what to play when a headset button or the system's media controls ask to resume.
 *
 * A controller that is neither OneMusic, nor the phone's own media surfaces, nor a car or assistant is refused outright
 * ([isControllerAllowed]). Cars browse [CarTree]; the system's resume card reads the "recent" root.
 */
@OptIn(UnstableApi::class)
internal class SessionCallback(private val service: PlaybackService) : MediaLibrarySession.Callback {

    override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
        val allowed = isControllerAllowed(
            packageName = controller.packageName,
            ownPackage = service.packageName,
            trusted = controller.isTrusted || readsNotifications(service, controller.packageName),
            automotive = session.isAutomotiveController(controller),
            autoCompanion = session.isAutoCompanionController(controller),
        )
        if (!allowed) return MediaSession.ConnectionResult.reject()
        val own = controller.packageName == service.packageName
        val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
        (if (own) SessionCommands.ACTIONS else SessionCommands.BUTTON_ACTIONS).forEach { commands.add(SessionCommands.command(it)) }
        if (!own) commands.add(SessionCommands.command(SystemLyrics.REQUEST)).add(SessionCommands.command(CarModes.ACTION))
        return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            .setAvailableSessionCommands(commands.build())
            .setMediaButtonPreferences(service.buttons())
            .build()
    }

    override fun onPostConnect(session: MediaSession, controller: MediaSession.ControllerInfo) {
        service.onControllersChanged(controller)
    }

    /** True: the button is dealt with, by passing it over. */
    override fun onMediaButtonEvent(session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: Intent): Boolean = service.refusesButton(intent)

    override fun onDisconnected(session: MediaSession, controller: MediaSession.ControllerInfo) {
        service.onControllersChanged(null, gone = controller)
    }

    override fun onCustomCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle,
    ): ListenableFuture<SessionResult> {
        when (val action = customCommand.customAction) {
            SessionCommands.QUEUE_MOVE_TO_USER,
            SessionCommands.QUEUE_REPLAY_HISTORY,
            SessionCommands.QUEUE_REMOVE_WITH_UNDO,
            SessionCommands.QUEUE_REMOVE_ENTRIES_WITH_UNDO,
            SessionCommands.QUEUE_CLEAR_WITH_UNDO,
            SessionCommands.QUEUE_CLEAR_UPCOMING_WITH_UNDO,
            SessionCommands.QUEUE_UNDO,
            -> {
                val copy = Bundle(args)
                return service.scope.future {
                    SessionResult(
                        if (service.editQueue(action, copy)) SessionResult.RESULT_SUCCESS else SessionError.ERROR_INVALID_STATE,
                    )
                }
            }
            SessionCommands.START_RADIO -> {
                val seed = args.getBundle(SessionCommands.EXTRA_RADIO_SEED)?.let(::songFromBundle)
                    ?: return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
                return service.scope.future {
                    val result = service.startRadio(seed)
                    SessionResult(SessionResult.RESULT_SUCCESS, bundleOf(SessionCommands.EXTRA_RADIO_RESULT to result.name))
                }
            }
            SessionCommands.START_BOUNDED_CONTEXT -> service.startBoundedContext(args.getString(SessionCommands.EXTRA_BOUNDED_CONTEXT_TOKEN))
            SessionCommands.CLEAR_BOUNDED_CONTEXT -> service.clearBoundedContext()
            SessionCommands.TOGGLE_SHUFFLE -> service.toggleShuffle()
            SessionCommands.CYCLE_REPEAT -> service.cycleRepeat()
            SessionCommands.TOGGLE_FAVORITE -> service.toggleFavourite()
            SessionCommands.SET_VIDEO_MODE -> service.setVideoMode(args.getBoolean(SessionCommands.EXTRA_VIDEO_ON))
            SessionCommands.PREPARE_VIDEO -> service.prepareVideo()
            SessionCommands.SONG_CHANGED -> {
                val song = args.getBundle(SessionCommands.EXTRA_SONG)?.let(::songFromBundle)
                    ?: return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
                service.songChanged(song, args.getBoolean(SessionCommands.EXTRA_FILE_MOVED))
            }
            CarModes.ACTION -> service.setCarModes(args)
            SystemLyrics.REQUEST -> service.answerLyrics(args.getString(SystemLyrics.EXTRA_MEDIA_ID))
            else -> return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
        }
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
    }

    override fun onSetMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = service.scope.future(Dispatchers.IO) {
        val request = spokenRequest(mediaItems)
        // "Play some music": what the headset's play button would play.
        if (request?.anything == true) return@future withContext(Dispatchers.Main) { resumption() }
        // A song tapped in a car: its folder plays from there.
        mediaItems.singleOrNull()?.let { car?.context(it.mediaId) }?.let { (songs, at) ->
            val window = LastPlayed.window(songs.size, at)
            return@future MediaSession.MediaItemsWithStartPosition(ImmutableList.copyOf(window.map { songs[it].toMediaItem() }), at - window.first, 0L)
        }
        val resolved = request?.let { songsFor(it) } ?: resolveMediaItems(mediaItems)
        MediaSession.MediaItemsWithStartPosition(
            ImmutableList.copyOf(resolved),
            startIndex.coerceIn(0, (resolved.size - 1).coerceAtLeast(0)),
            startPositionMs.coerceAtLeast(0L),
        )
    }

    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: List<MediaItem>,
    ): ListenableFuture<List<MediaItem>> = service.scope.future(Dispatchers.IO) {
        spokenRequest(mediaItems)?.let { songsFor(it) } ?: resolveMediaItems(mediaItems)
    }

    /**
     * A request that names its music only in words (an assistant's "play …", which Media3 passes on as one item with a search query);
     * null for any other.
     */
    private fun spokenRequest(mediaItems: List<MediaItem>): SpokenRequest? {
        val item = mediaItems.singleOrNull() ?: return null
        val requested = item.requestMetadata
        val query = requested.searchQuery ?: return null
        if (requested.mediaUri != null || item.localConfiguration != null) return null
        return SpokenRequest.of(query, requested.extras)
    }

    /**
     * The songs [request] means. With none the request is refused, which leaves the queue as it was: an item with no address to play
     * from would stop the player.
     */
    private suspend fun songsFor(request: SpokenRequest): List<MediaItem> =
        service.songsFor(request).take(BoundedQueuePlanner.MAX_PHYSICAL_CONTEXT).map { it.toMediaItem() }
            .filter { it.localConfiguration != null }
            .ifEmpty { throw UnsupportedOperationException("nothing found to play") }

    /**
     * What to play when a headset's play button or the system's resume card asks and nothing is loaded: the live queue around its
     * current track (the service restores the saved queue when it starts), else the saved queue, else the songs on the phone.
     */
    override fun onPlaybackResumption(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        isForPlayback: Boolean,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = service.scope.future { resumption() }

    private suspend fun resumption(): MediaSession.MediaItemsWithStartPosition {
        service.liveQueue()?.let { return it }
        LastPlayed.load()?.let { last ->
            return MediaSession.MediaItemsWithStartPosition(
                ImmutableList.copyOf(last.songs.map { it.toMediaItem() }),
                last.index,
                last.positionMs,
            )
        }
        val fallback = runCatching { service.resumptionFallback() }.getOrDefault(emptyList())
            .take(BoundedQueuePlanner.MAX_PHYSICAL_CONTEXT)
            .map { it.toMediaItem() }
        return MediaSession.MediaItemsWithStartPosition(ImmutableList.copyOf(fallback), 0, 0L)
    }

    override fun onGetLibraryRoot(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<MediaItem>> {
        val recent = params?.isRecent == true
        val root = MediaItem.Builder()
            .setMediaId(if (recent) RECENT_ID else ROOT_ID)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(service.getString(if (recent) R.string.playback_recent else R.string.playback_channel_name))
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .build(),
            )
            .build()
        return Futures.immediateFuture(LibraryResult.ofItem(root, params))
    }

    /** The recent root holds the track that played last; the full browse tree comes with car support. */
    override fun onGetChildren(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        if (parentId == RECENT_ID) return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(listOfNotNull(service.recentItem())), params))
        val tree = car ?: return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.of(), params))
        return service.scope.future(Dispatchers.IO) { LibraryResult.ofItemList(ImmutableList.copyOf(tree.children(parentId, page, pageSize)), params) }
    }

    private val car: CarTree? by lazy { service.carLibrary()?.let(::CarTree) }

    /** The words looked for in a car, and what was found for them (it asks for the songs once it has been told there are some). */
    private var found: Pair<String, List<Song>> = "" to emptyList()

    override fun onSearch(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> {
        service.scope.launch {
            val songs = SpokenRequest.of(query, null).let { request -> withContext(Dispatchers.IO) { runCatching { service.songsFor(request) }.getOrDefault(emptyList()) } }
            found = query to songs
            session.notifySearchResultChanged(browser, query, songs.size, params)
        }
        return Futures.immediateFuture(LibraryResult.ofVoid())
    }

    override fun onGetSearchResult(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, page: Int, pageSize: Int, params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        val songs = found.takeIf { it.first == query }?.second.orEmpty()
        // These name their own address: a tap plays that song.
        val items = songs.drop(page * pageSize).take(pageSize).map { it.toMediaItem() }
        return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(items), params))
    }

    companion object {
        const val ROOT_ID = "root"
        const val RECENT_ID = "recent"

        /**
         * Items a controller sent, made playable: an item that already has a URI is kept; one opened from a file or a content URI
         * gets it as its URI; anything else is rebuilt from its metadata (a controller's copy of a queue row has lost its URI, but
         * its extras still name the file). An empty result keeps what was sent, so the player reports the failure.
         */
        fun resolveMediaItems(mediaItems: List<MediaItem>): List<MediaItem> {
            val resolved = mediaItems.map { item ->
                val requested = item.requestMetadata.mediaUri
                when {
                    item.localConfiguration != null -> item
                    requested != null && (requested.scheme == "content" || requested.scheme == "file") ->
                        item.buildUpon().setUri(requested).build()
                    // A YouTube Music track's own address: it is resolved to a stream when the player needs bytes.
                    YouTubeUris.videoIdOf(requested) != null -> item.buildUpon().setUri(requested).build()
                    else -> item.toSong().toMediaItem()
                }
            }
            return resolved.ifEmpty { mediaItems }
        }
    }
}
