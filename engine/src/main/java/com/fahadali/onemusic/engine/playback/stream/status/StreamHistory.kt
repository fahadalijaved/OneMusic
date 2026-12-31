package com.fahadali.onemusic.engine.playback.stream.status

/**
 * The recent download speed and buffer of the current song, for a small live graph: a fixed ring of [capacity] readings, each with
 * its time, so drawing it allocates nothing. A reading about another song starts it again. Main thread only.
 */
class StreamHistory(val capacity: Int = CAPACITY) {

    private val times = LongArray(capacity)
    private val speeds = LongArray(capacity)
    private val aheads = LongArray(capacity)
    private var start = 0

    /** Readings held, at most [capacity]. */
    var size = 0
        private set

    /** Grows with every reading, so a view can tell it has something new to draw. */
    var version = 0L
        private set

    /** The song the readings are about. */
    var mediaId: String? = null
        private set

    fun add(status: StreamStatus, nowMs: Long) {
        if (status.mediaId != mediaId) clear()
        mediaId = status.mediaId
        if (status.phase == StreamPhase.NONE || status.phase == StreamPhase.LOCAL) return
        val slot = (start + size) % capacity
        if (size == capacity) start = (start + 1) % capacity else size++
        times[slot] = nowMs
        speeds[slot] = if (status.transferring || status.phase == StreamPhase.BUFFERING) status.throughputBps else 0L
        aheads[slot] = status.aheadMs
        version++
    }

    fun clear() {
        start = 0
        size = 0
        mediaId = null
        version++
    }

    /** The [i]th reading's time, oldest first. */
    fun timeAt(i: Int): Long = times[(start + i) % capacity]

    /** The [i]th reading's speed in bytes a second (0 while nothing was read). */
    fun speedAt(i: Int): Long = speeds[(start + i) % capacity]

    /** The [i]th reading's buffer ahead of the playhead, in ms. */
    fun aheadAt(i: Int): Long = aheads[(start + i) % capacity]

    companion object {
        /** A minute at most, at four readings a second. */
        const val CAPACITY = 240
    }
}
