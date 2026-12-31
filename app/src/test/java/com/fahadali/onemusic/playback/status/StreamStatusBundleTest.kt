package com.fahadali.onemusic.playback.status

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.playback.stream.ResolveStep
import com.fahadali.onemusic.engine.playback.stream.status.StreamPhase
import com.fahadali.onemusic.engine.playback.stream.status.StreamProblem
import com.fahadali.onemusic.engine.playback.stream.status.StreamStatus
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.screens.Screens
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The status crosses the session as a Bundle and comes back the same. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class StreamStatusBundleTest {

    @Test
    fun everyFieldSurvivesTheTrip() {
        val st = StreamStatus(
            phase = StreamPhase.BUFFERING, mediaId = "abc", step = ResolveStep.CHECKING, findingMs = 1_234, throughputBps = 840_000,
            transferring = true, aheadMs = 320, startAtMs = 500, startsInMs = 1_400, loadedToEnd = false, codecMime = "audio/opus",
            containerMime = "audio/webm", kbps = 160, kbpsEstimated = true, sampleRateHz = 48_000, channels = 2, sizeBytes = 3_620_000,
            cachedBytes = 1_000, downloadedBytes = 96_000, client = "ANDROID_VR", via = "vr", itag = 251, resolveMs = 1_840, askMs = 1_560,
            checkMs = 410, extractMs = 7, remembered = true, network = NetworkState.METERED, attempt = 2, problem = StreamProblem.TIMEOUT,
            justSaved = true,
        )
        assertEquals(st, StreamStatus.fromBundle(st.toBundle()))
        assertEquals(StreamStatus.NONE, StreamStatus.fromBundle(StreamStatus.NONE.toBundle()))
    }
}
