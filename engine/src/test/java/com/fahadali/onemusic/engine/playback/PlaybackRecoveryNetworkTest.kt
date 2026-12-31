package com.fahadali.onemusic.engine.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.ExoPlayer
import com.fahadali.onemusic.engine.playback.stream.UnplayableException
import com.fahadali.onemusic.engine.playback.stream.isUnplayable
import com.fahadali.onemusic.engine.playback.stream.status.RecoveryState
import com.fahadali.onemusic.engine.youtube.stream.StreamResolver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackRecoveryNetworkTest {

    private val scope = TestScope()
    private val log = mutableListOf<String>()
    private val items = List(8) { MediaItem.Builder().setMediaId("track$it").build() }
    private var index = 0
    private var position = 42_000L
    private var offline = false
    private var manual = false
    private var online = CompletableDeferred<Unit>()
    private val discarded = mutableListOf<Pair<String, Boolean>>()
    private lateinit var recovery: PlaybackRecovery

    private val deck: ExoPlayer = RecordingPlayers.exoPlayer(
        log, "deck",
        mapOf(
            "getMediaItemCount" to items.size,
            "getCurrentMediaItemIndex" to { _: Array<Any?> -> index },
            "getCurrentMediaItem" to { _: Array<Any?> -> items[index] },
            "getCurrentPosition" to { _: Array<Any?> -> position },
            "hasNextMediaItem" to true,
            "seekToNextMediaItem" to { _: Array<Any?> ->
                index++
                log += "deck.next"
                recovery.onTrackBecameCurrent(items[index].mediaId)
            },
        ),
    )

    private fun recovery() = PlaybackRecovery(
        scope = scope,
        player = { deck },
        isOffline = { offline },
        awaitOnline = { online.await() },
        manualOffline = { manual },
        discard = { id, keepComplete -> discarded += id to keepComplete },
    ).also { recovery = it }

    private fun failure(code: Int, cause: Throwable? = null) = PlaybackException("failed", cause, code)

    @Test
    fun offlineItWaitsForTheConnectionInsteadOfSkipping() {
        val recovery = recovery()
        offline = true
        repeat(10) {
            recovery.recoverFrom(failure(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED), deck)
            scope.advanceUntilIdle()
        }
        assertFalse("no skip while offline: $log", "deck.next" in log)
        assertTrue("nothing prepared yet: $log", log.none { it.startsWith("deck.prepare") })

        offline = false
        online.complete(Unit)
        scope.advanceUntilIdle()
        assertEquals("the same track, from where it was", listOf("deck.seekTo(0,42000)", "deck.prepare()"), log)
        assertEquals("a part-filled entry goes, a whole one stays", listOf("track0" to true), discarded)
    }

    @Test
    fun failuresWhileOfflineSpendNoSkips() {
        val recovery = recovery()
        offline = true
        repeat(PlaybackRecovery.MAX_CONSECUTIVE_SKIPS * 3) {
            recovery.recoverFrom(failure(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT), deck)
        }
        offline = false
        online.complete(Unit)
        scope.advanceUntilIdle()
        log.clear()

        // Online again, a real failure still gets its full retries before any skip.
        repeat(PlaybackRecovery.MAX_RECOVERIES) {
            recovery.recoverFrom(failure(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED), deck)
            scope.advanceUntilIdle()
        }
        assertFalse(log.toString(), "deck.next" in log)
    }

    @Test
    fun aNetworkFaultKeepsAWholeCopy() {
        val recovery = recovery()
        recovery.recoverFrom(failure(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS), deck)
        scope.advanceUntilIdle()
        assertEquals(listOf("track0" to true), discarded)
        assertTrue(log.toString(), "deck.prepare()" in log)
    }

    @Test
    fun aBadReadThrowsTheEntryAway() {
        val recovery = recovery()
        recovery.recoverFrom(failure(PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED), deck)
        scope.advanceUntilIdle()
        assertEquals(listOf("track0" to false), discarded)
    }

    @Test
    fun anUnplayableTrackIsSkippedAtOnce() {
        val recovery = recovery()
        val wrapped = IOException("load failed", IOException("resolve", UnplayableException("live")))
        recovery.recoverFrom(failure(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, wrapped), deck)
        scope.advanceUntilIdle()
        assertTrue(log.toString(), "deck.next" in log)
        assertTrue("never retried", discarded.isEmpty())
    }

    @Test
    fun unplayableTracksDoNotSpendTheShortLimit() {
        val recovery = recovery()
        repeat(PlaybackRecovery.MAX_CONSECUTIVE_SKIPS + 2) {
            recovery.recoverFrom(failure(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, UnplayableException("private")), deck)
            scope.advanceUntilIdle()
        }
        assertEquals(PlaybackRecovery.MAX_CONSECUTIVE_SKIPS + 2, log.count { it == "deck.next" })
    }

    @Test
    fun networkFaultCodes() {
        assertTrue(PlaybackRecovery.isNetworkFault(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertTrue(PlaybackRecovery.isNetworkFault(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT))
        assertTrue(PlaybackRecovery.isNetworkFault(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
        assertFalse(PlaybackRecovery.isNetworkFault(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND))
        assertFalse(PlaybackRecovery.isNetworkFault(PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED))
    }

    @Test
    fun theCauseChainIsWalkedForUnplayable() {
        assertTrue(isUnplayable(UnplayableException("x")))
        assertTrue(isUnplayable(RuntimeException(IOException(UnplayableException("x")))))
        assertFalse(isUnplayable(IOException("plain")))
        assertFalse(isUnplayable(null))
    }

    @Test
    fun inOfflineModeASongThatNeedsTheNetworkIsPassedOverAtOnce() {
        val recovery = recovery()
        offline = true
        manual = true
        recovery.recoverFrom(failure(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED), deck)
        scope.advanceUntilIdle()
        assertTrue("skipped, not waiting: $log", "deck.next" in log)
        assertEquals(RecoveryState.NONE, recovery.state)
        assertTrue("nothing thrown away: $discarded", discarded.isEmpty())
    }

    @Test
    fun noStreamFoundWhileOfflineWaitsForTheConnection() {
        val recovery = recovery()
        offline = true
        recovery.recoverFrom(failure(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, UnplayableException(StreamResolver.NO_STREAM)), deck)
        scope.advanceUntilIdle()
        assertFalse("not passed over: $log", "deck.next" in log)
        assertEquals(RecoveryState.WAITING_ONLINE, recovery.state)

        offline = false
        online.complete(Unit)
        scope.advanceUntilIdle()
        assertTrue("tried again: $log", "deck.prepare()" in log)
    }

    @Test
    fun aLongTrackIsMendedEveryTimeItPlayedOnWell() {
        val recovery = recovery()
        repeat(PlaybackRecovery.MAX_RECOVERIES * 3) {
            recovery.onPlaying("track0")
            position += PlaybackRecovery.MENDED_AFTER_MS
            log.clear()
            recovery.recoverFrom(failure(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED), deck)
            scope.advanceUntilIdle()
            assertTrue("tried again: $log", "deck.prepare()" in log)
        }
    }

    @Test
    fun aTrackThatFailsAtTheSamePlaceIsLeftThere() {
        val recovery = recovery()
        repeat(PlaybackRecovery.MAX_RECOVERIES) {
            recovery.onPlaying("track0")
            recovery.recoverFrom(failure(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED), deck)
            scope.advanceUntilIdle()
        }
        log.clear()
        recovery.onPlaying("track0")
        position += 1_000L
        recovery.recoverFrom(failure(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED), deck)
        scope.advanceUntilIdle()
        assertEquals("neither tried again nor passed over", emptyList<String>(), log)
    }
}
