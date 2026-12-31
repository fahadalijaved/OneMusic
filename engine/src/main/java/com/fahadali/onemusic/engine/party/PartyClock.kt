package com.fahadali.onemusic.engine.party

/**
 * The server's clock, read on this phone. Each ping comes back with the server's time; half the round trip is the best guess for when
 * that was read, and the error is at most that half. So the sample with the shortest round trip of the last [KEEP_MS] counts, not the
 * newest and not the average: one held up while the radio woke says nothing. Counted from the phone's own time since it started
 * ([now]), which nobody can set.
 */
class PartyClock(private val now: () -> Long) {

    private class Sample(val offset: Long, val roundTrip: Long, val at: Long)

    private val samples = ArrayDeque<Sample>()
    private var best: Sample? = null

    /** The server said [server] in answer to something sent at [sent] (this phone's [now]). */
    fun heard(sent: Long, server: Long) {
        val at = now()
        val roundTrip = (at - sent).coerceAtLeast(0)
        samples.addLast(Sample(server - (sent + roundTrip / 2), roundTrip, at))
        while (samples.size > KEEP || samples.first().at < at - KEEP_MS) samples.removeFirst()
        best = samples.minBy { it.roundTrip }
    }

    /** What the server's clock says now; null before it was ever heard. */
    fun server(): Long? = best?.let { now() + it.offset }

    fun forget() {
        samples.clear()
        best = null
    }

    private companion object {
        const val KEEP = 16
        const val KEEP_MS = 180_000L
    }
}
