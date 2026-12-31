package com.fahadali.onemusic.ui.player.now

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** How clear a rising heart is along its way: never more than 60 %, and not there at either end. */
class RisingHeartsTest {
    @Test
    fun itFadesInAndOut() {
        assertEquals(0f, RisingHeartsView.opacity(0f), 0f)
        assertEquals(0f, RisingHeartsView.opacity(0.19f), 0f)
        assertEquals(0.3f, RisingHeartsView.opacity(0.3f), 0.01f)
        assertEquals(0.6f, RisingHeartsView.opacity(0.4f), 0.01f)
        assertEquals(0.3f, RisingHeartsView.opacity(0.7f), 0.01f)
        assertEquals(0f, RisingHeartsView.opacity(1f), 0.001f)
        for (i in 0..100) assertTrue(RisingHeartsView.opacity(i / 100f) in 0f..0.6f)
    }
}
