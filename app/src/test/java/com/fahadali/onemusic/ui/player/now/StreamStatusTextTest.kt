package com.fahadali.onemusic.ui.player.now

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.playback.stream.ResolveStep
import com.fahadali.onemusic.engine.playback.stream.status.StreamPhase
import com.fahadali.onemusic.engine.playback.stream.status.StreamProblem
import com.fahadali.onemusic.engine.playback.stream.status.StreamStatus
import com.fahadali.onemusic.screens.Screens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The status line's words: each phase, the figures, and what TalkBack hears. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class StreamStatusTextTest {

    private val text = StreamStatusText(ApplicationProvider.getApplicationContext())

    @Test
    fun formatAndStreamingAreIndependentAndProblemsAlwaysShow() {
        val sample = StreamStatus(phase = StreamPhase.STREAMING, codecMime = "audio/opus", kbps = 160, aheadMs = 24000)
        assertEquals("Opus 160 kbps", text.line(sample, streaming = false))
        assertFalse(text.line(sample, format = false)!!.contains("Opus"))
        assertNull(text.line(sample, format = false, streaming = false))
        assertNull(text.line(sample.copy(phase = StreamPhase.LOCAL), format = false))
        assertNull(text.line(sample.copy(phase = StreamPhase.BUFFERING), streaming = false))
        for (phase in listOf(StreamPhase.WAITING_OFFLINE, StreamPhase.RETRYING, StreamPhase.FAILED)) {
            val problem = sample.copy(phase = phase, problem = StreamProblem.OFFLINE)
            assertEquals(text.line(problem), text.line(problem, format = false, streaming = false))
        }
    }

    @Test
    fun speedsAndSizesReadAsPeopleSayThem() {
        assertEquals("640 B/s", text.speed(640))
        assertEquals("840 KB/s", text.speed(840_000))
        assertEquals("1.2 MB/s", text.speed(1_240_000))
        assertEquals("3.6 MB", text.size(3_620_000))
        assertEquals("58 s", text.duration(58_000))
        assertEquals("1.2 s", text.tenths(1_200))
    }

    @Test
    fun findingNamesTheStepAndTheTime() {
        assertEquals("Asking YouTube Music… 1.2 s", text.line(StreamStatus(phase = StreamPhase.FINDING, step = ResolveStep.ASKING, findingMs = 1_200)))
        assertEquals("Finding the stream… 0.4 s", text.line(StreamStatus(phase = StreamPhase.FINDING, findingMs = 400)))
    }

    @Test
    fun bufferingSaysTheSpeedAndWhenItStarts() {
        val st = StreamStatus(phase = StreamPhase.BUFFERING, throughputBps = 840_000, startsInMs = 1_400)
        assertEquals("Buffering · 840 KB/s · starts in ~2 s", text.line(st))
        assertEquals("Buffering · 840 KB/s", text.short(st))
        assertEquals("a short wait is not promised", "Buffering · 840 KB/s", text.line(st.copy(startsInMs = 300)))
        assertEquals("Buffering…", text.line(StreamStatus(phase = StreamPhase.BUFFERING)))
    }

    @Test
    fun enoughLoadedButNotYetPlayingSaysSoHonestly() {
        assertEquals("Starting · 59 s loaded", text.line(StreamStatus(phase = StreamPhase.BUFFERING, startsInMs = 0, aheadMs = 59_000)))
    }

    @Test
    fun aSavedSongIsReadyOffline() {
        // The same words from the moment all of the song is there: they do not change once more when that is no longer news.
        val saved = StreamStatus(phase = StreamPhase.SAVED, codecMime = "audio/opus", kbps = 152)
        assertEquals("Ready offline · Opus 152 kbps", text.line(saved))
        assertEquals(text.line(saved), text.line(saved.copy(justSaved = true)))
        assertEquals(StreamStatusText.keyOf(saved), StreamStatusText.keyOf(saved.copy(justSaved = true)))
        assertEquals("Ready offline", text.line(StreamStatus(phase = StreamPhase.SAVED)))
    }

    @Test
    fun aDownloadedSongSaysDownloaded() {
        assertEquals("Downloaded", text.line(StreamStatus(phase = StreamPhase.DOWNLOADED, loadedToEnd = true)))
        assertEquals("Playing the downloaded song", text.phrase(StreamStatus(phase = StreamPhase.DOWNLOADED)))
        assertEquals(null, text.short(StreamStatus(phase = StreamPhase.DOWNLOADED)))
    }

    @Test
    fun failuresGiveAShortReason() {
        assertEquals("Couldn't play · no connection", text.line(StreamStatus(phase = StreamPhase.FAILED, problem = StreamProblem.OFFLINE)))
        assertEquals("Retrying (2)… · the server was too slow", text.line(StreamStatus(phase = StreamPhase.RETRYING, attempt = 2, problem = StreamProblem.TIMEOUT)))
    }

    @Test
    fun theMiniPlayerOnlySpeaksUpWhileLoading() {
        assertNull(text.short(StreamStatus(phase = StreamPhase.STREAMING, throughputBps = 1_000_000)))
        assertNull(text.short(StreamStatus.NONE))
        assertEquals("Finding the stream…", text.short(StreamStatus(phase = StreamPhase.FINDING)))
    }

    @Test
    fun talkBackHearsThePhaseNotTheFigures() {
        val a = StreamStatus(phase = StreamPhase.BUFFERING, throughputBps = 840_000, aheadMs = 200)
        val b = a.copy(throughputBps = 900_000, aheadMs = 400, startsInMs = 2_000)
        assertEquals(text.phrase(a), text.phrase(b))
        assertEquals(StreamStatusText.keyOf(a), StreamStatusText.keyOf(b))
        assertNotEquals(text.phrase(a), text.phrase(a.copy(phase = StreamPhase.STREAMING)))
        assertNull(text.phrase(StreamStatus.NONE))
    }

    @Test
    fun codecsHaveTheirPlainNames() {
        assertEquals("Opus", StreamStatusText.codecName("audio/opus"))
        assertEquals("AAC", StreamStatusText.codecName("audio/mp4a-latm"))
        assertEquals("WebM", StreamStatusText.containerName("audio/webm"))
    }

    @Test
    fun videoModeShowsThePicturesResolutionInTheFormatPart() {
        val opus = StreamStatus(codecMime = "audio/opus", kbps = 160, aheadMs = 30_000)
        val streaming = text.line(opus.copy(phase = StreamPhase.STREAMING, videoWidth = 1280, videoHeight = 720))!!
        assertTrue(streaming, streaming.contains("720p"))
        assertTrue(streaming, streaming.indexOf("720p") < streaming.indexOf("Opus"))
        // A portrait video is named by its short side, as "720p" means.
        assertEquals("720p", text.picture(StreamStatus(videoWidth = 720, videoHeight = 1280)))
        assertTrue(text.line(opus.copy(phase = StreamPhase.FROM_CACHE, videoWidth = 854, videoHeight = 480))!!.contains("480p"))
        // A song alone says nothing of a picture.
        assertFalse(text.line(opus.copy(phase = StreamPhase.STREAMING))!!.contains("p ·"))
        assertNull(text.picture(opus))
    }
}
