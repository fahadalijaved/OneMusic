package com.fahadali.onemusic.engine.playback.stream.status

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.fahadali.onemusic.engine.playback.PlayerFactory
import com.fahadali.onemusic.engine.playback.stream.ResolveStep
import com.fahadali.onemusic.engine.runtime.NetworkState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The status worked out from what the service reads: each phase, the start estimate, the saved note. */
class StreamStatusModelTest {

    private val model = StreamStatusModel(savedNoteMs = 4_000)

    private fun online(block: StreamInputs.() -> Unit = {}) = StreamInputs().apply {
        mediaId = "dQw4w9WgXcQ"
        online = true
        playWhenReady = true
        playbackState = Player.STATE_BUFFERING
        block()
    }

    @Test
    fun nothingCurrentIsNone() {
        assertEquals(StreamStatus.NONE, model.reduce(StreamInputs(), 0))
    }

    @Test
    fun aFileOnThePhoneGivesItsFormat() {
        val s = model.reduce(StreamInputs().apply {
            mediaId = "42"
            online = false
            playbackState = Player.STATE_READY
            codecMime = "audio/flac"
            sampleRateHz = 44_100
        }, 0)
        assertEquals(StreamPhase.LOCAL, s.phase)
        assertEquals("audio/flac", s.codecMime)
        assertEquals(44_100, s.sampleRateHz)
    }

    @Test
    fun whileTheStreamIsSoughtItIsFinding() {
        val s = model.reduce(online {
            traffic.resolving = true
            traffic.resolvingForMs = 1_200
            traffic.step = ResolveStep.CHECKING
        }, 0)
        assertEquals(StreamPhase.FINDING, s.phase)
        assertEquals(ResolveStep.CHECKING, s.step)
        assertEquals(1_200, s.findingMs)
        assertEquals(-1, s.startsInMs)
    }

    @Test
    fun aReadOpenWithNoBytesYetIsConnecting() {
        val s = model.reduce(online { traffic.transferring = true }, 0)
        assertEquals(StreamPhase.CONNECTING, s.phase)
    }

    @Test
    fun bytesArrivingBeforeTheStartAreBufferingWithAnEstimate() {
        val s = model.reduce(online {
            traffic.firstByteAtMs = 10
            traffic.transferring = true
            traffic.kbps = 160
            throughputBps = 20_000 // 20 kB/s: a poor connection
            aheadMs = 100
        }, 0)
        assertEquals(StreamPhase.BUFFERING, s.phase)
        assertEquals(PlayerFactory.START_PLAYBACK_MS.toLong(), s.startAtMs)
        // 400 ms of 160 kbps is 8 kB; at 20 kB/s, 400 ms.
        assertEquals(400, s.startsInMs)
        assertEquals(0.2f, s.startFraction, 0.001f)
    }

    @Test
    fun afterSoundTheLongerResumeBufferCounts() {
        val s = model.reduce(online {
            traffic.firstByteAtMs = 10
            hasPlayed = true
            aheadMs = 500
        }, 0)
        assertEquals(PlayerFactory.RESUME_PLAYBACK_MS.toLong(), s.startAtMs)
        assertEquals(0.25f, s.startFraction, 0.001f)
    }

    @Test
    fun enoughBufferedStartsInZero() {
        val s = model.reduce(online { traffic.firstByteAtMs = 10; aheadMs = 59_000 }, 0)
        assertEquals(StreamPhase.BUFFERING, s.phase)
        assertEquals(0, s.startsInMs)
    }

    @Test
    fun theEstimateIsBytesOverSpeed() {
        assertEquals(1_000, StreamStatusModel.estimateStartMs(1_000, 160, 20_000))
        assertEquals(-1, StreamStatusModel.estimateStartMs(1_000, 160, 0))
        assertEquals(-1, StreamStatusModel.estimateStartMs(1_000, 0, 1_000))
        // Rounded up: never "0 ms" while bytes are still needed.
        assertEquals(1, StreamStatusModel.estimateStartMs(1, 8, 1_000_000))
    }

    @Test
    fun playingWhileItDownloadsIsStreaming() {
        val s = model.reduce(online {
            playbackState = Player.STATE_READY
            isPlaying = true
            traffic.firstByteAtMs = 10
            traffic.bytes = 2_000_000
            traffic.transferring = true
            throughputBps = 1_800_000
            aheadMs = 58_000
            traffic.sizeBytes = 4_000_000
            cachedBytes = 2_000_000
        }, 0)
        assertEquals(StreamPhase.STREAMING, s.phase)
        assertEquals(1_800_000, s.throughputBps)
        assertEquals(2_000_000, s.downloadedBytes)
        assertEquals(0.5f, s.cachedFraction, 0.001f)
    }

    @Test
    fun aWholeSongInTheCacheIsSaved() {
        val s = model.reduce(online {
            playbackState = Player.STATE_READY
            cacheSizeBytes = 4_000_000
            cachedBytes = 4_000_000
        }, 0)
        assertEquals(StreamPhase.SAVED, s.phase)
        assertFalse(s.justSaved)
    }

    @Test
    fun partOfASongInTheCacheWithNothingDownloadedIsFromCache() {
        val s = model.reduce(online {
            playbackState = Player.STATE_READY
            cacheSizeBytes = 4_000_000
            cachedBytes = 1_000_000
        }, 0)
        assertEquals(StreamPhase.FROM_CACHE, s.phase)
    }

    @Test
    fun aSongThatBecomesWholeWhilePlayingSaysSoBriefly() {
        val streaming = online {
            playbackState = Player.STATE_READY
            traffic.firstByteAtMs = 10
            traffic.sizeBytes = 4_000_000
            cachedBytes = 3_000_000
        }
        assertEquals(StreamPhase.STREAMING, model.reduce(streaming, 0).phase)
        streaming.cachedBytes = 4_000_000
        val saved = model.reduce(streaming, 1_000)
        assertEquals(StreamPhase.SAVED, saved.phase)
        assertTrue(saved.justSaved)
        assertTrue(model.reduce(streaming, 4_999).justSaved)
        assertFalse(model.reduce(streaming, 5_000).justSaved)
    }

    @Test
    fun anotherSongDropsTheNote() {
        val i = online {
            playbackState = Player.STATE_READY
            traffic.firstByteAtMs = 10
            traffic.sizeBytes = 100
            cachedBytes = 50
        }
        model.reduce(i, 0)
        i.cachedBytes = 100
        assertTrue(model.reduce(i, 10).justSaved)
        i.mediaId = "other_song1"
        assertFalse(model.reduce(i, 20).justSaved)
    }

    @Test
    fun stalledOfflineIsWaiting() {
        val s = model.reduce(online { network = NetworkState.OFFLINE; traffic.firstByteAtMs = 10 }, 0)
        assertEquals(StreamPhase.WAITING_OFFLINE, s.phase)
        assertEquals(StreamProblem.OFFLINE, s.problem)
    }

    @Test
    fun aWholeSongPlaysOfflineWithoutWaiting() {
        val s = model.reduce(online {
            network = NetworkState.OFFLINE
            playbackState = Player.STATE_READY
            cacheSizeBytes = 10
            cachedBytes = 10
        }, 0)
        assertEquals(StreamPhase.SAVED, s.phase)
    }

    @Test
    fun theFailureHandlingsRetryIsRetryingWithItsAttempt() {
        val s = model.reduce(online {
            recovery = RecoveryState.RETRYING
            recoveryAttempt = 2
            lastErrorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
        }, 0)
        assertEquals(StreamPhase.RETRYING, s.phase)
        assertEquals(2, s.attempt)
        assertEquals(StreamProblem.TIMEOUT, s.problem)
    }

    @Test
    fun aRetryThatLandedIsNotRetryingAnyMore() {
        val s = model.reduce(online {
            playbackState = Player.STATE_READY
            recovery = RecoveryState.RETRYING
            recoveryAttempt = 1
            traffic.firstByteAtMs = 1
        }, 0)
        assertEquals(StreamPhase.STREAMING, s.phase)
    }

    @Test
    fun mediasOwnRetriesCountToo() {
        val s = model.reduce(online { loadErrors = 3; loadProblem = StreamProblem.REFUSED }, 0)
        assertEquals(StreamPhase.RETRYING, s.phase)
        assertEquals(3, s.attempt)
        assertEquals(StreamProblem.REFUSED, s.problem)
    }

    @Test
    fun anUnplayableSongFails() {
        val s = model.reduce(online {
            playbackState = Player.STATE_IDLE
            errorCode = PlaybackException.ERROR_CODE_IO_UNSPECIFIED
            unplayable = true
        }, 0)
        assertEquals(StreamPhase.FAILED, s.phase)
        assertEquals(StreamProblem.UNPLAYABLE, s.problem)
    }

    @Test
    fun aFailureOfflineWaitsForTheConnection() {
        val s = model.reduce(online {
            playbackState = Player.STATE_IDLE
            errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
            network = NetworkState.OFFLINE
        }, 0)
        assertEquals(StreamPhase.WAITING_OFFLINE, s.phase)
    }

    @Test
    fun theBitrateComesFromThePickElseTheFormatElseTheSize() {
        val picked = model.reduce(online { playbackState = Player.STATE_READY; traffic.kbps = 160; formatKbps = 128 }, 0)
        assertEquals(160, picked.kbps)
        assertFalse(picked.kbpsEstimated)
        val format = model.reduce(online { playbackState = Player.STATE_READY; formatKbps = 128 }, 0)
        assertEquals(128, format.kbps)
        val sized = model.reduce(online { playbackState = Player.STATE_READY; traffic.sizeBytes = 4_000_000; durationMs = 200_000 }, 0)
        assertEquals(160, sized.kbps)
        assertTrue(sized.kbpsEstimated)
    }

    @Test
    fun theContainerNamesTheCodecBeforeTheDecoderDoes() {
        val s = model.reduce(online { traffic.mime = "audio/webm"; traffic.firstByteAtMs = 1 }, 0)
        assertEquals("audio/opus", s.codecMime)
        assertEquals("audio/webm", s.containerMime)
        assertNull(StreamStatusModel.audioMimeOf("video/mp4"))
    }

    @Test
    fun speedIsLeftOutWhenNothingFlowedThisPlay() {
        val s = model.reduce(online { playbackState = Player.STATE_READY; throughputBps = 5_000; cachedBytes = 1 }, 0)
        assertEquals(0, s.throughputBps)
    }

    @Test
    fun loadingPhases() {
        assertTrue(StreamPhase.FINDING.loading)
        assertTrue(StreamPhase.BUFFERING.loading)
        assertTrue(StreamPhase.WAITING_OFFLINE.loading)
        assertFalse(StreamPhase.STREAMING.loading)
        assertFalse(StreamPhase.SAVED.loading)
    }

    @Test
    fun aDownloadedSongPlaysAsDownloadedAndLoadedToTheEnd() {
        val s = model.reduce(online {
            downloaded = true
            downloadSizeBytes = 4_000_000
            playbackState = Player.STATE_READY
            codecMime = "audio/mp4a-latm"
            formatKbps = 128
            // Nothing is fetched, whatever the network says.
            network = NetworkState.OFFLINE
        }, 0)
        assertEquals(StreamPhase.DOWNLOADED, s.phase)
        assertTrue(s.loadedToEnd)
        assertEquals(4_000_000, s.sizeBytes)
        assertEquals(128, s.kbps)
        assertFalse(s.phase.loading)
        assertFalse(s.justSaved)
    }

    @Test
    fun aDownloadedSongThatFailsSaysWhy() {
        val s = model.reduce(online {
            downloaded = true
            playbackState = Player.STATE_IDLE
            errorCode = PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND
        }, 0)
        assertEquals(StreamPhase.FAILED, s.phase)
        assertEquals(StreamProblem.UNPLAYABLE, s.problem)
    }

    @Test
    fun aDownloadedSongNeverShowsTheReadyOfflineNote() {
        model.reduce(online { playbackState = Player.STATE_READY; traffic.firstByteAtMs = 0; traffic.sizeBytes = 100; cachedBytes = 50 }, 0)
        val s = model.reduce(online { downloaded = true; playbackState = Player.STATE_READY }, 1_000)
        assertFalse(s.justSaved)
    }
}
