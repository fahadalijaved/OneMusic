package com.fahadali.onemusic.engine.playback

import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pausing and resuming with the music going quiet, through the session's own player. */
@OptIn(ExperimentalCoroutinesApi::class)
class PauseFadeTest {

    private var plays = true
    private var volume = 1f
    private var on = true
    private var length = PauseFade.SHORT_MS
    private var duration = 0L
    private val volumes = mutableListOf<Float>()
    private val log = mutableListOf<String>()

    private val deck = RecordingPlayers.player(
        log, "deck",
        mapOf(
            "play" to { _: Array<Any?> -> plays = true; log += "play at $volume"; null },
            "pause" to { _: Array<Any?> -> plays = false; log += "pause at $volume"; null },
            "getPlayWhenReady" to { _: Array<Any?> -> plays },
            "isPlaying" to { _: Array<Any?> -> plays },
            "getPlaybackState" to Player.STATE_READY,
            "getDuration" to { _: Array<Any?> -> duration },
            "getCurrentPosition" to 100_000L,
            "getPlaybackParameters" to PlaybackParameters(1f),
            "getVolume" to { _: Array<Any?> -> volume },
            "setVolume" to { args: Array<Any?> -> volume = args[0] as Float; volumes += volume; null },
        ),
    )

    private fun TestScope.player(): SessionPlayer =
        SessionPlayer(deck, fade = PauseFade(this, { on }, { length }, { currentTime }))

    @Test
    fun `the button says paused at once, the music goes quiet first`() = runTest {
        val player = player()
        player.pause()
        assertFalse(player.playWhenReady)
        assertFalse(player.isPlaying)
        assertTrue(plays)
        advanceTimeBy(PauseFade.SHORT_MS / 2)
        assertTrue("$volume", volume in 0.5f..0.9f)
        advanceTimeBy(PauseFade.SHORT_MS / 2 + 30)
        assertFalse(plays)
        assertFalse(player.playWhenReady)
        assertEquals("silent until it has stopped", 0f, volume, 0.001f)
        assertEquals(volumes.sortedDescending(), volumes)
        advanceUntilIdle()
        assertEquals(1f, volume)
    }

    @Test
    fun `a long one takes its time`() = runTest {
        length = 2_000L
        duration = 200_000L
        val player = player()
        player.pause()
        assertFalse(player.playWhenReady)
        advanceTimeBy(1_900)
        assertTrue(plays)
        assertTrue("$volume", volume in 0.01f..0.2f)
        advanceTimeBy(130)
        assertFalse(plays)
        advanceUntilIdle()
        assertEquals(1f, volume)
    }

    @Test
    fun `at the end of a song it is done before the next one starts`() = runTest {
        length = 2_000L
        duration = 100_700L
        player().pause()
        advanceTimeBy(500)
        assertTrue(plays)
        advanceTimeBy(150)
        assertFalse(plays)
        advanceUntilIdle()
        plays = true
        duration = 100_050L
        player().pause()
        assertFalse("no room for one", plays)
        advanceUntilIdle()
        assertEquals(1f, volume)
    }

    @Test
    fun `it comes back from silence`() = runTest {
        plays = false
        val player = player()
        player.play()
        assertEquals(listOf("play at 0.0"), log)
        assertTrue(player.playWhenReady)
        advanceUntilIdle()
        assertEquals(volumes.sorted(), volumes)
        assertEquals(1f, volume)
    }

    @Test
    fun `resuming halfway never stops the music`() = runTest {
        val player = player()
        player.pause()
        advanceTimeBy(200)
        val low = volume
        player.play()
        assertTrue(player.playWhenReady)
        advanceUntilIdle()
        assertFalse(log.any { it.startsWith("pause") })
        assertTrue(volumes.min() >= low - 0.01f)
        assertEquals(1f, volume)
    }

    @Test
    fun `pausing while it comes back goes down from there`() = runTest {
        plays = false
        val player = player()
        player.play()
        advanceTimeBy(100)
        val reached = volume
        volumes.clear()
        player.pause()
        advanceTimeBy(PauseFade.SHORT_MS + 30)
        assertTrue(volumes.max() <= reached + 0.01f)
        assertFalse(plays)
        advanceUntilIdle()
        assertEquals(1f, volume)
    }

    @Test
    fun `playing again right after the pause starts from silence, and ends at full`() = runTest {
        val player = player()
        player.pause()
        advanceTimeBy(PauseFade.SHORT_MS + 30)
        player.play()
        assertEquals("play at 0.0", log.last())
        advanceUntilIdle()
        assertTrue(plays)
        assertEquals(1f, volume)
    }

    @Test
    fun `a call stops it at once, and the volume is full again`() = runTest {
        val player = player()
        player.pause()
        advanceTimeBy(100)
        plays = false
        advanceUntilIdle()
        assertFalse(player.playWhenReady)
        assertEquals(1f, volume)
    }

    @Test
    fun `a seek or another song ends the pause under way first`() = runTest {
        for (request in listOf<(Player) -> Unit>({ it.seekTo(5_000L) }, { it.seekToNext() }, { it.stop() })) {
            plays = true
            val player = player()
            player.pause()
            advanceTimeBy(100)
            request(player)
            assertFalse(plays)
            assertFalse(player.playWhenReady)
            advanceUntilIdle()
            assertFalse(plays)
            assertEquals(1f, volume)
        }
    }

    @Test
    fun `switched off, or while something else has the volume, a pause is a plain one`() = runTest {
        on = false
        player().pause()
        assertFalse(plays)
        player().play()
        assertTrue(volumes.isEmpty())
        on = true
        volume = 0.4f
        player().pause()
        assertFalse(plays)
        advanceUntilIdle()
        assertEquals("the sleep timer's volume is left alone", 0.4f, volume)
    }
}
