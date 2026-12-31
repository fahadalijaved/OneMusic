package com.fahadali.onemusic.engine.stats

import com.fahadali.onemusic.engine.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.YearMonth
import java.time.ZoneOffset

class ListeningRecorderTest {

    @get:Rule val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val wallClock = 1_796_342_400_000L // 2026-12-04, UTC
    private var elapsed = 0L
    private var paused = false
    private val store by lazy { ListeningStore(folder.root, scope, clock = { wallClock }, zone = { ZoneOffset.UTC }) }
    private val recorder by lazy { ListeningRecorder(store, clock = { elapsed }, enabled = { !paused }) }

    @After
    fun tearDown() = scope.cancel()

    private fun song(id: String, length: String? = null) = Song(
        videoId = "content://media/external/audio/media/$id",
        title = "Song $id",
        artist = "Artist feat. Guest",
        thumbnailUrl = null,
        durationText = length,
        albumName = "Album",
        localUri = "content://media/external/audio/media/$id",
    )

    /** [count] ticks of [song], [stepMs] apart. */
    private fun play(song: Song, count: Int, stepMs: Long = 5_000L, durationMs: Long = 0L) {
        repeat(count) {
            recorder.onSample(song, durationMs)
            elapsed += stepMs
        }
    }

    private fun month() = runBlocking {
        store.flushAndAwait()
        store.read(YearMonth.of(2026, 12))
    }

    private fun track(id: String) = month()?.tracks?.firstOrNull { it.id.endsWith("/$id") }

    @Test
    fun theFirstTickAnchorsAndLaterTicksAddTheirStep() {
        play(song("a"), count = 4)
        // Four ticks: one anchor, three steps of five seconds.
        assertEquals(15_000L, track("a")!!.ms)
        assertEquals(0, track("a")!!.plays)
    }

    @Test
    fun aPlayIsHalfTheTrackAtMostFourMinutesAndAtLeastThirtySeconds() {
        // A 3-minute song: a play after 90 s.
        play(song("short"), count = 18, durationMs = 180_000L)
        assertEquals(0, track("short")!!.plays)
        play(song("short"), count = 2, durationMs = 180_000L)
        assertEquals(1, track("short")!!.plays)
        // Counted once however long it goes on.
        play(song("short"), count = 30, durationMs = 180_000L)
        assertEquals(1, track("short")!!.plays)

        // A 20-minute track: a play after 4 minutes, not 10.
        recorder.onStopped()
        play(song("long"), count = 48, durationMs = 1_200_000L)
        assertEquals(0, track("long")!!.plays)
        play(song("long"), count = 1, durationMs = 1_200_000L)
        assertEquals(1, track("long")!!.plays)

        // A 40-second track still needs 30 s; the row's own length stands in for the player's.
        recorder.onStopped()
        play(song("tiny", length = "0:40"), count = 7)
        assertEquals(1, track("tiny")!!.plays)
    }

    @Test
    fun aLongGapCountsAsOneCappedStep() {
        play(song("a"), count = 2)
        elapsed += 3_600_000L
        play(song("a"), count = 1)
        assertEquals(5_000L + ListeningRecorder.MAX_STEP_MS, track("a")!!.ms)
    }

    @Test
    fun anotherTrackAnchorsAgain() {
        play(song("a"), count = 3)
        play(song("b"), count = 3)
        assertEquals(10_000L, track("a")!!.ms)
        assertEquals(10_000L, track("b")!!.ms)
    }

    @Test
    fun aStopMeansTheNextTickOnlyAnchors() {
        play(song("a"), count = 3)
        recorder.onStopped()
        elapsed += 7_000L
        play(song("a"), count = 1)
        assertEquals(10_000L, track("a")!!.ms)
    }

    @Test
    fun everySixthStepIsWrittenWithoutBeingAsked() {
        play(song("a"), count = 7)
        // Not flushed by the test: the recorder wrote after six steps (in the background).
        var written = store.read(YearMonth.of(2026, 12))
        var waited = 0
        while (written == null && waited < 5_000) {
            Thread.sleep(20)
            waited += 20
            written = store.read(YearMonth.of(2026, 12))
        }
        assertEquals(30_000L, written!!.tracks.single().ms)
    }

    @Test
    fun pausedHistoryRecordsNothing() {
        paused = true
        play(song("a"), count = 10)
        assertNull(month())
        paused = false
        play(song("a"), count = 2)
        assertEquals(5_000L, track("a")!!.ms)
    }
}
