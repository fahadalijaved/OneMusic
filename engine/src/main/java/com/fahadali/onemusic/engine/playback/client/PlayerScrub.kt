package com.fahadali.onemusic.engine.playback.client

import android.os.SystemClock

/**
 * The seek bar's position while the user drags it and just after: the thumb follows the finger while dragging, and after the
 * release it stays where it was let go until the player reports a position near it, so it never jumps back to the old position for
 * the moment the seek takes.
 *
 * The wait for the player ends when its position comes within [TOLERANCE_MS] of the target, after [TIMEOUT_MS] (the seek was refused
 * or clamped), or when the track changes.
 */
class PlayerScrub(private val clock: () -> Long = SystemClock::elapsedRealtime) {

    private var dragMs: Long? = null
    private var pendingMs: Long? = null
    private var pendingSince = 0L
    private var pendingTrack: String? = null

    /** The user is dragging. */
    val dragging: Boolean get() = dragMs != null

    /** A released seek is waiting for the player to catch up. */
    val pending: Boolean get() = pendingMs != null

    /** The finger is at [positionMs]. */
    fun drag(positionMs: Long) {
        dragMs = positionMs.coerceAtLeast(0)
        pendingMs = null
    }

    /**
     * The finger lifted on track [trackId]: returns where to seek (the last drag position), or null when nothing was being dragged.
     * The bar keeps showing that position until the player gets there.
     */
    fun release(trackId: String?): Long? {
        val target = dragMs ?: return null
        dragMs = null
        pendingMs = target
        pendingSince = clock()
        pendingTrack = trackId
        return target
    }

    /** The drag was abandoned without a seek. */
    fun cancel() {
        dragMs = null
        pendingMs = null
    }

    /** The position the bar shows, given the player's [playerPositionMs] on track [trackId]. */
    fun shown(playerPositionMs: Long, trackId: String?): Long {
        dragMs?.let { return it }
        val target = pendingMs ?: return playerPositionMs
        val settled = kotlin.math.abs(playerPositionMs - target) <= TOLERANCE_MS ||
            clock() - pendingSince >= TIMEOUT_MS ||
            trackId != pendingTrack
        if (settled) {
            pendingMs = null
            return playerPositionMs
        }
        return target
    }

    companion object {
        /** How near the player's position must come to a released seek to take over again. */
        const val TOLERANCE_MS = 1_500L

        /** How long a released seek is shown at most while the player does not get there. */
        const val TIMEOUT_MS = 4_000L
    }
}
