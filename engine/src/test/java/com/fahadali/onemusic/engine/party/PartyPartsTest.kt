package com.fahadali.onemusic.engine.party

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PartyPartsTest {

    @Test
    fun `the clock goes by its quickest answer`() {
        var now = 1_000L
        val clock = PartyClock { now }
        assertNull(clock.server())
        // The server is 500 ahead. This answer took 400 on the way out and 20 back.
        now = 1_420
        clock.heard(sent = 1_000, server = 1_400 + 500)
        assertEquals(1_420 + 500 + 190, clock.server()!!.toInt())
        now = 1_540
        clock.heard(sent = 1_500, server = 1_520 + 500)
        assertEquals(2_040, clock.server()!!.toInt())
        now = 3_000
        clock.heard(sent = 2_000, server = 9_999)
        assertEquals("a slow one changes nothing", 3_500, clock.server()!!.toInt())
        clock.forget()
        assertNull(clock.server())
    }

    @Test
    fun `an address is the server's whatever was left out, and never without encryption`() {
        for (typed in listOf("music.example.com", "https://music.example.com/", " wss://music.example.com/listen ")) {
            assertEquals("wss://music.example.com/listen", PartySession.address(typed))
        }
        assertEquals("wss://example.com:8443/om/listen", PartySession.address("example.com:8443/om"))
        assertEquals("ws://127.0.0.1:8787/listen", PartySession.address("ws://127.0.0.1:8787"))
        for (typed in listOf("", "http://music.example.com", "ftp://example.com", "exa mple.com", "example", "example.com?x=1", "user@example.com")) {
            assertNull(typed, PartySession.address(typed))
        }
    }

    @Test
    fun `a small difference is played away and a large one jumped, once`() {
        var now = 10_000L
        val drift = Drift { now }
        drift.restart()
        assertNull("still settling", drift.step(300))
        now += 1_000
        repeat(2) { assertNull(drift.step(-200)); now += 500 }
        val step = drift.step(-200) as Drift.Step.Speed
        assertTrue("behind, so faster: ${step.speed}", step.speed > 1.01f && step.speed <= 1f + Drift.MOST)
        repeat(3) { drift.step(-5); now += 500 }
        assertEquals(Drift.Step.Speed(1f), drift.step(-5))
        assertEquals("one reading is not believed", Drift.Step.Speed(1f), drift.step(2_000))
        now += 500
        assertEquals(Drift.Step.Jump, drift.step(2_000))
        now += 500
        assertNull("given time to settle", drift.step(2_000))
    }
}
