package com.fahadali.onemusic.engine.playback.stream

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamContainerTest {

    @After
    fun forget() = StreamContainer.clear()

    @Test
    fun theLastStreamServedIsTheOneRemembered() {
        StreamContainer.served("aaaaaaaaaaa", "https://one.test/a")
        StreamContainer.served("aaaaaaaaaaa", "https://two.test/a")
        assertEquals("https://two.test/a", StreamContainer.servedUrl("aaaaaaaaaaa"))
        assertNull(StreamContainer.servedUrl("bbbbbbbbbbb"))
    }

    @Test
    fun itNeverGrowsPastItsBound() {
        repeat(StreamContainer.MAX_REMEMBERED * 3) { StreamContainer.served("id$it", "https://x.test/$it") }
        val last = StreamContainer.MAX_REMEMBERED * 3 - 1
        assertEquals("https://x.test/$last", StreamContainer.servedUrl("id$last"))
        val kept = (0..last).count { StreamContainer.servedUrl("id$it") != null }
        assertTrue("kept $kept", kept in 1..StreamContainer.MAX_REMEMBERED)
    }

    @Test
    fun rewritingAKnownTrackKeepsTheRest() {
        repeat(StreamContainer.MAX_REMEMBERED) { StreamContainer.served("id$it", "https://x.test/$it") }
        StreamContainer.served("id0", "https://y.test/0")
        assertEquals("https://x.test/5", StreamContainer.servedUrl("id5"))
        assertEquals("https://y.test/0", StreamContainer.servedUrl("id0"))
    }
}
