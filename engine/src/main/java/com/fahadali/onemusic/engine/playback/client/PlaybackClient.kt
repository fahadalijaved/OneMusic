package com.fahadali.onemusic.engine.playback.client

import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.view.TextureView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.EXTRA_QUEUE_REFRESH_ENTRY_ID
import com.fahadali.onemusic.engine.playback.EXTRA_QUEUE_REFRESH_MEDIA_ID
import com.fahadali.onemusic.engine.playback.EXTRA_QUEUE_REFRESH_REVISION
import com.fahadali.onemusic.engine.playback.EXTRA_QUEUE_REFRESH_TIER
import com.fahadali.onemusic.engine.playback.SessionCommands
import com.fahadali.onemusic.engine.playback.stream.status.StreamHistory
import com.fahadali.onemusic.engine.playback.stream.status.StreamStatus
import com.fahadali.onemusic.engine.playback.video.VideoOffer
import com.fahadali.onemusic.engine.playback.queueEntryId
import com.fahadali.onemusic.engine.playback.queueTier
import com.fahadali.onemusic.engine.playback.toSong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The app's one connection to the playback service, shared by every screen. It is reference-counted: a screen holds it while it is
 * started ([bind] or [acquire]), and the connection closes [RELEASE_DELAY_MS] after the last one lets go, so turning the phone or
 * moving between pages never reconnects.
 *
 * It publishes [snapshot] (track, queue, play state, shuffle, repeat, speed; always whole) and [position] (the playhead with when
 * it was read). [position] also ticks every [TICK_MS] while playing, but only while something collects it.
 *
 * Main thread only, like the controller underneath.
 */
class PlaybackClient(
    private val connector: SessionConnector,
    private val scope: CoroutineScope,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    constructor(context: Context, scope: CoroutineScope) : this(SessionConnector.forService(context), scope)

    private val snapshotFlow = MutableStateFlow(PlayerSnapshot())
    private val positionFlow = MutableStateFlow(PositionReading())

    /** Playback as the screens show it. */
    val snapshot: StateFlow<PlayerSnapshot> = snapshotFlow.asStateFlow()

    /** The playhead, for views that show it moving. */
    val position: StateFlow<PositionReading> = positionFlow.asStateFlow()

    private val streamStatusFlow = MutableStateFlow(StreamStatus.NONE)

    /**
     * The current song's stream status as the service last sent it (about four a second at most while it changes). It may still be
     * about the song before: a screen compares [StreamStatus.mediaId] with the song it shows.
     */
    val streamStatus: StateFlow<StreamStatus> = streamStatusFlow.asStateFlow()

    private val videoOfferFlow = MutableStateFlow(VideoOffer.NONE)

    /**
     * The Song / Video switch for the current track, as the service last sent it. Like [streamStatus], it may still be about the song
     * before: a screen compares [VideoOffer.mediaId] with the song it shows.
     */
    val videoOffer: StateFlow<VideoOffer> = videoOfferFlow.asStateFlow()

    /** Where Now Playing shows a music video's picture, while it does; handed to every connection made meanwhile. */
    private var videoView: TextureView? = null

    /** The last minute or so of [streamStatus]'s speed and buffer, for Stream details' graph. */
    val streamHistory = StreamHistory()

    private var holders = 0
    private var link: SessionLink? = null
    private var connecting: CompletableDeferred<SessionLink?>? = null
    private var releaseJob: Job? = null
    private var linkListener: Player.Listener? = null

    private val refresh = QueueRefresh()
    private var queue: List<Song> = emptyList()
    private var queueRevision = 0L
    private var queueChanged = false
    private var authoritativeQueueChange = false
    private var jumps = 0

    init {
        // Ticks only while a screen collects the position and the track is playing.
        scope.launch {
            positionFlow.subscriptionCount.map { it > 0 }.distinctUntilChanged().collectLatest { watched ->
                while (watched) {
                    link?.player?.takeIf { it.isPlaying }?.let(::publishPosition)
                    delay(TICK_MS)
                }
            }
        }
    }

    /** A hold on the connection; [Lease.close] lets go (once). */
    fun interface Lease : AutoCloseable {
        override fun close()
    }

    /** Holds the connection (connecting if needed) until the returned lease is closed. */
    fun acquire(): Lease {
        holders++
        releaseJob?.cancel()
        releaseJob = null
        if (link == null) scope.launch { connect() }
        var open = true
        return Lease {
            if (open) {
                open = false
                letGo()
            }
        }
    }

    /** Holds the connection while [owner] is started. */
    fun bind(owner: LifecycleOwner) {
        owner.lifecycle.addObserver(object : DefaultLifecycleObserver {
            private var lease: Lease? = null
            override fun onStart(owner: LifecycleOwner) {
                lease = acquire()
            }

            override fun onStop(owner: LifecycleOwner) {
                lease?.close()
                lease = null
            }
        })
    }

    /** Runs [block] with a connected link, holding the connection meanwhile; null when the service cannot be reached. */
    suspend fun <T> withLink(block: suspend (SessionLink) -> T): T? {
        val lease = acquire()
        try {
            val connected = link ?: connect() ?: return null
            return block(connected)
        } finally {
            lease.close()
        }
    }

    private fun letGo() {
        holders = (holders - 1).coerceAtLeast(0)
        if (holders == 0) scheduleRelease()
    }

    /** Closes the connection [RELEASE_DELAY_MS] from now, unless someone takes hold of it again before then. */
    private fun scheduleRelease() {
        releaseJob?.cancel()
        releaseJob = scope.launch {
            delay(RELEASE_DELAY_MS)
            if (holders == 0) disconnect()
        }
    }

    private suspend fun connect(): SessionLink? {
        link?.let { return it }
        connecting?.let { return it.await() }
        val pending = CompletableDeferred<SessionLink?>()
        connecting = pending
        val future = connector.connect(object : SessionLink.Listener {
            override fun onExtrasChanged(extras: Bundle) = this@PlaybackClient.onExtrasChanged(extras)
            override fun onCommand(action: String, args: Bundle) = this@PlaybackClient.onCommand(action, args)
        })
        future.addListener({
            val connected = runCatching { future.get() }.getOrNull()
            connecting = null
            if (connected != null) {
                attach(connected)
                // Everyone let go while it connected: it closes again after the usual wait.
                if (holders == 0) scheduleRelease()
            }
            pending.complete(connected)
        }, { command -> scope.launch { command.run() } })
        return pending.await()
    }

    private fun attach(connected: SessionLink) {
        link = connected
        refresh.reset(connected.sessionExtras.getLong(EXTRA_QUEUE_REFRESH_REVISION, Long.MIN_VALUE))
        val player = connected.player
        val listener = object : Player.Listener {
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED || timeline.windowCount != queue.size) {
                    queueChanged = true
                    authoritativeQueueChange = true
                } else if (!sameRows(timeline)) {
                    queueChanged = true
                }
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                // A reading moved on by the player itself is not a jump; everything else is.
                val catchUp = reason == Player.DISCONTINUITY_REASON_INTERNAL && newPosition.positionMs > oldPosition.positionMs
                if (!catchUp) jumps++
            }

            override fun onEvents(player: Player, events: Player.Events) {
                if (authoritativeQueueChange) refresh.clear()
                authoritativeQueueChange = false
                val rebuild = queueChanged
                queueChanged = false
                publish(player, rebuild)
            }
        }
        linkListener = listener
        player.addListener(listener)
        videoView?.let { view -> runCatching { player.setVideoTextureView(view) } }
        publish(player, rebuildQueue = true)
    }

    private fun disconnect() {
        releaseJob = null
        val closing = link ?: return
        linkListener?.let(closing.player::removeListener)
        linkListener = null
        videoView?.let { view -> runCatching { closing.player.clearVideoTextureView(view) } }
        link = null
        closing.release()
        queue = emptyList()
        streamStatusFlow.value = StreamStatus.NONE
        videoOfferFlow.value = VideoOffer.NONE
        snapshotFlow.value = PlayerSnapshot()
        positionFlow.value = PositionReading(jumps = jumps)
    }

    private fun sameRows(timeline: Timeline): Boolean {
        val window = Timeline.Window()
        for (i in 0 until timeline.windowCount) {
            timeline.getWindow(i, window)
            val item = window.mediaItem
            val row = queue.getOrNull(i) ?: return false
            val entryId = item.queueEntryId
            if (item.mediaId != row.videoId || (entryId != null && entryId != row.queueEntryId) || item.queueTier != row.queueTier) {
                return false
            }
        }
        return true
    }

    private fun publish(player: Player, rebuildQueue: Boolean) {
        if (rebuildQueue) {
            queue = (0 until player.mediaItemCount).map { refresh.apply(player.getMediaItemAt(it).toSong()) }
            queueRevision++
        } else if (refresh.pending) {
            queue = queue.map(refresh::apply)
            queueRevision++
        }
        refresh.pending = false
        snapshotFlow.value = PlayerSnapshot.read(player, queue, queueRevision)
        publishPosition(player)
    }

    private fun publishPosition(player: Player) {
        val duration = player.duration
        positionFlow.value = PositionReading(
            positionMs = player.currentPosition.coerceAtLeast(0),
            bufferedMs = player.bufferedPosition.coerceAtLeast(0),
            durationMs = if (duration > 0) duration else snapshotFlow.value.durationMs,
            speed = player.playbackParameters.speed,
            elapsedRealtimeMs = clock(),
            playing = player.isPlaying,
            jumps = jumps,
        )
    }

    /** The service's word on the current song's stream, and on its Song / Video switch. */
    private fun onCommand(action: String, args: Bundle) {
        when (action) {
            SessionCommands.STREAM_STATUS -> {
                val status = StreamStatus.fromBundle(args)
                streamHistory.add(status, clock())
                streamStatusFlow.value = status
            }
            SessionCommands.VIDEO_OFFER -> videoOfferFlow.value = VideoOffer.fromBundle(args)
        }
    }

    /**
     * Shows a music video's picture on [view] (null: nowhere). The player plays the picture only while a view is set, so Now Playing
     * sets one while it is on screen in Video mode and clears it when it closes, goes to the background or the screen locks.
     */
    fun setVideoView(view: TextureView?) {
        val old = videoView
        if (old === view) return
        videoView = view
        val player = link?.player ?: return
        runCatching {
            if (view != null) player.setVideoTextureView(view) else if (old != null) player.clearVideoTextureView(old)
        }
    }

    /** [view] is done showing the picture: it goes nowhere, unless another view has taken it over meanwhile. */
    fun dropVideoView(view: TextureView) {
        if (videoView === view) setVideoView(null)
    }

    /** Whether the picture goes to [view]. */
    fun showsOn(view: TextureView): Boolean = videoView === view

    /** No view shows the picture. */
    val showsNowhere: Boolean get() = videoView == null

    /** The Song / Video switch: [video] for Video, false for Song, for the current track. */
    suspend fun setVideoMode(video: Boolean): Boolean = withLink { link ->
        link.send(SessionCommands.SET_VIDEO_MODE, Bundle().apply { putBoolean(SessionCommands.EXTRA_VIDEO_ON, video) })
        true
    } == true

    /** Now Playing is open on a song that has a music video: its picture is looked up, so that it comes sooner on Video. */
    suspend fun prepareVideo(): Boolean = withLink { link ->
        link.send(SessionCommands.PREPARE_VIDEO, Bundle())
        true
    } == true

    /** The session says a row changed tier in place: that row is read again. */
    private fun onExtrasChanged(extras: Bundle) {
        val tier = extras.getString(EXTRA_QUEUE_REFRESH_TIER)?.let { runCatching { QueueTier.valueOf(it) }.getOrNull() }
        val accepted = refresh.accept(
            revision = extras.getLong(EXTRA_QUEUE_REFRESH_REVISION, Long.MIN_VALUE),
            entryId = extras.getString(EXTRA_QUEUE_REFRESH_ENTRY_ID),
            mediaId = extras.getString(EXTRA_QUEUE_REFRESH_MEDIA_ID),
            tier = tier,
        )
        if (accepted) link?.player?.let { publish(it, rebuildQueue = false) }
    }

    companion object {
        /** How long the connection stays open after the last screen lets go. */
        const val RELEASE_DELAY_MS = 5_000L

        /** How often [position] ticks while playing and watched. */
        const val TICK_MS = 500L
    }
}

/**
 * The service's in-place tier changes (a row moved into the user's queue without moving): the timeline does not show them, so the
 * session announces each in its extras with a growing revision, and rows read from the player get the new tier until the queue is
 * replaced.
 */
internal class QueueRefresh {
    private var lastRevision = Long.MIN_VALUE
    private val overrides = HashMap<Pair<String, String>, QueueTier>()

    /** An accepted refresh not yet applied to the rows. */
    var pending = false

    /** Connected: refreshes up to [revision] are already in the rows read now. */
    fun reset(revision: Long) {
        lastRevision = revision
        overrides.clear()
        pending = false
    }

    /** Takes a refresh newer than the last one; false for an old or incomplete one. */
    fun accept(revision: Long, entryId: String?, mediaId: String?, tier: QueueTier?): Boolean {
        if (revision <= lastRevision || entryId == null || mediaId == null || tier == null) return false
        lastRevision = revision
        overrides[mediaId to entryId] = tier
        pending = true
        return true
    }

    /** The queue was replaced: the rows read from it are right as they are. */
    fun clear() {
        overrides.clear()
    }

    fun apply(song: Song): Song {
        val entryId = song.queueEntryId ?: return song
        val tier = overrides[song.videoId to entryId] ?: return song
        return if (tier == song.queueTier) song else song.copy(queueTier = tier)
    }
}
