package com.fahadali.onemusic.engine.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.ExoPlayer
import com.fahadali.onemusic.engine.playback.PlaybackRecovery.Companion.decide
import com.fahadali.onemusic.engine.playback.PlaybackRecovery.Step
import com.fahadali.onemusic.engine.playback.stream.UnplayableException
import com.fahadali.onemusic.engine.youtube.stream.StreamResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackRecoveryTest {

    @Test
    fun aPassingFailureIsRetriedBeforeItIsSkipped() {
        assertEquals(Step.RETRY, decide(permanent = false, attempts = 1, neverStarted = false, consecutiveSkips = 0))
        assertEquals(Step.RETRY, decide(permanent = false, attempts = PlaybackRecovery.MAX_RECOVERIES, neverStarted = false, consecutiveSkips = 0))
        assertEquals(Step.SKIP, decide(permanent = false, attempts = PlaybackRecovery.MAX_RECOVERIES + 1, neverStarted = true, consecutiveSkips = 0))
    }

    @Test
    fun aTrackThatFailedPartWayIsLeftWhereItIs() {
        assertEquals(Step.STOP, decide(permanent = false, attempts = PlaybackRecovery.MAX_RECOVERIES + 1, neverStarted = false, consecutiveSkips = 0))
    }

    @Test
    fun aMissingFileIsSkippedAtOnce() {
        assertEquals(Step.SKIP, decide(permanent = true, attempts = 1, neverStarted = true, consecutiveSkips = 0))
    }

    @Test
    fun tooManySkipsInARowStop() {
        assertEquals(
            Step.STOP,
            decide(permanent = false, attempts = PlaybackRecovery.MAX_RECOVERIES + 1, neverStarted = true, consecutiveSkips = PlaybackRecovery.MAX_CONSECUTIVE_SKIPS),
        )
    }

    @Test
    fun permanentCodes() {
        assertTrue(PlaybackRecovery.isPermanent(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND))
        assertTrue(PlaybackRecovery.isPermanent(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED))
        assertFalse(PlaybackRecovery.isPermanent(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertFalse(PlaybackRecovery.isPermanent(PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED))
    }

    @Test
    fun skipsEndOnceEveryTrackOfTheQueueHadItsTurn() {
        assertEquals(Step.SKIP, decide(permanent = true, attempts = 1, neverStarted = true, consecutiveSkips = 0, skipsSinceSound = 2, queueSize = 3))
        assertEquals(Step.STOP, decide(permanent = true, attempts = 1, neverStarted = true, consecutiveSkips = 0, skipsSinceSound = 3, queueSize = 3))
        assertEquals(
            Step.STOP,
            decide(permanent = false, attempts = PlaybackRecovery.MAX_RECOVERIES + 1, neverStarted = true, consecutiveSkips = 0, skipsSinceSound = 1, queueSize = 1),
        )
    }

    /**
     * A repeat-all queue as ExoPlayer runs it: there is always a next row (the last wraps to the first, a single row to itself), and
     * each row fails again as soon as it is prepared. Returns the skips made before playback stopped, or -1 if it never did.
     */
    private fun skipsUntilStop(rows: Int, error: Int): Int {
        val scope = TestScope()
        val log = mutableListOf<String>()
        val items = List(rows) { MediaItem.Builder().setMediaId("m$it").build() }
        var index = 0
        var skips = 0
        var failed = false
        lateinit var recovery: PlaybackRecovery
        val deck: ExoPlayer = RecordingPlayers.exoPlayer(
            log, "deck",
            mapOf(
                "getMediaItemCount" to rows,
                "getCurrentMediaItemIndex" to { _: Array<Any?> -> index },
                "getCurrentMediaItem" to { _: Array<Any?> -> items[index] },
                "getCurrentPosition" to 0L,
                "hasNextMediaItem" to true,
                "seekToNextMediaItem" to { _: Array<Any?> ->
                    val before = index
                    index = (index + 1) % rows
                    skips++
                    if (index != before) recovery.onTrackBecameCurrent(items[index].mediaId)
                },
                "prepare" to { _: Array<Any?> -> failed = true },
            ),
        )
        recovery = PlaybackRecovery(scope) { deck }
        recovery.recoverFrom(PlaybackException("unreadable", null, error), deck)
        repeat(rows * 4 + PlaybackRecovery.MAX_CONSECUTIVE_SKIPS * 4) {
            scope.advanceUntilIdle()
            if (!failed) return skips
            failed = false
            recovery.recoverFrom(PlaybackException("unreadable", null, error), deck)
        }
        return -1
    }

    @Test
    fun aRepeatAllQueueOfMissingFilesStopsAfterOneRound() {
        assertEquals(5, skipsUntilStop(rows = 5, error = PlaybackException.ERROR_CODE_IO_NO_PERMISSION))
        assertEquals(30, skipsUntilStop(rows = 30, error = PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND))
    }

    @Test
    fun aSingleMissingFileOnRepeatAllIsSkippedOnceAndThenLeft() {
        assertEquals(1, skipsUntilStop(rows = 1, error = PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED))
    }

    @Test
    fun aRepeatAllQueueThatNeverStartsStopsAtTheShortLimit() {
        // Each row is retried first, then skipped; only MAX_CONSECUTIVE_SKIPS of those in a row.
        assertEquals(
            PlaybackRecovery.MAX_CONSECUTIVE_SKIPS,
            skipsUntilStop(rows = 10, error = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED),
        )
    }

    /**
     * A song that stalls mid-way offline: when the phone dropped offline by itself it waits for the connection (no skip, nothing
     * prepared); in Offline mode it is passed over at once, since no connection is coming.
     */
    @Test
    fun offlineModeSkipsButADroppedConnectionWaits() {
        fun run(manual: Boolean): List<String> {
            val scope = TestScope()
            val log = mutableListOf<String>()
            val items = List(3) { MediaItem.Builder().setMediaId("m$it").build() }
            var index = 0
            val deck: ExoPlayer = RecordingPlayers.exoPlayer(
                log, "deck",
                mapOf(
                    "getMediaItemCount" to items.size,
                    "getCurrentMediaItemIndex" to { _: Array<Any?> -> index },
                    "getCurrentMediaItem" to { _: Array<Any?> -> items[index] },
                    "getCurrentPosition" to 61_000L,
                    "hasNextMediaItem" to true,
                    "seekToNextMediaItem" to { _: Array<Any?> -> index++; log += "deck.next" },
                ),
            )
            val recovery = PlaybackRecovery(
                scope = scope,
                player = { deck },
                isOffline = { true },
                awaitOnline = { kotlinx.coroutines.awaitCancellation() },
                manualOffline = { manual },
            )
            recovery.onPlaying("m0")
            recovery.recoverFrom(PlaybackException("stalled", null, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED), deck)
            scope.advanceUntilIdle()
            recovery.release()
            return log
        }
        val automatic = run(manual = false)
        assertFalse("a dropped connection waits: $automatic", "deck.next" in automatic)
        assertTrue("nothing prepared while waiting: $automatic", automatic.none { it.startsWith("deck.prepare") })
        val manual = run(manual = true)
        assertTrue("Offline mode passes it over: $manual", "deck.next" in manual)
    }

    /** A connection YouTube turns away: a few tracks are passed over, not a whole playlist. A takedown among them skips as ever. */
    @Test
    fun whenYouTubeGivesNothingItStopsAfterAFew() {
        val few = PlaybackRecovery.MAX_CONSECUTIVE_SKIPS
        assertEquals(Step.SKIP, decide(permanent = true, attempts = 1, neverStarted = true, consecutiveSkips = few - 1, unserved = true))
        assertEquals(Step.STOP, decide(permanent = true, attempts = 1, neverStarted = true, consecutiveSkips = few, unserved = true))
        assertEquals(Step.SKIP, decide(permanent = true, attempts = 1, neverStarted = true, consecutiveSkips = few))
    }

    /** What is wrong with the connection is told once, and again when the listener tries again, who then has a few skips to spare too. */
    @Test
    fun aConnectionYouTubeDoesNotTrustIsToldOncePerTry() {
        val scope = TestScope()
        val items = List(20) { MediaItem.Builder().setMediaId("m$it").build() }
        var index = 0
        val deck: ExoPlayer = RecordingPlayers.exoPlayer(
            mutableListOf(), "deck",
            mapOf(
                "getMediaItemCount" to items.size,
                "getCurrentMediaItemIndex" to { _: Array<Any?> -> index },
                "getCurrentMediaItem" to { _: Array<Any?> -> items[index] },
                "getCurrentPosition" to 0L,
                "hasNextMediaItem" to true,
                "seekToNextMediaItem" to { _: Array<Any?> -> index++ },
            ),
        )
        val told = mutableListOf<String>()
        val recovery = PlaybackRecovery(scope, onUnplayable = { _, reason -> told += reason }) { deck }
        fun failUntilItStops() {
            do {
                val before = index
                recovery.recoverFrom(PlaybackException("refused", UnplayableException(StreamResolver.NOT_TRUSTED), PlaybackException.ERROR_CODE_IO_UNSPECIFIED), deck)
                scope.advanceUntilIdle()
            } while (index != before)
        }
        failUntilItStops()
        assertEquals(PlaybackRecovery.MAX_CONSECUTIVE_SKIPS, index)
        assertEquals(1, told.size)
        recovery.onListenerAction()
        failUntilItStops()
        assertEquals(2 * PlaybackRecovery.MAX_CONSECUTIVE_SKIPS, index)
        assertEquals(2, told.size)
    }
}
