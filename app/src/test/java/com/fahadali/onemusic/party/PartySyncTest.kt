package com.fahadali.onemusic.party

import androidx.media3.common.Player
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.party.PartyNotice
import com.fahadali.onemusic.engine.party.PartyTrack
import com.fahadali.onemusic.engine.playback.toMediaItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.abs

/** Phones in one session hear the same at the same time, whoever does what on which of them ([TwoPhones.kt] has the simulated ones). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class PartySyncTest {

    private class Room(private val test: TestScope) {
        val scope: CoroutineScope = test.backgroundScope
        val now: () -> Long = { test.testScheduler.currentTime }
        val server = SimServer(scope, now)
        fun phone(name: String, latencyMs: Long = 60, loadMs: Long = 400, rate: Double = 1.0, takesSpeed: Boolean = true, clockErrorMs: Long = 0) =
            Phone(name, scope, now, server, latencyMs, loadMs, rate, takesSpeed, clockErrorMs)
        fun pass(ms: Long) { test.advanceTimeBy(ms); test.runCurrent() }
    }

    private fun room(block: Room.() -> Unit) = runTest { Room(this).block() }

    /** Two phones in a session that plays song 1, followed by 2 and 3. */
    private fun Room.together(a: Phone = phone("Ada"), b: Phone = phone("Ben", latencyMs = 140, loadMs = 900), seconds: Int = 200): Pair<Phone, Phone> {
        a.has(song(1, seconds), song(2, seconds), song(3, seconds), playing = true)
        pass(1_000)
        server.enter(a)
        pass(2_000)
        server.enter(b)
        pass(4_000)
        return a to b
    }

    private fun assertInStep(a: Phone, b: Phone, within: Double = 45.0) {
        assertEquals("the same song", a.sim.entry, b.sim.entry)
        assertTrue("both sound: ${a.sim.heard} ${b.sim.heard}", a.sim.sounds && b.sim.sounds)
        assertTrue("${a.sim.exact() - b.sim.exact()} ms apart", abs(a.sim.exact() - b.sim.exact()) <= within)
    }

    @Test
    fun `a session started over one's own music does not interrupt it`() = room {
        val ada = phone("Ada")
        ada.has(song(1), song(2), playing = true)
        pass(30_000)
        server.enter(ada)
        pass(5_000)
        assertEquals(listOf("start e1 at 0"), ada.sim.heard)
        assertEquals("e1", server.playback.track?.entry)
        assertEquals(listOf("e2"), server.queue.items.map { it.entry })
        assertEquals(1f, ada.sim.speed)
    }

    @Test
    fun `someone who joins comes in where the song is, with the queue behind it`() = room {
        val (ada, ben) = together()
        assertInStep(ada, ben)
        assertEquals("e1 e2 e3", ben.rows)
        assertEquals("nothing before its place", 1, ben.sim.heard.size)
        assertEquals("nothing changed for the one who was there", 1, ada.sim.heard.size)
    }

    @Test
    fun `a song somebody picks starts for all at its beginning, however long each phone loads it`() = room {
        val (ada, ben) = together()
        for (who in listOf(ada, ben)) {
            val n = if (who === ada) 7 else 8
            ada.sim.heard.clear(); ben.sim.heard.clear()
            who.picks(song(n), song(n + 10))
            pass(3_000)
            assertInStep(ada, ben, within = 25.0)
            for (phone in listOf(ada, ben)) {
                assertEquals("$phone", listOf("start e$n at 0"), phone.sim.heard.filter { it.startsWith("start e$n") || it.startsWith("jump e$n") || it.startsWith("stop e$n") })
            }
            assertEquals(who.name, server.playback.by)
        }
    }

    @Test
    fun `while phones wait for the start, controllers see a player that loads and not one that is paused`() = room {
        val (ada, _) = together()
        ada.picks(song(7))
        pass(200)
        assertFalse(ada.sim.wanted)
        assertTrue(ada.session.playWhenReady)
        pass(3_000)
        assertEquals(Player.STATE_READY, ada.session.playbackState)
        assertTrue(ada.sim.sounds)
    }

    @Test
    fun `songs follow each other without a gap or a jump, on phones that do not run at the same speed`() = room {
        val (ada, ben) = together(phone("Ada", rate = 1.0004), phone("Ben", latencyMs = 180, rate = 0.9995), seconds = 60)
        ada.sim.heard.clear(); ben.sim.heard.clear()
        var worst = 0.0
        repeat(280) {
            pass(500)
            if (ada.sim.entry == ben.sim.entry) worst = maxOf(worst, abs(ada.sim.exact() - ben.sim.exact()))
        }
        assertEquals("e3", server.playback.track?.entry)
        for (phone in listOf(ada, ben)) assertEquals(listOf("next e2", "next e3"), phone.sim.heard)
        assertTrue("$worst ms apart at worst", worst < 90)
    }

    @Test
    fun `one pauses and another goes on, for both`() = room {
        val (ada, ben) = together()
        ben.session.pause()
        pass(1_000)
        assertFalse(ada.sim.sounds || ben.sim.sounds)
        assertTrue(abs(ada.sim.exact() - ben.sim.exact()) <= 300)
        ada.session.play()
        pass(1_500)
        assertInStep(ada, ben)
        assertFalse("nobody stands aside", ada.away || ben.away)
    }

    @Test
    fun `a seek and a skip on one phone are everybody's`() = room {
        val (ada, ben) = together()
        ben.session.seekTo(90_000)
        pass(2_000)
        assertInStep(ada, ben)
        assertTrue(ada.sim.exact() > 90_000)
        ada.session.seekToNextMediaItem()
        pass(2_500)
        assertInStep(ada, ben)
        assertEquals("e2", ben.sim.entry)
        assertEquals("e2 e3", ada.rows)
    }

    @Test
    fun `a call on one phone quiets that phone alone, and play brings it back to where the others are`() = room {
        val (ada, ben) = together()
        ben.sim.want(false, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
        pass(20_000)
        assertTrue(ada.sim.sounds)
        assertFalse(ben.sim.sounds)
        assertTrue(ben.away)
        // The others go on to another song meanwhile, and do not wait for it.
        ada.session.seekToNextMediaItem()
        pass(5_000)
        assertFalse(ben.sim.sounds)
        ben.session.play()
        pass(4_000)
        assertInStep(ada, ben)
        assertEquals("e2", ben.sim.entry)
        assertFalse(ben.away)
    }

    @Test
    fun `where only the host controls, a guest's pause is their own and their other wishes come to nothing`() = room {
        val (ada, ben) = together()
        server.locked = true
        server.tell()
        pass(500)
        server.told.clear()
        ben.session.seekTo(150_000)
        ben.session.seekToNextMediaItem()
        ben.picks(song(9))
        ben.session.pause()
        pass(6_000)
        assertTrue(ada.sim.sounds)
        assertFalse(ben.sim.sounds)
        assertEquals(listOf("Ben away"), server.told)
        assertEquals("told once, and who it is", listOf<PartyNotice>(PartyNotice.OnlyHost("Ada")), ben.notices)
        ben.session.play()
        pass(3_000)
        assertInStep(ada, ben)
    }

    @Test
    fun `a change to the queue reaches the others and leaves the song playing alone`() = room {
        val (ada, ben) = together()
        ada.sim.heard.clear(); ben.sim.heard.clear()
        ben.session.addMediaItems(1, listOf(song(9).toMediaItem()))
        pass(1_000)
        assertEquals("e1 e9 e2 e3", ada.rows)
        ada.session.removeMediaItem(2)
        pass(1_000)
        assertEquals("e1 e9 e3", ben.rows)
        assertEquals("e1 e9 e3", ada.rows)
        assertTrue(ada.sim.heard.isEmpty() && ben.sim.heard.isEmpty())
    }

    @Test
    fun `a queue longer than a session holds stays whole, and follows as it plays`() = room {
        val ada = phone("Ada")
        ada.has(*Array(80) { song(it, seconds = 8) }, playing = true)
        pass(1_000)
        server.enter(ada)
        val ben = phone("Ben")
        server.enter(ben)
        pass(4_000)
        assertEquals(79, ada.sim.items.size - ada.sim.index - 1)
        assertEquals(50, ben.sim.items.size - ben.sim.index - 1)
        pass(8_000 * 20)
        assertInStep(ada, ben)
        assertTrue("song ${ada.sim.index}", ada.sim.index >= 19)
        assertEquals(79 - ada.sim.index, ada.sim.items.size - ada.sim.index - 1)
        assertTrue("${ben.sim.items.size - ben.sim.index} ahead", ben.sim.items.size - ben.sim.index - 1 in 34..50)
        // An edit of somebody else's leaves the rest alone too.
        ben.session.removeMediaItem(ben.sim.index + 1)
        pass(1_000)
        assertEquals(78 - ada.sim.index, ada.sim.items.size - ada.sim.index - 1)
        assertInStep(ada, ben)
    }

    @Test
    fun `more of a list reaches the others, and is nobody's wish to change the song`() = room {
        val (ada, ben) = together()
        ada.sim.player.addMediaItems(listOf(song(4).toMediaItem()))
        ada.sync.onQueueChanged()
        pass(1_000)
        assertEquals("e1 e2 e3 e4", ben.rows)
        assertEquals(listOf("Ada queue"), server.told.drop(1))
    }

    @Test
    fun `what somebody standing aside does to the queue there is theirs, until they pick a song`() = room {
        val (ada, ben) = together()
        ben.sim.want(false, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
        pass(500)
        ada.session.seekToNextMediaItem()
        pass(3_000)
        ben.session.addMediaItems(1, listOf(song(9).toMediaItem()))
        ben.sync.onQueueChanged()
        pass(3_000)
        assertEquals("e2", server.playback.track?.entry)
        assertEquals("e2 e3", ada.rows)
        assertFalse(ben.sim.sounds)
        ben.picks(song(7), song(8))
        pass(3_000)
        assertInStep(ada, ben)
        assertEquals("e7 e8", ada.rows)
    }

    @Test
    fun `a song that is only on one phone stays that phone's`() = room {
        val (ada, ben) = together()
        val file = song(5).copy(videoId = "content://media/5", localUri = "content://media/5")
        ada.session.addMediaItems(1, listOf(file.toMediaItem(), song(6).toMediaItem()))
        pass(1_000)
        assertEquals("e1 e6 e2 e3", ada.rows)
        assertEquals("e1 e6 e2 e3", ben.rows)
        ada.picks(file)
        pass(3_000)
        assertTrue("theirs to hear", ada.sim.sounds && ada.sim.entry == "e5")
        assertTrue("the session goes on", ada.away && ben.sim.sounds && ben.sim.entry == "e1")
        assertEquals(listOf<PartyNotice>(PartyNotice.OnlyHere), ada.notices)
        ada.returns.tryEmit(Unit)
        pass(3_000)
        assertInStep(ada, ben)
    }

    @Test
    fun `an output that ignores the speed is corrected by jumps, few and far between`() = room {
        val (ada, ben) = together(b = phone("Ben", rate = 0.997, takesSpeed = false))
        ben.sim.heard.clear()
        pass(150_000)
        val jumps = ben.sim.heard.count { it.startsWith("jump") }
        assertTrue("$jumps jumps: ${ben.sim.heard}", jumps in 1..4)
        assertInStep(ada, ben, within = 450.0)
    }

    @Test
    fun `a clock read a little wrong does not make a phone restless`() = room {
        val (ada, ben) = together(b = phone("Ben", clockErrorMs = 25))
        ben.sim.heard.clear()
        pass(60_000)
        assertTrue(ben.sim.heard.isEmpty())
        assertInStep(ada, ben, within = 60.0)
    }

    @Test
    fun `leaving gives back the guest's own queue and lets the host's music go on`() = room {
        val (ada, ben) = together()
        assertEquals(listOf("save", "enter", "taken"), ben.hooks)
        ben.link.leave()
        pass(500)
        assertEquals("own queue back", ben.hooks.last())
        assertFalse(ben.sim.wanted)
        assertTrue(ada.sim.sounds)
        ada.sim.heard.clear()
        ada.link.leave()
        pass(500)
        assertEquals("keep", ada.hooks.last())
        assertTrue(ada.sim.heard.isEmpty() && ada.sim.sounds)
        assertFalse(ada.sync.inParty)
        // And the phone is its own again.
        ada.session.pause()
        assertFalse(ada.sim.wanted)
    }

    @Test
    fun `a server that no longer answers does not keep a play button from working`() = room {
        val (ada, _) = together()
        ada.session.pause()
        pass(1_000)
        server.deaf = true
        ada.session.play()
        pass(200)
        assertFalse(ada.sim.sounds)
        pass(3_500)
        assertTrue(ada.sim.sounds)
    }

    @Test
    fun `a line that breaks does not stop the music, and what was done meanwhile is told when it is back`() = room {
        val (ada, _) = together()
        ada.sim.heard.clear()
        ada.said.value = ada.said.value.copy(connected = false)
        pass(5_000)
        assertTrue(ada.sim.heard.isEmpty() && ada.sim.sounds)
        ada.session.seekToNextMediaItem()
        ada.session.play()
        pass(1_000)
        assertTrue("nothing to wait for", ada.sim.sounds && ada.sim.entry == "e2")
        server.tell()
        pass(4_000)
        assertEquals("e2", server.playback.track?.entry)
        assertTrue(ada.sim.sounds)
    }

    @Test
    fun `a line that breaks while everyone waits for a start does not keep the phone quiet`() = room {
        val (ada, _) = together()
        ada.picks(song(7))
        // Ben is still loading it.
        pass(500)
        assertTrue(ada.said.value.playback.starting && !ada.sim.sounds)
        server.deaf = true
        ada.said.value = ada.said.value.copy(connected = false)
        assertTrue(ada.session.playWhenReady)
        pass(12_000)
        assertTrue(ada.sim.sounds)
    }

    @Test
    fun `a tap while a song still loads here does not stop it for everyone`() = room {
        val (ada, ben) = together()
        ada.picks(song(7), song(8), song(9))
        pass(700)
        assertFalse("Ben still loads it", ben.sim.sounds)
        ben.session.removeMediaItem(ben.sim.index + 2)
        pass(6_000)
        assertFalse(server.told.toString(), "Ben pause" in server.told)
        assertInStep(ada, ben)
        assertEquals("e7 e8", ada.rows)
        ada.picks(song(10), song(11))
        pass(700)
        ben.session.seekToNextMediaItem()
        pass(6_000)
        assertEquals("e11", ada.sim.entry)
        assertInStep(ada, ben)
    }

    @Test
    fun `a phone that loads for long comes in where the others are`() = room {
        val (ada, ben) = together(a = phone("Ada", loadMs = 5_000), b = phone("Ben"))
        pass(8_000)
        ada.picks(song(7), song(8))
        pass(4_000)
        assertTrue("Ben does not wait for ever", ben.sim.sounds && !ada.sim.sounds)
        // What is done meanwhile is no seek.
        ada.session.addMediaItems(ada.sim.index + 1, listOf(song(9).toMediaItem()))
        pass(9_000)
        assertInStep(ada, ben)
        assertFalse(server.told.toString(), server.told.any { it.endsWith("seek") })
        assertEquals("e7 e9 e8", ben.rows)
    }

    @Test
    fun `a song longer than it says plays to its end`() = room {
        val (ada, ben) = together(seconds = 60)
        server.playback = server.playback.copy(track = server.playback.track!!.copy(ms = 20_000))
        server.tell()
        listOf(ada, ben).forEach { it.sim.heard.clear() }
        pass(45_000)
        assertInStep(ada, ben)
        assertTrue("${ada.sim.heard} ${ben.sim.heard}", ada.sim.heard.isEmpty() && ben.sim.heard.isEmpty())
    }

    @Test
    fun `songs only on the host's phone are back in its queue afterwards`() = room {
        val ada = phone("Ada")
        fun mine(n: Int) = song(n).copy(videoId = "content://media/$n", localUri = "content://media/$n")
        ada.has(song(1), mine(2), mine(3), song(4), mine(5), playing = true)
        pass(500)
        server.enter(ada)
        pass(2_000)
        assertEquals("e1 e4", ada.rows)
        assertEquals(listOf("e5", "e3", "e2"), ada.letGo)
        ada.link.leave()
        pass(200)
        assertEquals("e1 e2 e3 e4 e5", ada.rows)
        assertTrue(ada.sim.sounds)
    }

    @Test
    fun `a guest whose line is down gets their own queue back all the same`() = room {
        val (_, ben) = together()
        ben.said.value = ben.said.value.copy(connected = false)
        pass(1_000)
        ben.link.leave()
        pass(200)
        assertEquals("own queue back", ben.hooks.last())
    }

    @Test
    fun `a pause holds on a line that is dead without anyone knowing`() = room {
        val (ada, _) = together()
        server.deaf = true
        ada.session.pause()
        pass(15_000)
        assertFalse(ada.sim.sounds)
        // The line is found to be down, and is back.
        ada.said.value = ada.said.value.copy(connected = false)
        pass(2_000)
        server.deaf = false
        server.tell()
        pass(3_000)
        assertFalse(ada.sim.sounds)
        assertFalse(server.playback.playing)
    }

    @Test
    fun `stop quiets one phone, and play brings it back`() = room {
        val (ada, ben) = together()
        ada.session.stop()
        pass(5_000)
        assertTrue(ben.sim.sounds && !ada.sim.sounds)
        ada.session.play()
        pass(3_000)
        assertInStep(ada, ben)
    }

    @Test
    fun `a player that comes late to one's own session takes what plays there`() = room {
        val ben = phone("Ben")
        val ada = phone("Ada")
        ada.has(song(1), song(2))
        server.playback = server.playback.copy(seq = 4, track = PartyTrack("e5", song(5).videoId, "Song 5", "Someone", ms = 200_000), playing = true, at = server.clock())
        server.enter(ada)
        server.enter(ben)
        pass(3_000)
        assertFalse(server.told.toString(), "Ada track" in server.told)
        assertEquals("e5", ada.sim.entry)
        assertInStep(ada, ben)
    }

    @Test
    fun `rows somebody else moves are let go of by the list they came from`() = room {
        val (ada, ben) = together()
        ben.session.removeMediaItem(ben.sim.index + 1)
        pass(1_000)
        assertEquals("e1 e3", ada.rows)
        assertEquals(listOf("e2", "e3"), ada.letGo)
    }

    @Test
    fun `play after a stop is for everybody when the others are paused`() = room {
        val (ada, ben) = together()
        ada.session.pause()
        pass(1_000)
        ada.session.stop()
        pass(1_000)
        ada.session.play()
        pass(4_000)
        assertInStep(ada, ben)
    }

    @Test
    fun `a song that ran out while everybody stood aside makes way for the next`() = room {
        val (ada, ben) = together(seconds = 20)
        ada.session.stop()
        ben.session.stop()
        pass(60_000)
        assertEquals("e1", server.playback.track?.entry)
        ada.session.play()
        pass(4_000)
        assertEquals("e2", ada.sim.entry)
        assertTrue(ada.sim.sounds)
        ben.session.play()
        pass(4_000)
        assertInStep(ada, ben)
    }

    @Test
    fun `a pause while the line is down stays this phone's when the others have gone on`() = room {
        val (ada, ben) = together()
        ada.said.value = ada.said.value.copy(connected = false)
        ada.session.pause()
        pass(1_000)
        // Only Ben is told.
        ada.heardNothing = true
        ben.session.seekToNextMediaItem()
        pass(4_000)
        ada.heardNothing = false
        server.tell()
        pass(4_000)
        assertFalse(ada.sim.sounds)
        assertTrue(ada.away && ben.sim.sounds)
        ada.session.play()
        pass(4_000)
        assertInStep(ada, ben)
    }

    @Test
    fun `a phone that still loads shows that it plays, and play there changes nothing`() = room {
        val (ada, ben) = together(a = phone("Ada", loadMs = 6_000), b = phone("Ben"))
        pass(8_000)
        ben.picks(song(7), song(8))
        pass(3_000)
        assertTrue(ben.sim.sounds && !ada.sim.sounds)
        assertTrue(ada.session.playWhenReady)
        assertEquals(Player.STATE_BUFFERING, ada.session.playbackState)
        ada.session.play()
        pass(10_000)
        assertInStep(ada, ben)
        assertEquals(Player.STATE_READY, ada.session.playbackState)
        // And its pause is one.
        ben.picks(song(9))
        pass(3_000)
        assertTrue(ben.sim.sounds && !ada.sim.sounds)
        ada.session.pause()
        assertFalse(ada.session.playWhenReady)
        pass(1_000)
        assertFalse(ben.sim.sounds || ada.session.playWhenReady)
    }

    @Test
    fun `a pause counts although the song starts at that very moment`() = room {
        val (ada, ben) = together()
        ada.picks(song(7), song(8))
        while (server.playback.track?.entry != "e7" || server.playback.starting) pass(10)
        pass(100)
        assertTrue("Ben is still to hear of the start", ben.said.value.playback.starting)
        ben.session.pause()
        pass(1_500)
        assertFalse(server.playback.playing)
        assertFalse(ada.sim.sounds || ben.sim.sounds)
    }

    @Test
    fun `pause and play in quick succession end in play`() = room {
        val (ada, ben) = together()
        ben.session.pause()
        pass(100)
        ben.session.play()
        pass(4_000)
        assertTrue(server.playback.playing)
        assertInStep(ada, ben)
        ada.session.pause()
        pass(100)
        ada.session.play()
        pass(100)
        ada.session.pause()
        pass(4_000)
        assertFalse(server.playback.playing || ada.sim.sounds || ben.sim.sounds)
    }
}
