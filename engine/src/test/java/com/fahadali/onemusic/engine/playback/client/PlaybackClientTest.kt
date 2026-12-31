package com.fahadali.onemusic.engine.playback.client

import android.os.Bundle
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.SessionResult
import com.fahadali.onemusic.engine.playback.RecordingPlayers
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackClientTest {

    private val log = mutableListOf<String>()
    private var connects = 0
    private var releases = 0

    private inner class FakeLink : SessionLink {
        override val player: Player = RecordingPlayers.player(log, "controller", mapOf("getPlaybackParameters" to PlaybackParameters.DEFAULT))
        override val sessionExtras: Bundle = Bundle()
        override fun send(action: String, args: Bundle): ListenableFuture<SessionResult> = error("not used")
        override fun release() {
            releases++
        }
    }

    private fun TestScope.client() = PlaybackClient(
        connector = { _ ->
            connects++
            Futures.immediateFuture<SessionLink>(FakeLink())
        },
        scope = backgroundScope,
        clock = { testScheduler.currentTime },
    )

    @Test
    fun screensShareOneConnection() = runTest {
        val client = client()
        val first = client.acquire()
        val second = client.acquire()
        runCurrent()
        assertEquals(1, connects)
        assertTrue(client.snapshot.value.connected)
        first.close()
        first.close()
        advanceTimeBy(PlaybackClient.RELEASE_DELAY_MS * 2)
        assertEquals("still held by the second screen", 0, releases)
        second.close()
        runCurrent()
        assertEquals(0, releases)
        assertTrue(client.snapshot.value.connected)
    }

    @Test
    fun theConnectionClosesFiveSecondsAfterTheLastScreenLetsGo() = runTest {
        val client = client()
        client.acquire().close()
        runCurrent()
        advanceTimeBy(PlaybackClient.RELEASE_DELAY_MS - 1)
        assertEquals(0, releases)
        advanceTimeBy(2)
        assertEquals(1, releases)
        assertFalse(client.snapshot.value.connected)
    }

    @Test
    fun comingBackWithinTheWaitKeepsTheConnection() = runTest {
        val client = client()
        client.acquire().close()
        runCurrent()
        advanceTimeBy(PlaybackClient.RELEASE_DELAY_MS - 1_000)
        val again = client.acquire()
        advanceTimeBy(PlaybackClient.RELEASE_DELAY_MS * 2)
        assertEquals(0, releases)
        assertEquals(1, connects)
        again.close()
        advanceTimeBy(PlaybackClient.RELEASE_DELAY_MS + 1)
        assertEquals(1, releases)
    }

    @Test
    fun aCallHoldsTheConnectionWhileItRuns() = runTest {
        val client = client()
        val answer = client.withLink { link -> link.player.pause(); 7 }
        assertEquals(7, answer)
        assertTrue(log.toString(), "controller.pause()" in log)
        advanceTimeBy(PlaybackClient.RELEASE_DELAY_MS + 1)
        assertEquals(1, releases)
    }
}
