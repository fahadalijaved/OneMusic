package com.fahadali.onemusic.ui.player.now

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.playback.stream.status.StreamPhase
import com.fahadali.onemusic.engine.playback.stream.status.StreamStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** What the open Stream details has shown of a song stays in its place, through the rests between its parts and once all of it is there. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = Application::class)
class SteadyDetailsTest {

    private val context: Application = ApplicationProvider.getApplicationContext()
    private val text = StreamStatusText(context)
    private val steady = SteadyDetails(context)

    private fun show(st: StreamStatus) = steady.of(st, StreamDetailsContent.of(context, text, st))
    private fun StreamDetailsContent.figures() = tiles.map { "${it.label} ${it.value}" }
    private fun StreamDetailsContent.labels() = rows.map { it.label }

    private val part = StreamStatus(
        phase = StreamPhase.STREAMING, mediaId = "a", codecMime = "audio/opus", containerMime = "audio/webm", kbps = 152, sampleRateHz = 48_000,
        channels = 2, sizeBytes = 4_100_000, throughputBps = 4_300_000, transferring = true, aheadMs = 130_000, downloadedBytes = 2_300_000, itag = 251, resolveMs = 600,
    )
    private val rest = part.copy(transferring = false, aheadMs = 190_000)
    private val saved = rest.copy(phase = StreamPhase.SAVED, loadedToEnd = true, cachedBytes = 4_100_000, downloadedBytes = 4_100_000)

    @Test
    fun aRestBetweenTwoPartsChangesNothingButTheFigures() {
        val first = show(part)
        assertEquals(listOf("Speed 4.3 MB/s", "Ahead 2 min", "Bitrate 152 kbps", "Size 4.1 MB"), first.figures())
        val between = show(rest)
        assertEquals(listOf("Last speed 4.3 MB/s", "Ahead 3 min", "Bitrate 152 kbps", "Size 4.1 MB"), between.figures())
        assertEquals(first.labels(), between.labels())
        assertTrue(between.graph)
    }

    @Test
    fun beforeAnythingIsMeasuredThePlacesAreThere() {
        val none = show(StreamStatus(phase = StreamPhase.STREAMING, mediaId = "a", transferring = true, kbps = 152, sizeBytes = 4_100_000))
        assertEquals(listOf("Speed –", "Ahead 0 s", "Bitrate 152 kbps", "Size 4.1 MB"), none.figures())
    }

    @Test
    fun onceAllOfItIsThereTheSamePlacesHaveTheFinishedFigures() {
        val before = show(part)
        val after = show(saved)
        assertEquals("Ready offline", after.hero)
        assertEquals(listOf("Last speed 4.3 MB/s", "Ahead All", "Bitrate 152 kbps", "Size 4.1 MB"), after.figures())
        assertTrue("the graph of how it came", after.graph)
        assertTrue("no detail has gone", after.labels().containsAll(before.labels()))
        assertEquals("Whole song", after.rows.first { it.label == "Kept on this phone" }.value)
    }

    /** Nothing comes: whatever it says, it is not the speed. */
    @Test
    fun withoutANetworkItIsTheLastSpeed() {
        show(part)
        for (phase in listOf(StreamPhase.WAITING_OFFLINE, StreamPhase.RETRYING, StreamPhase.FAILED)) {
            assertEquals("Last speed 4.3 MB/s", show(rest.copy(phase = phase)).figures().first())
        }
    }

    /** Fetched ahead, the next song says that it streams until its store has been looked at: only what is known shows, and it goes once. */
    @Test
    fun theNextSongIsNotTakenForAStreamBeforeThatIsKnown() {
        show(part)
        val look = show(StreamStatus(phase = StreamPhase.STREAMING, mediaId = "b", kbps = 139, sizeBytes = 2_700_000, aheadMs = 20_000))
        assertEquals(listOf("Speed –", "Ahead –", "Bitrate 139 kbps", "Size 2.7 MB"), look.figures())
        val there = show(saved.copy(mediaId = "b", kbps = 139, sizeBytes = 2_700_000, cachedBytes = 2_700_000, throughputBps = 0))
        assertEquals(listOf("Bitrate 139 kbps", "Size 2.7 MB"), there.figures())
        // Opened at that moment it has no places to keep, and makes none.
        val fresh = SteadyDetails(context).of(look(), StreamDetailsContent.of(context, text, look()))
        assertEquals(listOf("Bitrate 139 kbps", "Size 2.7 MB"), fresh.figures())
    }

    private fun look() = StreamStatus(phase = StreamPhase.STREAMING, mediaId = "b", kbps = 139, sizeBytes = 2_700_000, aheadMs = 20_000)

    @Test
    fun aSongThatWasThereBeforeShowsNoneOfThat() {
        val c = show(saved.copy(downloadedBytes = 0))
        assertEquals(listOf("Bitrate 152 kbps", "Size 4.1 MB"), c.figures())
        assertFalse(c.graph)
    }

    @Test
    fun theNextSongHasThePlacesWhileItIsFoundAndOnlyItsOwnOncePlaying() {
        show(part)
        show(saved)
        val finding = show(StreamStatus(phase = StreamPhase.FINDING, mediaId = "b", findingMs = 300))
        assertEquals(listOf("Speed –", "Ahead –", "Bitrate –", "Size –"), finding.figures())
        assertTrue(finding.graph)
        assertTrue("nothing of the last song", finding.rows.none { it.value == "Whole song" })
        // It turns out to be on the phone already.
        val there = show(saved.copy(mediaId = "b", downloadedBytes = 0))
        assertEquals(listOf("Bitrate 152 kbps", "Size 4.1 MB"), there.figures())
        assertFalse(there.graph)
        assertTrue(there.rows.none { it.value == "–" })
    }

    @Test
    fun theLineKeepsTheSpeedThroughARestAndNotForLong() {
        val speed = SteadySpeed()
        fun line(st: StreamStatus, at: Long) = text.line(speed.of(st, at))
        assertEquals("Streaming · Opus 152 kbps · 4.3 MB/s · 2 min ahead", line(part, 0))
        assertEquals("Streaming · Opus 152 kbps · 4.3 MB/s · 3 min ahead", line(rest, 900))
        assertEquals(2_100L, speed.leftMs(900))
        assertEquals("Streaming · Opus 152 kbps · 3 min ahead", line(rest, 3_100))
        assertEquals(0L, speed.leftMs(3_100))
        assertEquals("another song has its own", "Streaming · Opus 152 kbps · 3 min ahead", line(part, 4_000).let { line(rest.copy(mediaId = "b"), 4_100) })
    }
}
