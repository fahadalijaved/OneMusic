package com.fahadali.onemusic.engine.playback.client

import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueRefreshTest {

    private val row = Song(videoId = "m1", title = "One", artist = "A", thumbnailUrl = null, queueEntryId = "e1")

    @Test
    fun aNewerRefreshRetiersTheRowItNames() {
        val refresh = QueueRefresh()
        refresh.reset(3)
        assertFalse("already in the rows read", refresh.accept(3, "e1", "m1", QueueTier.USER_QUEUE))
        assertTrue(refresh.accept(4, "e1", "m1", QueueTier.USER_QUEUE))
        assertTrue(refresh.pending)
        assertEquals(QueueTier.USER_QUEUE, refresh.apply(row).queueTier)
        val other = row.copy(queueEntryId = "e2")
        assertSame("another occurrence keeps its tier", other, refresh.apply(other))
    }

    @Test
    fun aReplacedQueueDropsTheRefreshes() {
        val refresh = QueueRefresh()
        refresh.reset(0)
        refresh.accept(1, "e1", "m1", QueueTier.USER_QUEUE)
        refresh.clear()
        assertSame(row, refresh.apply(row))
    }

    @Test
    fun incompleteRefreshesAreIgnored() {
        val refresh = QueueRefresh()
        refresh.reset(0)
        assertFalse(refresh.accept(1, null, "m1", QueueTier.USER_QUEUE))
        assertFalse(refresh.accept(2, "e1", "m1", null))
    }
}
