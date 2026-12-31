package com.fahadali.onemusic.engine.playback.stream.status

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import com.fahadali.onemusic.engine.dsd.DsdFormat
import com.fahadali.onemusic.engine.download.DownloadedFiles
import com.fahadali.onemusic.engine.playback.ServiceFeature
import com.fahadali.onemusic.engine.playback.ServiceHost
import com.fahadali.onemusic.engine.playback.cache.AudioCache
import com.fahadali.onemusic.engine.playback.onlyVolume
import com.fahadali.onemusic.engine.playback.stream.StreamEvents
import com.fahadali.onemusic.engine.playback.stream.YouTubeUris
import com.fahadali.onemusic.engine.playback.stream.isUnplayable
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.SocketTimeoutException

/**
 * Produces the current song's [StreamStatus] in the playback service: reads the player (state, buffer, format, errors), the network
 * counters ([StreamTraffic]), the song cache and the failure handling, works the status out ([StreamStatusModel]) and hands it to
 * [publish] through a [StatusThrottle] (four a second at most).
 *
 * It costs nothing while no screen of the app listens ([watching]): no ticks, no readings. While one does it reads on every player
 * event and on a tick, every [LIVE_TICK_MS] while the song loads or bytes flow and every [CALM_TICK_MS] otherwise. The song cache's
 * index is read off the main thread, at most once a [CACHE_READ_MS].
 */
@OptIn(UnstableApi::class)
class StreamStatusFeature(
    private val traffic: StreamTraffic,
    private val cache: AudioCache?,
    private val clock: () -> Long,
    /** What the failure handling is doing now, and its attempt. */
    private val recovery: () -> Pair<RecoveryState, Int>,
    private val publish: (StreamStatus) -> Unit,
    /** The downloads, when the app has them: a downloaded song reads as such, with nothing fetched. */
    private val downloads: DownloadedFiles? = null,
) : ServiceFeature {

    private var host: ServiceHost? = null
    private val model = StreamStatusModel()
    private val inputs = StreamInputs()
    private val meter = ThroughputMeter()
    private val throttle = StatusThrottle()

    private var watching = false
    private var ticker: Job? = null
    private var cacheJob: Job? = null
    private var cacheReadAt = Long.MIN_VALUE / 2

    private var currentId: String? = null
    private var videoId: String? = null
    private var hasPlayed = false
    private var lastErrorCode = StreamInputs.NO_ERROR
    private var loadErrors = 0
    private var loadProblem = StreamProblem.NONE
    private var bytesAtLoadError = 0L
    private var cachedBytes = 0L
    private var cacheSize = 0L

    /** The status as last worked out (also for a screen that connects: it gets this at once). */
    var current: StreamStatus = StreamStatus.NONE
        private set

    override fun onAttach(host: ServiceHost) {
        this.host = host
        StreamEvents.addListener(traffic)
        host.addDeckListener(playerListener)
        host.addDeckAnalytics(analytics)
        follow(host.player.currentMediaItem)
        host.scope.launch { host.runtime.network.collect { update() } }
    }

    override fun onDetach() {
        StreamEvents.removeListener(traffic)
        host?.removeDeckListener(playerListener)
        host?.removeDeckAnalytics(analytics)
        ticker?.cancel()
        cacheJob?.cancel()
        host = null
    }

    /** Whether a screen of the app listens: the status is worked out only while one does. */
    fun setWatching(on: Boolean) {
        if (watching == on) return
        watching = on
        if (on) {
            throttle.reset()
            update(force = true)
            startTicking()
        } else {
            ticker?.cancel()
            ticker = null
        }
    }

    private fun startTicking() {
        val host = host ?: return
        if (ticker?.isActive == true) return
        ticker = host.scope.launch {
            while (isActive) {
                val live = current.phase.loading || current.transferring || current.justSaved || throttle.pending != null
                delay(if (live) LIVE_TICK_MS else CALM_TICK_MS)
                update()
            }
        }
    }

    private fun follow(item: MediaItem?) {
        val id = item?.mediaId
        if (id == currentId) return
        currentId = id
        videoId = YouTubeUris.videoIdOf(item?.localConfiguration?.uri)
        hasPlayed = false
        lastErrorCode = StreamInputs.NO_ERROR
        loadErrors = 0
        loadProblem = StreamProblem.NONE
        bytesAtLoadError = 0
        cachedBytes = 0
        cacheSize = 0
        cacheReadAt = Long.MIN_VALUE / 2
        meter.reset()
        videoId?.let(traffic::startPlay)
    }

    /** Reads everything again and offers the status to the throttle. */
    private fun update(force: Boolean = false) {
        if (!watching && !force) return
        val host = host ?: return
        val player = host.player
        follow(player.currentMediaItem)
        val now = clock()
        fill(player, host.runtime.network.value)
        val status = withPicture(model.reduce(inputs, now), player)
        current = status
        val send = throttle.offer(status, now) ?: throttle.due(now)
        if (send != null) publish(send)
        readCacheIfDue(now)
    }

    private fun fill(player: ExoPlayer, network: NetworkState) {
        val i = inputs
        i.mediaId = currentId
        val vid = videoId
        i.online = vid != null
        val file = vid?.let { downloads?.fileFor(it) }
        i.downloaded = file != null
        i.downloadSizeBytes = file?.sizeBytes ?: 0L
        i.playbackState = player.playbackState
        i.playWhenReady = player.playWhenReady
        i.isPlaying = player.isPlaying
        if (player.isPlaying) hasPlayed = true
        i.hasPlayed = hasPlayed
        val error = player.playerError
        i.errorCode = error?.errorCode ?: StreamInputs.NO_ERROR
        if (error != null) lastErrorCode = error.errorCode
        i.lastErrorCode = lastErrorCode
        i.unplayable = error != null && isUnplayable(error)
        val duration = player.duration
        i.durationMs = if (duration == C.TIME_UNSET) 0 else duration.coerceAtLeast(0)
        i.aheadMs = player.totalBufferedDuration.coerceAtLeast(0)
        i.loadedToEnd = i.durationMs > 0 && player.bufferedPosition >= i.durationMs - END_SLACK_MS
        i.network = network
        val (state, attempt) = recovery()
        i.recovery = state
        i.recoveryAttempt = attempt
        i.cachedBytes = cachedBytes
        i.cacheSizeBytes = cacheSize

        val format = audioFormatOf(player)
        // A DSD file reaches the player as ordinary sound (DsdExtractor): what it is and its own rate are in its codec's name.
        val dsd = DsdFormat.rateOf(format?.codecs)
        i.codecMime = if (dsd != null) "audio/${format?.codecs}" else format?.sampleMimeType
        i.containerMime = format?.containerMimeType
        val bitrate = format?.let { if (it.averageBitrate != Format.NO_VALUE) it.averageBitrate else it.bitrate } ?: Format.NO_VALUE
        i.formatKbps = if (bitrate > 0) bitrate / 1000 else 0
        i.sampleRateHz = dsd ?: format?.sampleRate?.takeIf { it > 0 } ?: 0
        i.channels = format?.channelCount?.takeIf { it > 0 } ?: 0

        if (vid != null) {
            traffic.read(vid, i.traffic)
            i.throughputBps = meter.sample(i.traffic.bytes, i.traffic.activeMs)
            // Bytes arrived since the last failed read: the retry worked.
            if (loadErrors > 0 && i.traffic.bytes > bytesAtLoadError) loadErrors = 0
        } else {
            i.traffic.clear()
            i.throughputBps = 0
        }
        i.loadErrors = loadErrors
        i.loadProblem = loadProblem
    }

    /** [status] with the music video's picture the player shows now, if any (Video on the Song / Video switch). */
    private fun withPicture(status: StreamStatus, player: ExoPlayer): StreamStatus {
        val video = player.videoFormat ?: return status
        val size = player.videoSize
        val width = if (size.width > 0) size.width else video.width.coerceAtLeast(0)
        val height = if (size.height > 0) size.height else video.height.coerceAtLeast(0)
        if (width == 0 && height == 0) return status
        return status.copy(videoWidth = width, videoHeight = height, videoCodecMime = video.sampleMimeType)
    }

    private fun audioFormatOf(player: ExoPlayer): Format? {
        player.audioFormat?.let { return it }
        for (group in player.currentTracks.groups) {
            if (group.type != C.TRACK_TYPE_AUDIO) continue
            for (k in 0 until group.length) if (group.isTrackSelected(k)) return group.getTrackFormat(k)
        }
        return null
    }

    private fun readCacheIfDue(now: Long) {
        val cache = cache ?: return
        val vid = videoId ?: return
        if (inputs.downloaded) return
        val host = host ?: return
        if (now - cacheReadAt < CACHE_READ_MS || cacheJob?.isActive == true) return
        cacheReadAt = now
        cacheJob = host.scope.launch {
            val (bytes, size) = withContext(Dispatchers.IO) {
                runCatching { cache.cachedBytesOf(vid) to cache.contentLengthOf(vid) }.getOrDefault(0L to 0L)
            }
            if (vid != videoId) return@launch
            val changed = bytes != cachedBytes || size != cacheSize
            cachedBytes = bytes
            cacheSize = size
            if (changed) update()
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (!events.onlyVolume()) update()
        }

        override fun onPlayerError(error: PlaybackException) {
            lastErrorCode = error.errorCode
        }
    }

    private val analytics = object : AnalyticsListener {
        override fun onLoadError(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
            error: IOException,
            wasCanceled: Boolean,
        ) {
            val player = host?.player ?: return
            if (wasCanceled || eventTime.windowIndex != player.currentMediaItemIndex) return
            loadErrors++
            loadProblem = when {
                error is HttpDataSource.InvalidResponseCodeException -> StreamProblem.REFUSED
                error.cause is SocketTimeoutException || error is HttpDataSource.HttpDataSourceException &&
                    error.cause is SocketTimeoutException -> StreamProblem.TIMEOUT
                isUnplayable(error) -> StreamProblem.UNPLAYABLE
                else -> StreamProblem.CONNECTION
            }
            videoId?.let { traffic.read(it, inputs.traffic) }
            bytesAtLoadError = inputs.traffic.bytes
            update()
        }
    }

    companion object {
        const val LIVE_TICK_MS = 250L
        const val CALM_TICK_MS = 1_000L
        const val CACHE_READ_MS = 1_000L

        /** Buffered to within this of the end counts as loaded to the end. */
        const val END_SLACK_MS = 500L
    }
}
