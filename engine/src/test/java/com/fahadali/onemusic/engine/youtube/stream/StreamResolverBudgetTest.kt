package com.fahadali.onemusic.engine.youtube.stream

import com.fahadali.onemusic.engine.net.MonotonicClock
import com.fahadali.onemusic.engine.playback.stream.UnplayableException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException

/**
 * A track's stream is found within a bounded time, and a walk that came up empty is a verdict the player acts on (it passes the track
 * over with a notice) instead of a plain failure every layer above retries from the top, minutes of silent buffering in all.
 */
class StreamResolverBudgetTest {

    private val realClock = MonotonicClock.nowMs

    @After
    fun tearDown() {
        MonotonicClock.nowMs = realClock
        StreamResolver.forgetVerdicts()
        StreamResolver.forgetResolved()
    }

    @Test
    fun aStepThatAnswersInTimeIsAnswered() = runBlocking {
        assertEquals("url", StreamResolver.withinBudget(1_000, "ask") { "url" })
        assertNull(StreamResolver.withinBudget<String?>(1_000, "ask") { null })
    }

    @Test
    fun aStepThatNeverAnswersRunsOutOfTime() = runBlocking {
        try {
            StreamResolver.withinBudget(50, "InnerTubeX") { awaitCancellation() }
            fail()
        } catch (e: StreamResolver.OutOfTimeException) {
            assertEquals(50L, e.budgetMs)
        }
    }

    @Test
    fun aStepBlockedWhereCancellingCannotReachIsNotWaitedFor() = runBlocking {
        val start = System.nanoTime()
        try {
            // A script engine or a socket read: blocks the thread and never looks at cancellation.
            StreamResolver.withinBudget(100, "extraction") { Thread.sleep(3_000) }
            fail()
        } catch (e: StreamResolver.OutOfTimeException) {
            val waitedMs = (System.nanoTime() - start) / 1_000_000
            assertTrue("waited ${waitedMs}ms", waitedMs < 2_000)
        }
    }

    @Test
    fun aStepsFailureIsPassedOnAsItIs() = runBlocking {
        val failure = IOException("refused")
        try {
            StreamResolver.withinBudget(1_000, "ask") { throw failure }
            fail()
        } catch (e: IOException) {
            assertEquals("refused", e.message)
        }
    }

    @Test
    fun aWalkThatCameUpEmptyIsPassedOverForAWhile() {
        val outOfTime = StreamResolver.verdictFor(StreamResolver.OutOfTimeException(25_000, "extraction"))
        assertEquals(StreamResolver.NO_STREAM to StreamResolver.NO_STREAM_TTL_MS, outOfTime)
        val refused = StreamResolver.verdictFor(IOException("Sign in to confirm that you're not a bot"))
        assertEquals(StreamResolver.NOT_TRUSTED to StreamResolver.NOT_TRUSTED_TTL_MS, refused)
    }

    @Test
    fun aPermanentReasonKeepsItsOwnWordsAndItsLongerMemory() {
        val (reason, ttlMs) = StreamResolver.verdictFor(UnplayableException(StreamResolver.LIVE))!!
        assertEquals(StreamResolver.LIVE, reason)
        assertTrue(ttlMs > StreamResolver.NO_STREAM_TTL_MS)
    }

    @Test
    fun noConnectionIsNotAVerdictOnTheTrack() {
        assertNull(StreamResolver.verdictFor(UnknownHostException("www.youtube.com")))
        assertNull(StreamResolver.verdictFor(IOException("player request failed", ConnectException("refused"))))
    }

    @Test
    fun aRememberedEmptyWalkIsAnsweredAtOnceUntilItLapses() = runBlocking {
        var now = 1_000_000L
        MonotonicClock.nowMs = { now }
        StreamResolver.rememberUnplayable("safar000001", StreamResolver.NO_STREAM, StreamResolver.NO_STREAM_TTL_MS)
        try {
            StreamResolver.resolve("safar000001")
            fail()
        } catch (e: UnplayableException) {
            assertEquals(StreamResolver.NO_STREAM, e.reason)
        }
        now += StreamResolver.NO_STREAM_TTL_MS
        assertNull(StreamResolver.unplayableReason("safar000001"))
    }
}
