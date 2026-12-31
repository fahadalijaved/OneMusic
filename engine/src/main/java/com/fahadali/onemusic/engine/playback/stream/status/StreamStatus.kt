package com.fahadali.onemusic.engine.playback.stream.status

import android.os.Bundle
import com.fahadali.onemusic.engine.playback.stream.ResolveStep
import com.fahadali.onemusic.engine.runtime.NetworkState

/** Where the current song's audio is coming from, and how far along it is. */
enum class StreamPhase {
    /** Nothing playing, or nothing worth saying yet. */
    NONE,

    /** A file on the phone. */
    LOCAL,

    /** Finding the song's stream ([StreamStatus.step] says which part). */
    FINDING,

    /** The stream is found; waiting for its first bytes. */
    CONNECTING,

    /** Bytes are arriving; not enough yet to start. */
    BUFFERING,

    /** Playing while it downloads (or downloaded this play). */
    STREAMING,

    /** Playing from the song cache, part of the song held there. */
    FROM_CACHE,

    /** Playing from the song cache, the whole song held there. */
    SAVED,

    /** Playing a YouTube Music song from its download: nothing is fetched. */
    DOWNLOADED,

    /** The connection is gone; playback goes on once it is back. */
    WAITING_OFFLINE,

    /** A read failed and is being tried again ([StreamStatus.attempt]). */
    RETRYING,

    /** Playback stopped on this song ([StreamStatus.problem]). */
    FAILED,
    ;

    /** The song has not started yet (or stalled): the screens show progress toward playing. */
    val loading: Boolean get() = this == FINDING || this == CONNECTING || this == BUFFERING || this == RETRYING || this == WAITING_OFFLINE
}

/** Why a read is being retried, or why playback stopped. */
enum class StreamProblem { NONE, CONNECTION, TIMEOUT, REFUSED, OFFLINE, UNPLAYABLE, FORMAT, OTHER }

/**
 * The live state of the current song's audio, as the playback service measures it and the screens show it (Now Playing's status
 * line and Stream details, the mini player's second line). One immutable value per update; the service sends at most about four a
 * second ([StatusThrottle]).
 *
 * Every figure is measured, not assumed: 0 (or -1 where 0 is a real value) means "not known", and the screens leave it out.
 */
data class StreamStatus(
    val phase: StreamPhase = StreamPhase.NONE,
    /** The media id of the song this is about; the screens ignore a status about another song. */
    val mediaId: String? = null,
    /** While [StreamPhase.FINDING]: the step under way, if the resolver named one. */
    val step: ResolveStep? = null,
    /** How long finding the stream has taken (so far, while finding). */
    val findingMs: Long = 0,
    /** Download speed while bytes flow, smoothed, in bytes a second; 0 when unknown. */
    val throughputBps: Long = 0,
    /** A read is open right now. */
    val transferring: Boolean = false,
    /** Audio held ahead of the playhead. */
    val aheadMs: Long = 0,
    /** The buffer playback starts at (half a second at the start, two after a stall). */
    val startAtMs: Long = 0,
    /** Estimated time until playback can start; -1 when unknown. */
    val startsInMs: Long = -1,
    /** The buffer is filled to the song's end. */
    val loadedToEnd: Boolean = false,
    /** Codec as a MIME type (audio/opus, audio/mp4a-latm). */
    val codecMime: String? = null,
    /** Container as a MIME type (audio/webm, audio/mp4). */
    val containerMime: String? = null,
    val kbps: Int = 0,
    /** [kbps] is worked out from the size and length, not stated by the source. */
    val kbpsEstimated: Boolean = false,
    val sampleRateHz: Int = 0,
    val channels: Int = 0,
    /** The whole stream's size in bytes; 0 when unknown. */
    val sizeBytes: Long = 0,
    /** Bytes of it in the song cache. */
    val cachedBytes: Long = 0,
    /** Bytes downloaded for this song since the app started (playback and read-ahead). */
    val downloadedBytes: Long = 0,
    /** The player client that gave the stream (from its address), e.g. ANDROID_VR. */
    val client: String? = null,
    /** The path that found it: an InnerTubeX profile, or extraction. */
    val via: String? = null,
    val itag: Int = 0,
    /** The last full search for the stream: total, and its steps (asking includes checking). -1: none this run. */
    val resolveMs: Long = -1,
    val askMs: Long = 0,
    val checkMs: Long = 0,
    val extractMs: Long = 0,
    /** The stream was remembered from an earlier search, so finding it took no time. */
    val remembered: Boolean = false,
    val network: NetworkState = NetworkState.UNMETERED,
    /** While [StreamPhase.RETRYING]: which attempt. */
    val attempt: Int = 0,
    val problem: StreamProblem = StreamProblem.NONE,
    /** The song has just finished saving to the song cache in full (a short note). */
    val justSaved: Boolean = false,
    /** A music video's picture playing with the song (Video on the Song / Video switch): its size; 0 when there is none. */
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    /** The picture's codec as a MIME type (video/x-vnd.on2.vp9, video/avc); null when there is no picture. */
    val videoCodecMime: String? = null,
) {
    /** How much of the song is in the song cache, 0..1; 0 when the size is unknown. */
    val cachedFraction: Float get() = if (sizeBytes <= 0) 0f else (cachedBytes.toFloat() / sizeBytes).coerceIn(0f, 1f)

    /** Of the buffer playback starts at, how much is there (0..1). */
    val startFraction: Float get() = if (startAtMs <= 0) 0f else (aheadMs.toFloat() / startAtMs).coerceIn(0f, 1f)

    fun toBundle(): Bundle = Bundle().apply {
        putInt(K_PHASE, phase.ordinal)
        putString(K_MEDIA, mediaId)
        putInt(K_STEP, step?.ordinal ?: -1)
        putLong(K_FINDING, findingMs)
        putLong(K_BPS, throughputBps)
        putBoolean(K_TRANSFERRING, transferring)
        putLong(K_AHEAD, aheadMs)
        putLong(K_START_AT, startAtMs)
        putLong(K_STARTS_IN, startsInMs)
        putBoolean(K_TO_END, loadedToEnd)
        putString(K_CODEC, codecMime)
        putString(K_CONTAINER, containerMime)
        putInt(K_KBPS, kbps)
        putBoolean(K_KBPS_EST, kbpsEstimated)
        putInt(K_RATE, sampleRateHz)
        putInt(K_CHANNELS, channels)
        putLong(K_SIZE, sizeBytes)
        putLong(K_CACHED, cachedBytes)
        putLong(K_DOWNLOADED, downloadedBytes)
        putString(K_CLIENT, client)
        putString(K_VIA, via)
        putInt(K_ITAG, itag)
        putLong(K_RESOLVE, resolveMs)
        putLong(K_ASK, askMs)
        putLong(K_CHECK, checkMs)
        putLong(K_EXTRACT, extractMs)
        putBoolean(K_REMEMBERED, remembered)
        putInt(K_NETWORK, network.ordinal)
        putInt(K_ATTEMPT, attempt)
        putInt(K_PROBLEM, problem.ordinal)
        putBoolean(K_JUST_SAVED, justSaved)
        putInt(K_VIDEO_W, videoWidth)
        putInt(K_VIDEO_H, videoHeight)
        putString(K_VIDEO_CODEC, videoCodecMime)
    }

    companion object {
        val NONE = StreamStatus()

        /** A status read back from [toBundle]'s output; [NONE] for a bundle that is not one. */
        fun fromBundle(b: Bundle): StreamStatus {
            if (!b.containsKey(K_PHASE)) return NONE
            return StreamStatus(
                phase = StreamPhase.entries.getOrElse(b.getInt(K_PHASE)) { StreamPhase.NONE },
                mediaId = b.getString(K_MEDIA),
                step = ResolveStep.entries.getOrNull(b.getInt(K_STEP, -1)),
                findingMs = b.getLong(K_FINDING),
                throughputBps = b.getLong(K_BPS),
                transferring = b.getBoolean(K_TRANSFERRING),
                aheadMs = b.getLong(K_AHEAD),
                startAtMs = b.getLong(K_START_AT),
                startsInMs = b.getLong(K_STARTS_IN, -1),
                loadedToEnd = b.getBoolean(K_TO_END),
                codecMime = b.getString(K_CODEC),
                containerMime = b.getString(K_CONTAINER),
                kbps = b.getInt(K_KBPS),
                kbpsEstimated = b.getBoolean(K_KBPS_EST),
                sampleRateHz = b.getInt(K_RATE),
                channels = b.getInt(K_CHANNELS),
                sizeBytes = b.getLong(K_SIZE),
                cachedBytes = b.getLong(K_CACHED),
                downloadedBytes = b.getLong(K_DOWNLOADED),
                client = b.getString(K_CLIENT),
                via = b.getString(K_VIA),
                itag = b.getInt(K_ITAG),
                resolveMs = b.getLong(K_RESOLVE, -1),
                askMs = b.getLong(K_ASK),
                checkMs = b.getLong(K_CHECK),
                extractMs = b.getLong(K_EXTRACT),
                remembered = b.getBoolean(K_REMEMBERED),
                network = NetworkState.entries.getOrElse(b.getInt(K_NETWORK)) { NetworkState.UNMETERED },
                attempt = b.getInt(K_ATTEMPT),
                problem = StreamProblem.entries.getOrElse(b.getInt(K_PROBLEM)) { StreamProblem.NONE },
                justSaved = b.getBoolean(K_JUST_SAVED),
                videoWidth = b.getInt(K_VIDEO_W),
                videoHeight = b.getInt(K_VIDEO_H),
                videoCodecMime = b.getString(K_VIDEO_CODEC),
            )
        }

        private const val K = "om.stream."
        private const val K_PHASE = K + "phase"
        private const val K_MEDIA = K + "media"
        private const val K_STEP = K + "step"
        private const val K_FINDING = K + "finding"
        private const val K_BPS = K + "bps"
        private const val K_TRANSFERRING = K + "transferring"
        private const val K_AHEAD = K + "ahead"
        private const val K_START_AT = K + "startAt"
        private const val K_STARTS_IN = K + "startsIn"
        private const val K_TO_END = K + "toEnd"
        private const val K_CODEC = K + "codec"
        private const val K_CONTAINER = K + "container"
        private const val K_KBPS = K + "kbps"
        private const val K_KBPS_EST = K + "kbpsEst"
        private const val K_RATE = K + "rate"
        private const val K_CHANNELS = K + "channels"
        private const val K_SIZE = K + "size"
        private const val K_CACHED = K + "cached"
        private const val K_DOWNLOADED = K + "downloaded"
        private const val K_CLIENT = K + "client"
        private const val K_VIA = K + "via"
        private const val K_ITAG = K + "itag"
        private const val K_RESOLVE = K + "resolve"
        private const val K_ASK = K + "ask"
        private const val K_CHECK = K + "check"
        private const val K_EXTRACT = K + "extract"
        private const val K_REMEMBERED = K + "remembered"
        private const val K_NETWORK = K + "network"
        private const val K_ATTEMPT = K + "attempt"
        private const val K_PROBLEM = K + "problem"
        private const val K_JUST_SAVED = K + "justSaved"
        private const val K_VIDEO_W = K + "videoW"
        private const val K_VIDEO_H = K + "videoH"
        private const val K_VIDEO_CODEC = K + "videoCodec"
    }
}
