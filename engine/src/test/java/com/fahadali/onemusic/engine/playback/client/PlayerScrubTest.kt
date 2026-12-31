package com.fahadali.onemusic.engine.playback.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerScrubTest {

    private var now = 10_000L
    private val scrub = PlayerScrub { now }

    @Test
    fun theThumbFollowsTheFingerWhileDragging() {
        scrub.drag(30_000)
        assertTrue(scrub.dragging)
        assertEquals(30_000, scrub.shown(playerPositionMs = 5_000, trackId = "a"))
        scrub.drag(42_000)
        assertEquals(42_000, scrub.shown(5_000, "a"))
    }

    @Test
    fun afterReleaseTheTargetStaysUntilThePlayerComesNearIt() {
        scrub.drag(60_000)
        assertEquals(60_000L, scrub.release("a"))
        assertFalse(scrub.dragging)
        assertTrue(scrub.pending)

        // The player still reports where it was.
        assertEquals(60_000, scrub.shown(5_000, "a"))
        // Within the tolerance it takes over again.
        assertEquals(60_000 - PlayerScrub.TOLERANCE_MS, scrub.shown(60_000 - PlayerScrub.TOLERANCE_MS, "a"))
        assertFalse(scrub.pending)
        assertEquals(61_000, scrub.shown(61_000, "a"))
    }

    @Test
    fun aSeekThePlayerNeverReachesTimesOut() {
        scrub.drag(60_000)
        scrub.release("a")
        now += PlayerScrub.TIMEOUT_MS - 1
        assertEquals(60_000, scrub.shown(5_000, "a"))
        now += 1
        assertEquals(5_000, scrub.shown(5_000, "a"))
        assertFalse(scrub.pending)
    }

    @Test
    fun anotherTrackEndsTheWait() {
        scrub.drag(60_000)
        scrub.release("a")
        assertEquals(0, scrub.shown(0, "b"))
        assertFalse(scrub.pending)
    }

    @Test
    fun releasingWithoutADragSeeksNowhere() {
        assertNull(scrub.release("a"))
        scrub.drag(1_000)
        scrub.cancel()
        assertNull(scrub.release("a"))
        assertEquals(7, scrub.shown(7, "a"))
    }
}
