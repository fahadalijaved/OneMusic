package com.fahadali.onemusic.engine.playback.stream.status

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.fahadali.onemusic.engine.playback.PlayerFactory
import com.fahadali.onemusic.engine.runtime.NetworkState

/** What the service's failure handling is doing for the current song (PlaybackRecovery). */
enum class RecoveryState { NONE, RETRYING, WAITING_ONLINE }

/**
 * Everything the status is worked out from, read from the player, the network counters ([traffic]), the song cache and the failure
 * handling. One instance is filled again for every reading, so a reading allocates nothing.
 */
class StreamInputs {
    var mediaId: String? = null

    /** A YouTube track (else a file on the phone). */
    var online = false

    /** A YouTube track played from its download (the file is read, nothing is fetched). */
    var downloaded = false

    /** The download's size, when [downloaded]. */
    var downloadSizeBytes = 0L
    var playbackState = Player.STATE_IDLE
    var playWhenReady = false
    var isPlaying = false

    /** The player's error code ([PlaybackException]), or [NO_ERROR]. */
    var errorCode = NO_ERROR

    /** The last error this song had (kept while it is retried, when the player no longer holds it), or [NO_ERROR]. */
    var lastErrorCode = NO_ERROR

    /** The error is a verdict that the track cannot be played. */
    var unplayable = false
    var aheadMs = 0L
    var loadedToEnd = false

    /** Sound came out of this song since it became current: a stall now waits for the longer buffer. */
    var hasPlayed = false
    var durationMs = 0L
    var network = NetworkState.UNMETERED
    var recovery = RecoveryState.NONE
    var recoveryAttempt = 0

    /** Failed reads Media3 is retrying on its own, since the song became current or bytes last arrived. */
    var loadErrors = 0
    var loadProblem = StreamProblem.NONE
    val traffic = TrafficReading()
    var throughputBps = 0L
    var cachedBytes = 0L

    /** The stream's size as the song cache knows it (it keeps it after the address is gone). */
    var cacheSizeBytes = 0L
    var codecMime: String? = null
    var containerMime: String? = null

    /** The bitrate the decoder's format states, kbps; 0 unknown. */
    var formatKbps = 0
    var sampleRateHz = 0
    var channels = 0

    companion object {
        const val NO_ERROR = Int.MIN_VALUE
    }
}

/**
 * Works out the [StreamStatus] from [StreamInputs]. Pure apart from what it remembers between readings: the song it last spoke of
 * and whether that song was already whole in the song cache, for the short "Ready offline" note when it becomes whole during
 * the play. Time is passed in.
 */
class StreamStatusModel(private val savedNoteMs: Long = SAVED_NOTE_MS) {

    private var lastId: String? = null
    private var lastComplete = false
    private var savedNoteUntil = Long.MIN_VALUE

    fun reduce(i: StreamInputs, nowMs: Long): StreamStatus {
        val id = i.mediaId
        if (id == null) {
            lastId = null
            return StreamStatus.NONE
        }
        if (!i.online) {
            lastId = id
            val failed = i.errorCode != StreamInputs.NO_ERROR
            return StreamStatus(
                phase = if (failed) StreamPhase.FAILED else StreamPhase.LOCAL,
                mediaId = id,
                codecMime = i.codecMime,
                containerMime = i.containerMime,
                kbps = i.formatKbps,
                sampleRateHz = i.sampleRateHz,
                channels = i.channels,
                problem = if (failed) problemOf(i.errorCode, i.unplayable, i.network) else StreamProblem.NONE,
                network = i.network,
            )
        }

        if (i.downloaded) {
            lastId = id
            lastComplete = true
            savedNoteUntil = Long.MIN_VALUE
            val failed = i.errorCode != StreamInputs.NO_ERROR
            return StreamStatus(
                phase = if (failed) StreamPhase.FAILED else StreamPhase.DOWNLOADED,
                mediaId = id,
                // The whole song is on the phone: the screens treat it as loaded to the end.
                loadedToEnd = true,
                codecMime = i.codecMime,
                containerMime = i.containerMime,
                kbps = i.formatKbps,
                sampleRateHz = i.sampleRateHz,
                channels = i.channels,
                sizeBytes = i.downloadSizeBytes,
                problem = if (failed) problemOf(i.errorCode, i.unplayable, i.network) else StreamProblem.NONE,
                network = i.network,
            )
        }

        val t = i.traffic
        val size = if (t.sizeBytes > 0) t.sizeBytes else i.cacheSizeBytes
        val complete = size > 0 && i.cachedBytes >= size
        val downloadedThisPlay = t.firstByteAtMs >= 0
        val failed = i.errorCode != StreamInputs.NO_ERROR
        val stalled = i.playbackState == Player.STATE_BUFFERING
        val startAt = (if (i.hasPlayed) PlayerFactory.RESUME_PLAYBACK_MS else PlayerFactory.START_PLAYBACK_MS).toLong()

        // The failure handling's word counts while the song is not playing (a retry that landed and then paused is not retrying).
        val notReady = failed || stalled || i.playbackState == Player.STATE_IDLE
        val phase = when {
            notReady && i.recovery == RecoveryState.WAITING_ONLINE -> StreamPhase.WAITING_OFFLINE
            notReady && i.recovery == RecoveryState.RETRYING -> StreamPhase.RETRYING
            failed -> if (i.network == NetworkState.OFFLINE && !i.unplayable && !complete) StreamPhase.WAITING_OFFLINE else StreamPhase.FAILED
            stalled -> when {
                i.network == NetworkState.OFFLINE && !complete -> StreamPhase.WAITING_OFFLINE
                i.loadErrors > 0 -> StreamPhase.RETRYING
                t.resolving -> StreamPhase.FINDING
                !downloadedThisPlay && t.transferring -> StreamPhase.CONNECTING
                else -> StreamPhase.BUFFERING
            }
            i.playbackState == Player.STATE_IDLE -> if (complete) StreamPhase.SAVED else StreamPhase.NONE
            complete -> StreamPhase.SAVED
            !downloadedThisPlay && i.cachedBytes > 0 -> StreamPhase.FROM_CACHE
            else -> StreamPhase.STREAMING
        }

        // The note: the song became whole on the phone while it played.
        if (id != lastId) {
            savedNoteUntil = Long.MIN_VALUE
        } else if (complete && !lastComplete && downloadedThisPlay) {
            savedNoteUntil = nowMs + savedNoteMs
        }
        lastId = id
        lastComplete = complete

        val kbps: Int
        val estimated: Boolean
        when {
            t.kbps > 0 -> { kbps = t.kbps; estimated = false }
            i.formatKbps > 0 -> { kbps = i.formatKbps; estimated = false }
            size > 0 && i.durationMs > 0 -> { kbps = (size * 8 / i.durationMs).toInt(); estimated = true }
            else -> { kbps = 0; estimated = false }
        }

        val bps = if (downloadedThisPlay || t.transferring) i.throughputBps else 0L
        val needed = (startAt - i.aheadMs).coerceAtLeast(0)
        val startsIn = when {
            phase != StreamPhase.BUFFERING -> -1L
            needed == 0L -> 0L
            bps > 0 && kbps > 0 -> estimateStartMs(needed, kbps, bps)
            else -> -1L
        }
        val problem = when (phase) {
            StreamPhase.RETRYING -> if (notReady && i.recovery == RecoveryState.RETRYING) problemOf(i.lastErrorCode, false, i.network) else i.loadProblem
            StreamPhase.FAILED -> problemOf(i.errorCode, i.unplayable, i.network)
            StreamPhase.WAITING_OFFLINE -> StreamProblem.OFFLINE
            else -> StreamProblem.NONE
        }
        return StreamStatus(
            phase = phase,
            mediaId = id,
            step = if (phase == StreamPhase.FINDING) t.step else null,
            findingMs = if (t.resolving) t.resolvingForMs else t.resolveMs.coerceAtLeast(0),
            throughputBps = bps,
            transferring = t.transferring,
            aheadMs = i.aheadMs,
            startAtMs = startAt,
            startsInMs = startsIn,
            loadedToEnd = i.loadedToEnd,
            codecMime = i.codecMime ?: audioMimeOf(t.mime),
            containerMime = i.containerMime ?: t.mime,
            kbps = kbps,
            kbpsEstimated = estimated,
            sampleRateHz = i.sampleRateHz,
            channels = i.channels,
            sizeBytes = size,
            cachedBytes = i.cachedBytes.coerceAtMost(if (size > 0) size else Long.MAX_VALUE),
            downloadedBytes = t.bytes,
            client = t.client,
            via = t.via,
            itag = t.itag,
            resolveMs = t.resolveMs,
            askMs = t.askMs,
            checkMs = t.checkMs,
            extractMs = t.extractMs,
            remembered = t.remembered,
            network = i.network,
            attempt = when {
                phase == StreamPhase.RETRYING && i.recovery == RecoveryState.RETRYING -> i.recoveryAttempt
                phase == StreamPhase.RETRYING -> i.loadErrors
                else -> 0
            },
            problem = problem,
            justSaved = nowMs < savedNoteUntil,
        )
    }

    companion object {
        /** How long "Ready offline" shows. */
        const val SAVED_NOTE_MS = 4_000L

        /**
         * How long until [neededMs] more of a [kbps] stream arrives at [bytesPerSecond]: the bytes that much audio takes, over the
         * speed. Rounded up to whole milliseconds.
         */
        fun estimateStartMs(neededMs: Long, kbps: Int, bytesPerSecond: Long): Long {
            if (bytesPerSecond <= 0 || kbps <= 0) return -1
            val bytes = neededMs * kbps / 8 // kbps / 8 is bytes a millisecond
            return (bytes * 1000 + bytesPerSecond - 1) / bytesPerSecond
        }

        /** What went wrong, in the few kinds the screens name. */
        fun problemOf(errorCode: Int, unplayable: Boolean, network: NetworkState): StreamProblem = when {
            unplayable -> StreamProblem.UNPLAYABLE
            errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> StreamProblem.TIMEOUT
            errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> StreamProblem.REFUSED
            network == NetworkState.OFFLINE -> StreamProblem.OFFLINE
            errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> StreamProblem.CONNECTION
            errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
                errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED -> StreamProblem.FORMAT
            errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> StreamProblem.UNPLAYABLE
            else -> StreamProblem.OTHER
        }

        /** The codec a YouTube container name implies before the decoder says: webm carries Opus, mp4 AAC. */
        fun audioMimeOf(container: String?): String? = when (container) {
            "audio/webm" -> "audio/opus"
            "audio/mp4" -> "audio/mp4a-latm"
            else -> null
        }
    }
}
