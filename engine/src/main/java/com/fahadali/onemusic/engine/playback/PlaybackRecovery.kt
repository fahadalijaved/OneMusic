package com.fahadali.onemusic.engine.playback

import android.util.Log
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.ExoPlayer
import com.fahadali.onemusic.engine.playback.stream.UnplayableNotice
import com.fahadali.onemusic.engine.playback.stream.status.RecoveryState
import com.fahadali.onemusic.engine.playback.stream.unplayableIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * What the service does when the player fails. A failure that can pass (a read hiccup, a dropped connection) is tried again from
 * where it happened, at most [MAX_RECOVERIES] times per track. A file that is gone, unreadable or in a format the phone cannot play,
 * and a YouTube track the resolver has found unplayable (an [com.fahadali.onemusic.engine.playback.stream.UnplayableException]
 * anywhere in the error's causes), is never tried again. A track given up on before it made any sound is skipped, unless
 * [MAX_CONSECUTIVE_SKIPS] tracks in a row did the same (then the queue, not the track, is the problem and playback stops there). A
 * track that failed part-way is left where it is.
 *
 * A failure while the phone is offline ([isOffline]) is not the track's fault: recovery waits for the connection ([awaitOnline])
 * and then tries the same track again from where it was, spending no attempt and no skip, so a tunnel does not skip the whole queue.
 *
 * Before a retry the track's song-cache entry is thrown away ([discard]): an entry filled from two streams fails at the seam for
 * ever. After a network failure an entry held in full is kept (it was not the problem).
 *
 * Every skip chain ends: once as many tracks as the queue holds were skipped without a sound in between, playback stops even when
 * each was a missing file. Under repeat-all the queue wraps, so without that bound a queue where nothing can be read (the audio
 * permission taken back, the card removed) would skip round it for ever.
 *
 * The error stays on the player when playback stops on it, which is what the app shows.
 */
internal class PlaybackRecovery(
    private val scope: CoroutineScope,
    /** Whether the phone has no connection now. */
    private val isOffline: () -> Boolean = { false },
    /** Returns once the phone has a connection again. */
    private val awaitOnline: suspend () -> Unit = {},
    /**
     * Whether the listener turned Offline mode on. Then nothing will come back by waiting: a song that fails for want of the network
     * is passed over at once, like an unplayable one.
     */
    private val manualOffline: () -> Boolean = { false },
    /** Throws away the song-cache entry of a media id ([keepComplete]: unless it is held in full). */
    private val discard: suspend (mediaId: String, keepComplete: Boolean) -> Unit = { _, _ -> },
    /** A track was found unplayable ([reason]: its [com.fahadali.onemusic.engine.playback.stream.UnplayableException.reason]). */
    private val onUnplayable: (title: String?, reason: String) -> Unit = { _, _ -> },
    private val player: () -> ExoPlayer?,
) {

    /** Waiting for the connection to come back, for the track that failed offline. */
    private var waiting: Job? = null

    /** Attempts per media id, since the queue last moved on for a reason other than a retry. */
    private val recoveries = mutableMapOf<String, Int>()

    /** The track that failed last, and where in it. */
    private var failed: Pair<String, Long>? = null

    /** The track a retry is about to seek to: the transition that seek fires is not the queue moving on. */
    private var retryingMediaId: String? = null

    /** The last track that made sound: a failure on it is a failure mid-song. */
    private var audibleMediaId: String? = null

    /** What this class is doing for the current track, for the stream status: retrying it (attempt [attempt]) or waiting to. */
    var state: RecoveryState = RecoveryState.NONE
        private set

    /** The attempt under way while [state] is [RecoveryState.RETRYING]. */
    var attempt: Int = 0
        private set

    /** Skips after failures that might pass, in a row. */
    private var consecutiveSkips = 0

    /** Every skip, whatever the failure, since sound last came out. */
    private var skipsSinceSound = 0

    /** Sound came out of [mediaId]: the queue is not unplayable end to end. */
    fun onPlaying(mediaId: String?) {
        audibleMediaId = mediaId
        state = RecoveryState.NONE
        attempt = 0
        consecutiveSkips = 0
        skipsSinceSound = 0
    }

    /** The listener asked for something (another queue, play again): their request gets a full round of skips of its own. */
    fun onListenerAction() {
        consecutiveSkips = 0
        skipsSinceSound = 0
    }

    /** A track became current: a fresh count of attempts, unless it is this class's own retry landing. */
    fun onTrackBecameCurrent(mediaId: String?) {
        if (mediaId == null || mediaId != retryingMediaId) {
            recoveries.clear()
            if (waiting?.isActive != true) {
                state = RecoveryState.NONE
                attempt = 0
            }
        }
        retryingMediaId = null
    }

    fun recoverFrom(error: PlaybackException, deck: ExoPlayer) {
        val item = deck.currentMediaItem ?: return
        val mediaId = item.mediaId
        val position = deck.currentPosition.coerceAtLeast(0L)
        val unplayable = unplayableIn(error)
        val offline = isOffline()
        val networkFault = isNetworkFault(error.errorCode) || offline
        val manual = offline && manualOffline()
        // YouTube gave nothing for it: that can be this song, or the connection and so every song after it.
        val unserved = unplayable != null && UnplayableNotice.kindOf(unplayable.reason) in UNSERVED
        // No stream found just now says nothing about the song when there is no network to find one with.
        if ((unplayable == null || unserved) && offline && !manual) {
            waitForConnection(mediaId, position, error)
            return
        }
        // It has played on well past the last failure: that one was mended, and is not held against a long track.
        failed?.let { (id, at) -> if (id == mediaId && audibleMediaId == mediaId && position - at >= MENDED_AFTER_MS) recoveries.remove(mediaId) }
        failed = mediaId to position
        val attempts = recoveries.getOrDefault(mediaId, 0) + 1
        recoveries[mediaId] = attempts
        Log.w(TAG, "playback failed at ${position}ms (${error.errorCodeName}), attempt $attempts")
        if (unplayable != null) {
            Log.w(TAG, "the track cannot be played: ${unplayable.reason}")
            // What is wrong with the connection is said once, not for each song passed over; the listener's next try is told again.
            val told = consecutiveSkips > 0 && UnplayableNotice.kindOf(unplayable.reason) == UnplayableNotice.Kind.NOT_TRUSTED
            if (!told) onUnplayable(item.mediaMetadata.title?.toString(), unplayable.reason)
        }
        // In Offline mode a song that needs the network cannot play until the listener turns it off: it is passed over now.
        val permanent = unplayable != null || isPermanent(error.errorCode) || manual
        val step = decide(
            permanent = permanent,
            attempts = attempts,
            neverStarted = audibleMediaId != mediaId,
            consecutiveSkips = consecutiveSkips,
            skipsSinceSound = skipsSinceSound,
            queueSize = deck.mediaItemCount,
            unserved = unserved,
        )
        if (step == Step.RETRY) {
            state = RecoveryState.RETRYING
            this.attempt = attempts
        } else {
            state = RecoveryState.NONE
            this.attempt = 0
        }
        if (step == Step.SKIP) {
            skipsSinceSound++
            // Failures that might have been the connection count towards the short limit; a missing file only towards the queue's.
            if (!permanent || unserved) consecutiveSkips++
        }
        scope.launch {
            delay(RECOVERY_DELAY_MS)
            val current = player() ?: return@launch
            if (current.currentMediaItem?.mediaId != mediaId) return@launch
            when (step) {
                Step.RETRY -> {
                    discard(mediaId, networkFault)
                    val now = player() ?: return@launch
                    if (now.currentMediaItem?.mediaId != mediaId) return@launch
                    retryingMediaId = mediaId
                    now.seekTo(now.currentMediaItemIndex, position)
                    now.prepare()
                }
                Step.SKIP -> if (current.hasNextMediaItem()) {
                    Log.w(TAG, "skipping an unplayable track (${error.errorCodeName})")
                    current.seekToNextMediaItem()
                    current.prepare()
                }
                Step.STOP -> Log.w(TAG, "leaving the failed track (${error.errorCodeName})")
            }
        }
    }

    /**
     * The failure happened with no connection: once one is back (and the track is still the current one), it is prepared again from
     * [position]. A burst of failures while waiting is one wait.
     */
    private fun waitForConnection(mediaId: String, position: Long, error: PlaybackException) {
        if (waiting?.isActive == true) return
        Log.w(TAG, "playback failed offline (${error.errorCodeName}); waiting for a connection")
        state = RecoveryState.WAITING_ONLINE
        waiting = scope.launch {
            awaitOnline()
            state = RecoveryState.NONE
            delay(RECOVERY_DELAY_MS)
            val current = player() ?: return@launch
            if (current.currentMediaItem?.mediaId != mediaId) return@launch
            // Whatever is on disk is not to blame for a dropped connection: only a part-filled entry goes.
            discard(mediaId, true)
            val now = player() ?: return@launch
            if (now.currentMediaItem?.mediaId != mediaId) return@launch
            retryingMediaId = mediaId
            now.seekTo(now.currentMediaItemIndex, position)
            now.prepare()
        }
    }

    /** Stops waiting for the connection (the service is going). */
    fun release() {
        waiting?.cancel()
        waiting = null
    }

    enum class Step { RETRY, SKIP, STOP }

    companion object {
        private const val TAG = "OneMusicPlayback"

        /** Attempts per track before giving up on it. */
        const val MAX_RECOVERIES = 2

        /** Tracks in a row that may fail to start before playback stops instead of skipping again. */
        const val MAX_CONSECUTIVE_SKIPS = 4

        /** This much more of a track played after a failure: its attempts are counted anew. */
        const val MENDED_AFTER_MS = 30_000L

        /** The wait before a retry or a skip, so a burst of errors is answered once. */
        const val RECOVERY_DELAY_MS = 350L

        /**
         * Failures no retry can mend: the file is gone or cannot be read, or the phone cannot decode its format. (Retrying them
         * reopens the same file and fails the same way.)
         */
        fun isPermanent(errorCode: Int): Boolean = errorCode in PERMANENT_ERRORS

        /**
         * Failures that were the connection's rather than the bytes': it failed or timed out, or a stream URL was refused (expired).
         * They say nothing against what is in the song cache.
         */
        fun isNetworkFault(errorCode: Int): Boolean = errorCode in NETWORK_ERRORS

        /** Reasons that may be the connection's, not the track's. */
        private val UNSERVED = setOf(UnplayableNotice.Kind.NO_STREAM, UnplayableNotice.Kind.NOT_TRUSTED)

        private val NETWORK_ERRORS = setOf(
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        )

        private val PERMANENT_ERRORS = setOf(
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        )

        /**
         * What to do after a failure: try again while attempts remain and the failure can pass; otherwise skip a track that is
         * permanently unplayable, or that never started (unless too many in a row did), and leave one that failed part-way. Once
         * [skipsSinceSound] reaches [queueSize] every track has had its chance, so nothing is skipped any more. [unserved]: YouTube gave
         * nothing for it, and for too many in a row that is no longer about the tracks.
         */
        fun decide(
            permanent: Boolean,
            attempts: Int,
            neverStarted: Boolean,
            consecutiveSkips: Int,
            skipsSinceSound: Int = 0,
            queueSize: Int = Int.MAX_VALUE,
            unserved: Boolean = false,
        ): Step = when {
            !permanent && attempts <= MAX_RECOVERIES -> Step.RETRY
            skipsSinceSound >= queueSize -> Step.STOP
            permanent && !(unserved && consecutiveSkips >= MAX_CONSECUTIVE_SKIPS) -> Step.SKIP
            permanent -> Step.STOP
            !neverStarted -> Step.STOP
            consecutiveSkips >= MAX_CONSECUTIVE_SKIPS -> Step.STOP
            else -> Step.SKIP
        }
    }
}
