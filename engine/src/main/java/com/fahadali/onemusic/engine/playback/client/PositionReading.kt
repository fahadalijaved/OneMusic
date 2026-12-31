package com.fahadali.onemusic.engine.playback.client

/**
 * One reading of the playhead and when it was true. Views that move every frame (the seek bar, lyrics) work the position out
 * between readings with [positionAt] instead of asking the player each frame.
 */
data class PositionReading(
    val positionMs: Long = 0,
    val bufferedMs: Long = 0,
    /** The track's length, 0 while it is not known. */
    val durationMs: Long = 0,
    val speed: Float = 1f,
    /** When [positionMs] was read, on the SystemClock.elapsedRealtime clock. */
    val elapsedRealtimeMs: Long = 0,
    /** The playhead was moving (sound coming out) when read. */
    val playing: Boolean = false,
    /**
     * Grows by one every time the playhead jumps on purpose (a seek, a skip, a track starting again), so a view can tell a real
     * jump from a reading that is merely late.
     */
    val jumps: Int = 0,
) {
    /** Where the playhead is at [nowElapsedRealtimeMs]: moved on by the time since the reading when playing, kept inside the track. */
    fun positionAt(nowElapsedRealtimeMs: Long): Long {
        if (!playing) return positionMs
        val moved = positionMs + ((nowElapsedRealtimeMs - elapsedRealtimeMs).coerceAtLeast(0) * speed).toLong()
        return if (durationMs > 0) moved.coerceAtMost(durationMs) else moved
    }

    /** [positionAt] as a share of the track (0..1); 0 while the length is not known. */
    fun fractionAt(nowElapsedRealtimeMs: Long): Float =
        if (durationMs <= 0) 0f else (positionAt(nowElapsedRealtimeMs).toFloat() / durationMs).coerceIn(0f, 1f)
}
