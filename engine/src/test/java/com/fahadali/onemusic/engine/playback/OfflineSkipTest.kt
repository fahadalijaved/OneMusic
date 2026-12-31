package com.fahadali.onemusic.engine.playback

import com.fahadali.onemusic.engine.playback.OfflineSkip.Trigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Offline the queue steps over what is not on the phone, in the order it plays, and says so once per run. */
class OfflineSkipTest {

    private val inOrder = listOf(0, 1, 2, 3, 4, 5)

    @Test
    fun theNextReadySongInQueueOrder() {
        assertEquals(3, OfflineSkip.nextReady(inOrder, current = 1, ready = setOf(0, 3, 5)))
        assertEquals("the songs stepped over: the current one and the one after it", 2, OfflineSkip.passed(inOrder, 1, 3))
    }

    @Test
    fun shuffleFollowsThePlayOrderNotTheIndices() {
        // Shuffled: 4 plays after 1, then 0, then 5.
        val shuffled = listOf(2, 1, 4, 0, 5, 3)
        assertEquals(0, OfflineSkip.nextReady(shuffled, current = 1, ready = setOf(0, 3)))
        assertEquals(2, OfflineSkip.passed(shuffled, 1, 0))
    }

    @Test
    fun repeatGoesRoundToTheStart() {
        assertNull("without repeat nothing comes after the end", OfflineSkip.nextReady(inOrder, current = 4, ready = setOf(1)))
        assertEquals(1, OfflineSkip.nextReady(inOrder, current = 4, ready = setOf(1), wrap = true))
        assertEquals("4, 5 and round to 0 are stepped over", 3, OfflineSkip.passed(inOrder, 4, 1))
    }

    @Test
    fun nothingReadyIsNull() {
        assertNull(OfflineSkip.nextReady(inOrder, current = 2, ready = emptySet(), wrap = true))
        assertNull("only the current one, which is not ready", OfflineSkip.nextReady(inOrder, current = 2, ready = setOf(2), wrap = true))
        assertNull("a current index not in the order", OfflineSkip.nextReady(inOrder, current = 9, ready = setOf(1)))
    }

    @Test
    fun onlineNothingIsSkipped() {
        for (trigger in Trigger.entries) {
            assertFalse(OfflineSkip.shouldSkip(offline = false, manual = false, ready = false, audible = false, trigger = trigger))
        }
    }

    @Test
    fun aReadySongIsNeverSkipped() {
        for (trigger in Trigger.entries) {
            assertFalse(OfflineSkip.shouldSkip(offline = true, manual = true, ready = true, audible = false, trigger = trigger))
        }
    }

    @Test
    fun atASongChangeOfflineTheSongIsSkipped() {
        assertTrue(OfflineSkip.shouldSkip(offline = true, manual = false, ready = false, audible = false, trigger = Trigger.TRANSITION))
        assertTrue(OfflineSkip.shouldSkip(offline = true, manual = true, ready = false, audible = false, trigger = Trigger.TRANSITION))
    }

    @Test
    fun aDroppedConnectionMidSongWaitsButOfflineModeSkips() {
        // Play pressed on a song that had already made sound when the connection dropped by itself: C1's wait.
        assertFalse(OfflineSkip.shouldSkip(offline = true, manual = false, ready = false, audible = true, trigger = Trigger.PLAY))
        // In Offline mode no connection is coming: stepped over at once.
        assertTrue(OfflineSkip.shouldSkip(offline = true, manual = true, ready = false, audible = true, trigger = Trigger.PLAY))
        // Play on a song that never started, offline by itself: stepped over.
        assertTrue(OfflineSkip.shouldSkip(offline = true, manual = false, ready = false, audible = false, trigger = Trigger.PLAY))
    }

    @Test
    fun goingOfflineLeavesTheSongThatIsPlaying() {
        assertFalse(OfflineSkip.shouldSkip(offline = true, manual = true, ready = false, audible = true, trigger = Trigger.WENT_OFFLINE))
        assertTrue(OfflineSkip.shouldSkip(offline = true, manual = false, ready = false, audible = false, trigger = Trigger.WENT_OFFLINE))
    }
}
