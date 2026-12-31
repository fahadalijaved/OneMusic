package com.fahadali.onemusic.engine.playback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

/**
 * Sleep timer. Holds a deadline; the playback service watches it and pauses playback once it passes (fading out first when
 * Settings say so).
 *
 * A deadline rather than a countdown: nothing has to tick for the timer to stay accurate, so it survives the player page being
 * closed, and any observer can work out how long is left for itself. [clock] is SystemClock.elapsedRealtime in the app, not wall
 * clock, so changing the system time cannot cut a timer short.
 *
 * One instance per process, owned by the app graph; its state lives only as long as the process.
 */
class SleepTimer(private val clock: () -> Long) {

    private val _deadline = MutableStateFlow<Long?>(null)
    private val _minutes = MutableStateFlow<Int?>(null)
    private val _afterTrack = MutableStateFlow(false)
    private val _tracksLeft = MutableStateFlow<Int?>(null)
    private val _afterQueue = MutableStateFlow(false)

    /** Deadline on [clock], or null when no timed stop is set. */
    val deadline: StateFlow<Long?> = _deadline.asStateFlow()

    /** The duration that was chosen, so the picker can tick it. Null when off or stopping after the track. */
    val minutes: StateFlow<Int?> = _minutes.asStateFlow()

    /**
     * Pause when the current track ends instead of after a fixed wait.
     *
     * Deliberately not expressed as a deadline of "duration minus position": seeking, crossfade and a queue that reorders itself
     * would all leave that number wrong, whereas the track ending is an event the player reports.
     */
    val afterTrack: StateFlow<Boolean> = _afterTrack.asStateFlow()

    /** The songs still to play before the pause, the one playing now included; null when it is not songs that are counted. */
    val tracksLeft: StateFlow<Int?> = _tracksLeft.asStateFlow()

    /**
     * Pause once the queue has played through. The player says when that is: what is queued, moved or removed until then counts. While
     * it is on AutoPlay adds nothing, so there is an end to come to.
     */
    val afterQueue: StateFlow<Boolean> = _afterQueue.asStateFlow()

    /** Whether any kind of timer is currently armed. */
    val isRunning: Boolean get() = _deadline.value != null || _tracksLeft.value != null || _afterQueue.value

    fun start(minutes: Int) {
        require(minutes > 0) { "a sleep timer needs a duration, got $minutes" }
        countTracks(null)
        _afterQueue.value = false
        _minutes.value = minutes
        _deadline.value = clock() + minutes * 60_000L
    }

    /** Pause once the track playing right now finishes, or once [tracks] have, counting it. */
    fun startAfterTrack(tracks: Int = 1) {
        require(tracks > 0) { "a sleep timer needs a song to wait for, got $tracks" }
        _minutes.value = null
        _deadline.value = null
        _afterQueue.value = false
        countTracks(tracks)
    }

    /** Pause once the last song of the queue has finished. */
    fun startAfterQueue() {
        _minutes.value = null
        _deadline.value = null
        countTracks(null)
        _afterQueue.value = true
    }

    /** A track has played to its end: whether that was the last one to wait for (the timer is over then). */
    fun onTrackEnded(): Boolean {
        val left = _tracksLeft.value ?: return false
        countTracks((left - 1).takeIf { it > 0 })
        return left == 1
    }

    /** Longer by [minutes]: a timed stop only. What was chosen stays chosen: the picker ticks it, and the time left says the rest. */
    fun extend(minutes: Int) {
        val at = _deadline.value ?: return
        _deadline.value = at + minutes * 60_000L
    }

    private fun countTracks(left: Int?) {
        _tracksLeft.value = left
        _afterTrack.value = left == 1
    }

    fun cancel() {
        _minutes.value = null
        _deadline.value = null
        _afterQueue.value = false
        countTracks(null)
    }

    /** How long is left, or null when no timed stop is running. */
    fun remainingMs(): Long? = _deadline.value?.let { (it - clock()).coerceAtLeast(0L) }

    companion object {
        /** Durations offered in the picker. */
        val PRESETS = listOf(15, 30, 45, 60)

        /** The most songs the picker counts. */
        const val MAX_TRACKS = 20

        /** The custom picker moves in steps this size, from one step up to [MAX_MINUTES]. */
        const val STEP_MINUTES = 5

        /** What the picker's "+5 min" adds to a timed stop. */
        const val EXTEND_MINUTES = 5

        /** Longest custom duration: twelve hours. */
        const val MAX_MINUTES = 720

        /** Duration of the volume fade-out before playback stops (30 seconds). */
        const val FADE_OUT_DURATION_MS = 30_000L

        /** The custom duration a slider at [fraction] (0..1) of its travel stands for. */
        fun minutesAt(fraction: Float): Int {
            val raw = STEP_MINUTES + fraction.coerceIn(0f, 1f) * (MAX_MINUTES - STEP_MINUTES)
            return (raw / STEP_MINUTES).roundToInt() * STEP_MINUTES
        }

        /** Where [minutes] sits along the custom slider, the inverse of [minutesAt]. */
        fun fractionOf(minutes: Int): Float =
            (minutes - STEP_MINUTES).toFloat() / (MAX_MINUTES - STEP_MINUTES)

        /**
         * Volume multiplier (0..1) for [remainingMs] milliseconds before the deadline. When the fade is on and under
         * [fadeDurationMs] remain, the volume falls linearly to 0.
         */
        fun calculateFadeVolume(
            remainingMs: Long,
            fadeDurationMs: Long = FADE_OUT_DURATION_MS,
            fadeOutEnabled: Boolean = true,
        ): Float {
            if (!fadeOutEnabled || remainingMs >= fadeDurationMs) return 1f
            if (remainingMs <= 0L || fadeDurationMs <= 0L) return 0f
            return (remainingMs.toFloat() / fadeDurationMs.toFloat()).coerceIn(0f, 1f)
        }
    }
}
