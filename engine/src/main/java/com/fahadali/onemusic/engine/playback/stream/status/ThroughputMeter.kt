package com.fahadali.onemusic.engine.playback.stream.status

import kotlin.math.pow

/**
 * The download speed, smoothed: an exponentially weighted average of bytes over the time a read was open, so the gaps between the
 * player's ranges (the buffer is full and nothing is asked for) neither drag the figure down nor count as speed. Each [sample] gives
 * the running totals; a window shorter than [minWindowMs] of open time is left to grow first, so a burst of a few kilobytes in a
 * millisecond never reads as gigabytes a second.
 *
 * [halfLifeMs] of open time halves an old reading's weight: quick to follow a real change, steady against one slow range. Not
 * thread-safe; the status producer samples it on one thread.
 */
class ThroughputMeter(private val halfLifeMs: Long = HALF_LIFE_MS, private val minWindowMs: Long = MIN_WINDOW_MS) {

    /** The smoothed speed in bytes a second; 0 until a first window was measured. */
    var bytesPerSecond: Long = 0
        private set

    private var lastBytes = 0L
    private var lastActiveMs = 0L
    private var primed = false
    private var started = false

    /** Forgets everything (another song). */
    fun reset() {
        bytesPerSecond = 0
        lastBytes = 0
        lastActiveMs = 0
        primed = false
        started = false
    }

    /**
     * Takes the running totals of bytes read and of time a read was open ([activeMs]) and returns the smoothed speed. Totals that go
     * backwards (the counters were reset) start a new measurement.
     */
    fun sample(totalBytes: Long, activeMs: Long): Long {
        if (!started || totalBytes < lastBytes || activeMs < lastActiveMs) {
            started = true
            lastBytes = totalBytes
            lastActiveMs = activeMs
            return bytesPerSecond
        }
        val dt = activeMs - lastActiveMs
        if (dt < minWindowMs) return bytesPerSecond
        val db = totalBytes - lastBytes
        val now = db * 1000 / dt
        bytesPerSecond = if (!primed) now else {
            val keep = 0.5.pow(dt.toDouble() / halfLifeMs)
            (bytesPerSecond * keep + now * (1 - keep)).toLong()
        }
        primed = true
        lastBytes = totalBytes
        lastActiveMs = activeMs
        return bytesPerSecond
    }

    companion object {
        const val HALF_LIFE_MS = 1_500L
        const val MIN_WINDOW_MS = 100L
    }
}
