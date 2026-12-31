package com.fahadali.onemusic.engine.playback.stream.status

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** At most four statuses a second, the last word never lost, nothing sent twice. */
class StatusThrottleTest {

    private fun status(ahead: Long) = StreamStatus(phase = StreamPhase.BUFFERING, mediaId = "a", aheadMs = ahead)

    @Test
    fun theFirstGoesAtOnce() {
        val t = StatusThrottle(250)
        val s = status(1)
        assertSame(s, t.offer(s, 1_000))
    }

    @Test
    fun oneTooSoonIsHeldUntilTheIntervalPasses() {
        val t = StatusThrottle(250)
        t.offer(status(1), 1_000)
        assertNull(t.offer(status(2), 1_100))
        assertNull(t.due(1_200))
        assertEquals(status(2), t.due(1_250))
        assertNull(t.pending)
    }

    @Test
    fun onlyTheLatestHeldOneGoes() {
        val t = StatusThrottle(250)
        t.offer(status(1), 0)
        t.offer(status(2), 50)
        t.offer(status(3), 100)
        assertEquals(status(3), t.due(260))
    }

    @Test
    fun aBurstCostsOneMessagePerInterval() {
        val t = StatusThrottle(250)
        var sent = 0
        for (ms in 0L until 1_000L step 10) {
            if (t.offer(status(ms), ms) != null) sent++
        }
        assertEquals(4, sent)
    }

    @Test
    fun anUnchangedStatusIsNotSentAgain() {
        val t = StatusThrottle(250)
        t.offer(status(1), 0)
        assertNull(t.offer(status(1), 1_000))
        assertNull(t.offer(status(1), 5_000))
    }

    @Test
    fun goingBackToTheSentValueDropsTheHeldOne() {
        val t = StatusThrottle(250)
        t.offer(status(1), 0)
        t.offer(status(2), 10)
        assertNull(t.offer(status(1), 20))
        assertNull(t.due(500))
    }

    @Test
    fun afterResetTheNextGoesAtOnce() {
        val t = StatusThrottle(250)
        t.offer(status(1), 0)
        t.reset()
        assertEquals(status(1), t.offer(status(1), 10))
    }
}
