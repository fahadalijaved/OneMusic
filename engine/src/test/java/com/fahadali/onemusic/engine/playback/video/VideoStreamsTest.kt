package com.fahadali.onemusic.engine.playback.video

import com.fahadali.onemusic.engine.youtube.stream.InnerTubeXResolver.VideoStream
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** How a music video's picture is looked for: who is asked, when the next one is, and what is asked only once. */
@OptIn(ExperimentalCoroutinesApi::class)
class VideoStreamsTest {

    private val asked = mutableListOf<Pair<PictureRoute, Long>>()

    private fun stream(from: String) = VideoStream(
        videoId = ID, url = "https://rr1---sn-test.googlevideo.com/$from", width = 1280, height = 720, mimeType = "video/webm",
        headers = emptyMap(), heights = listOf(1080, 720), profileId = from,
    )

    private fun TestScope.streams(answer: suspend (PictureRoute) -> VideoStream?) = VideoStreams(
        extract = { _, _, route ->
            asked += route to currentTime
            answer(route)
        },
        clock = { currentTime },
        scope = backgroundScope,
    )

    @Test
    fun theSoundsClientIsAskedFirstAndNobodyElseWhenItAnswers() = runTest {
        val streams = streams { delay(400); stream("sound") }
        assertEquals("https://rr1---sn-test.googlevideo.com/sound", streams.find(ID, 720)?.url)
        assertEquals(400L, currentTime)
        assertEquals(listOf(PictureRoute.SOUNDS_CLIENT to 0L), asked)
        // Remembered.
        streams.find(ID, 720)
        assertEquals(1, asked.size)
    }

    @Test
    fun aSilentOneGetsTheNextBesideIt() = runTest {
        val streams = streams { route ->
            when (route) {
                PictureRoute.SOUNDS_CLIENT -> awaitCancellation()
                PictureRoute.ANY -> { delay(16_000); stream("any") }
                PictureRoute.AS_RESTRICTED -> { delay(1_000); stream("restricted") }
            }
        }
        assertTrue(streams.find(ID, 720)!!.url.endsWith("restricted"))
        assertEquals(listOf(PictureRoute.SOUNDS_CLIENT to 0L, PictureRoute.ANY to 2_500L, PictureRoute.AS_RESTRICTED to 5_000L), asked)
        assertEquals(6_000L, currentTime)
    }

    @Test
    fun oneThatFailsOrHasNoneGivesWayAtOnce() = runTest {
        val streams = streams { route ->
            when (route) {
                PictureRoute.SOUNDS_CLIENT -> throw IOException("refused")
                PictureRoute.ANY -> null
                PictureRoute.AS_RESTRICTED -> stream("restricted")
            }
        }
        assertTrue(streams.find(ID, 720)!!.url.endsWith("restricted"))
        assertEquals(0L, currentTime)
    }

    /** A time limit inside a look-up must not count as the look-up having been called off. */
    @Test
    fun oneThatRunsIntoItsOwnTimeLimitGivesWayToo() = runTest {
        val streams = streams { route ->
            if (route == PictureRoute.SOUNDS_CLIENT) withTimeout(1_000) { awaitCancellation() } else stream("any")
        }
        assertTrue(streams.find(ID, 720)!!.url.endsWith("any"))
        assertEquals(1_000L, currentTime)
    }

    @Test
    fun noneAnywhereIsSaidOnceAllHaveAnswered() = runTest {
        val streams = streams { null }
        assertNull(streams.find(ID, 720))
        assertEquals(3, asked.size)
        // Not remembered: the next tap asks again.
        streams.find(ID, 720)
        assertEquals(6, asked.size)
    }

    @Test
    fun whoeverNeverAnswersIsGivenUpOn() = runTest {
        val streams = streams { awaitCancellation() }
        assertNull(streams.find(ID, 720))
        assertEquals(VideoStreams.RESOLVE_TIMEOUT_MS, currentTime)
    }

    /** Song and Video tapped in turn: the look-up goes on, and the second tap waits for the same one. */
    @Test
    fun aLookUpLeftAloneGoesOnForTheNextWhoAsks() = runTest {
        val streams = streams { delay(2_000); stream("sound") }
        val first = launch { streams.find(ID, 720) }
        delay(1_500)
        first.cancel()
        val second = async { streams.find(ID, 720) }
        assertTrue(second.await()!!.url.endsWith("sound"))
        assertEquals(2_000L, currentTime)
        assertEquals(1, asked.size)
    }

    private companion object {
        const val ID = "omvFixture1"
    }
}
