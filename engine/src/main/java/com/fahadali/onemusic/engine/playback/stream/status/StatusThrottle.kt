package com.fahadali.onemusic.engine.playback.stream.status

/**
 * At most one status every [intervalMs] goes to the screens. A status that differs from the last one sent but arrives too soon is
 * held ([pending]) and goes with the next [offer] or [due] once the interval has passed, so the last word is never lost and a burst
 * of player events costs one message. An unchanged status is never sent again.
 */
class StatusThrottle(private val intervalMs: Long = INTERVAL_MS) {

    private var lastSentAt = Long.MIN_VALUE / 2
    private var lastSent: StreamStatus? = null

    /** A status waiting for the interval to pass. */
    var pending: StreamStatus? = null
        private set

    /** [status] is the latest at [nowMs]: returns it when it should be sent now, else null (it may be held). */
    fun offer(status: StreamStatus, nowMs: Long): StreamStatus? {
        if (status == lastSent) {
            pending = null
            return null
        }
        if (nowMs - lastSentAt >= intervalMs) return send(status, nowMs)
        pending = status
        return null
    }

    /** The held status, if the interval has passed by [nowMs]. */
    fun due(nowMs: Long): StreamStatus? {
        val held = pending ?: return null
        return if (nowMs - lastSentAt >= intervalMs) send(held, nowMs) else null
    }

    /** The last status sent (for a screen that connects later). */
    val last: StreamStatus? get() = lastSent

    /** Forgets what was sent (no screen listens any more; the next status goes at once). */
    fun reset() {
        lastSent = null
        pending = null
        lastSentAt = Long.MIN_VALUE / 2
    }

    private fun send(status: StreamStatus, nowMs: Long): StreamStatus {
        lastSent = status
        lastSentAt = nowMs
        pending = null
        return status
    }

    companion object {
        /** Four a second at most. */
        const val INTERVAL_MS = 250L
    }
}
