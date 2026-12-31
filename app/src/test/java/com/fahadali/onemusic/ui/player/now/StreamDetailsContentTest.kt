package com.fahadali.onemusic.ui.player.now

import android.app.Application
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.playback.stream.status.StreamPhase
import com.fahadali.onemusic.engine.playback.stream.status.StreamStatus
import com.fahadali.onemusic.engine.runtime.NetworkState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * What Stream details shows: a big status and its line, the figures that apply as tiles, the speed graph only while bytes move (or
 * moved) for the song, and only the details that are known and apply. Never "not known yet".
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = Application::class)
class StreamDetailsContentTest {

    private val context: Application = ApplicationProvider.getApplicationContext()
    private val text = StreamStatusText(context)

    private val opus = StreamStatus(
        mediaId = "a", codecMime = "audio/opus", containerMime = "audio/webm", kbps = 140, kbpsEstimated = true,
        sampleRateHz = 48_000, channels = 2, sizeBytes = 3_300_000,
    )

    private fun of(st: StreamStatus) = StreamDetailsContent.of(context, text, st)

    private fun StreamDetailsContent.labels() = rows.map { it.label }
    private fun StreamDetailsContent.everything() = listOf(hero, subline.orEmpty()) + (tiles + rows).flatMap { listOf(it.label, it.value) }

    @Test
    fun aSavedSongSaysSoAndShowsOnlyWhatApplies() {
        // As the owner's phone had it: saved in full, nothing downloaded this run, the stream not looked up this run.
        val c = of(opus.copy(phase = StreamPhase.SAVED, cachedBytes = 3_300_000, loadedToEnd = true, aheadMs = 100_000))
        assertEquals("Ready offline", c.hero)
        assertEquals("Plays without using data · Opus about 140 kbps", c.subline)
        assertEquals(listOf("Bitrate" to "~140 kbps", "Size" to "3.3 MB"), c.tiles.map { it.label to it.value })
        assertFalse("no graph for a saved song", c.graph)
        assertEquals(listOf("Source", "Format", "Sample rate", "Kept on this phone"), c.labels())
        assertEquals("Whole song", c.rows.first { it.label == "Kept on this phone" }.value)
        assertTrue(c.everything().none { it.contains("Not known") || it.contains("Nothing yet") })
    }

    @Test
    fun streamingShowsTheLiveFiguresAndTheGraph() {
        val c = of(opus.copy(
            phase = StreamPhase.STREAMING, kbps = 160, kbpsEstimated = false, throughputBps = 1_240_000, transferring = true,
            aheadMs = 59_000, downloadedBytes = 2_210_000, cachedBytes = 2_210_000, client = "ANDROID_VR", itag = 251, resolveMs = 1_840,
            askMs = 1_560, checkMs = 410, network = NetworkState.UNMETERED,
        ))
        assertEquals("Streaming", c.hero)
        assertEquals("Opus 160 kbps · 59 s ahead", c.subline)
        assertEquals(listOf("Speed", "Ahead", "Bitrate", "Size"), c.tiles.map { it.label })
        assertEquals("1.2 MB/s", c.tiles[0].value)
        assertTrue(c.graph)
        assertEquals(
            listOf("Source", "Format", "Sample rate", "Kept on this phone", "Data used for this song", "Finding the stream", "Stream", "Network"),
            c.labels(),
        )
        assertEquals("YouTube Music · ANDROID_VR", c.rows[0].value)
        assertEquals("Wi-Fi", c.rows.last().value)
    }

    @Test
    fun theGraphOnlyShowsWhileBytesMoveOrMovedForTheSong() {
        assertFalse(of(opus.copy(phase = StreamPhase.FROM_CACHE, cachedBytes = 3_300_000, aheadMs = 40_000)).graph)
        assertTrue(of(opus.copy(phase = StreamPhase.FROM_CACHE, cachedBytes = 1_000_000, downloadedBytes = 400_000)).graph)
        assertTrue(of(StreamStatus(mediaId = "a", phase = StreamPhase.BUFFERING, throughputBps = 300_000)).graph)
        assertFalse(of(opus.copy(phase = StreamPhase.LOCAL)).graph)
        assertFalse(of(opus.copy(phase = StreamPhase.SAVED, downloadedBytes = 3_300_000, justSaved = true)).graph)
    }

    @Test
    fun aFileOnThePhoneHasNoStreamingDetails() {
        val c = of(opus.copy(phase = StreamPhase.LOCAL, kbps = 0, sizeBytes = 0, itag = 251, downloadedBytes = 10))
        assertEquals("On this phone", c.hero)
        assertTrue(c.tiles.isEmpty())
        assertEquals(listOf("Source", "Format", "Sample rate"), c.labels())
        assertEquals("File on this phone", c.rows[0].value)
    }

    @Test
    fun findingTheStreamShowsItsStepAndLeavesTheRestOut() {
        val c = of(StreamStatus(mediaId = "a", phase = StreamPhase.FINDING, findingMs = 1_200, network = NetworkState.METERED))
        assertEquals("Finding the stream", c.hero)
        assertTrue(c.subline!!.startsWith("Finding the stream"))
        assertTrue(c.tiles.isEmpty())
        assertFalse(c.graph)
        assertEquals(listOf("Source", "Finding the stream", "Network"), c.labels())
        assertEquals("Mobile data", c.rows.last().value)
    }

    @Test
    fun nothingKnownShowsNoRows() {
        val c = of(StreamStatus.NONE)
        assertTrue(c.rows.isEmpty())
        assertTrue(c.tiles.isEmpty())
        assertNull(c.subline)
    }

    @Test
    fun aTilesFigureIsLargeAndItsUnitSmaller() {
        val f = StreamDetailsSheet.figure("1.2 MB/s") as Spanned
        val spans = f.getSpans(0, f.length, RelativeSizeSpan::class.java)
        assertEquals(1, spans.size)
        assertEquals(3, f.getSpanStart(spans[0]))
        assertEquals("All", StreamDetailsSheet.figure("All").toString())
        val about = StreamDetailsSheet.figure("~140 kbps") as Spanned
        assertEquals(2, about.getSpans(0, about.length, RelativeSizeSpan::class.java).size)
    }

    @Test
    fun aDownloadedSongSaysSoWithNoSongCacheRowAndNoGraph() {
        val c = of(opus.copy(phase = StreamPhase.DOWNLOADED, loadedToEnd = true, sizeBytes = 4_000_000))
        assertEquals("Downloaded", c.hero)
        assertFalse(c.graph)
        assertEquals("Downloaded file", c.rows.first { it.label == "Source" }.value)
        assertTrue(c.rows.none { it.label == "Kept on this phone" || it.label == "Network" })
    }
}
