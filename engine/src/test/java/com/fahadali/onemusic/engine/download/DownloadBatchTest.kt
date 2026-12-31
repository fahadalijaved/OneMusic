package com.fahadali.onemusic.engine.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Whether the listener has been told how a batch went. It fails silently: a visibility rule off by one visit is either an indicator
 * that cannot be dismissed or one that was never seen, and the rule has to hold while nobody is looking.
 */
class DownloadBatchTest {

    private val batch = DownloadBatch()
    private val state get() = batch.state.value

    @Test
    fun `nothing asked for means no indicator at all`() {
        assertFalse(state.visible)
    }

    @Test
    fun `an indicator survives the batch finishing, until it is seen`() {
        batch.queued("a", "A")
        assertTrue(state.visible)

        batch.done("a")
        // A download is started and walked away from: the moment it finishes is the moment nobody is watching.
        assertTrue(state.visible)
        assertFalse(state.busy)

        batch.markSeen()
        assertFalse(state.visible)
    }

    @Test
    fun `looking in halfway through does not sign the batch off`() {
        batch.queued("a", "A")
        batch.queued("b", "B")
        batch.done("a")
        batch.markSeen()
        assertTrue(state.visible)

        batch.done("b")
        assertTrue(state.visible)

        batch.markSeen()
        assertFalse(state.visible)
    }

    @Test
    fun `a new batch after a seen one brings the indicator back`() {
        batch.queued("a", "A")
        batch.done("a")
        batch.markSeen()
        assertFalse(state.visible)

        batch.queued("b", "B")
        assertTrue(state.visible)
    }

    @Test
    fun `a failure is something to be told about, not something to hide`() {
        batch.queued("a", "A")
        batch.failed("a", DownloadFailure.NETWORK)
        assertTrue(state.visible)
        assertFalse(state.busy)
        assertEquals(1, state.failed)
    }

    @Test
    fun `cancelling the only download leaves nothing to report`() {
        batch.queued("a", "A")
        batch.forget("a")
        assertFalse(state.visible)
    }

    @Test
    fun `re-asking for a failed song replaces its row rather than adding one`() {
        batch.queued("a", "A")
        batch.failed("a", DownloadFailure.NETWORK)
        batch.queued("a", "A")
        assertEquals(1, state.items.size)
        assertEquals(DownloadBatch.Step.Queued, state.items.single().step)
        assertEquals(0, state.failed)
    }

    @Test
    fun `progress counts settled songs whole, however they settled`() {
        listOf("a", "b", "c", "d").forEach { batch.queued(it, it) }
        assertEquals(0f, state.fraction, 0.001f)

        batch.done("a")
        batch.failed("b", DownloadFailure.UNAVAILABLE)
        batch.running("c", 0.5f)
        assertEquals(0.625f, state.fraction, 0.001f)
        assertEquals(2, state.settled)
    }

    @Test
    fun `running bytes add up across the songs under way`() {
        batch.queued("a", "A")
        batch.queued("b", "B")
        batch.running("a", 1_000, 4_000)
        batch.running("b", 3_000, 4_000)
        assertEquals(4_000L, state.bytesDone)
        assertEquals(8_000L, state.bytesTotal)
        assertEquals(0.5f, state.fraction, 0.001f)
    }

    @Test
    fun `a retitle corrects the row rather than adding another`() {
        batch.queued("vid", "Kesariya (Official Video)")
        batch.retitle("vid", "Kesariya")
        val item = state.items.single()
        assertEquals("vid", item.videoId)
        assertEquals("Kesariya", item.title)
    }
}
