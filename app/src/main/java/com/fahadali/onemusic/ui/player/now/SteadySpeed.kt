package com.fahadali.onemusic.ui.player.now

import com.fahadali.onemusic.engine.playback.stream.status.StreamPhase
import com.fahadali.onemusic.engine.playback.stream.status.StreamStatus

/**
 * A song streams in parts with short rests between them. A line that has the speed only while a part comes would have it, not have it and
 * have it again, and all its words would move each time: it keeps the speed until nothing has come for [HOLD_MS].
 */
class SteadySpeed {
    private var song: String? = null
    private var until = Long.MIN_VALUE

    /** [st] as it is to be said at [now]. */
    fun of(st: StreamStatus, now: Long): StreamStatus {
        // Another song, or this one no longer streams (all of it is there, or the network is gone): there is no rest to bridge.
        if (st.mediaId != song || st.phase != StreamPhase.STREAMING) {
            song = st.mediaId
            until = Long.MIN_VALUE
        }
        if (st.phase == StreamPhase.STREAMING && st.transferring) until = now + HOLD_MS
        return if (!st.transferring && now < until) st.copy(transferring = true) else st
    }

    /** How long the speed is still kept without anything coming; 0: it is not. */
    fun leftMs(now: Long): Long = (until - now).takeIf { until != Long.MIN_VALUE && it > 0 } ?: 0L

    private companion object {
        const val HOLD_MS = 3_000L
    }
}
