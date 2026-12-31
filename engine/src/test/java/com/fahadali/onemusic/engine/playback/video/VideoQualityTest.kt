package com.fahadali.onemusic.engine.playback.video

import com.fahadali.onemusic.engine.playback.stream.StreamQuality
import com.fahadali.onemusic.engine.runtime.NetworkState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Which picture a music video plays at: 720p on Wi-Fi, less on mobile data, and what the video actually offers. */
class VideoQualityTest {

    @Test
    fun ceilingFollowsTheConnection() {
        assertEquals(720, VideoQuality.maxHeightFor(NetworkState.UNMETERED, StreamQuality.HIGH))
        assertEquals(480, VideoQuality.maxHeightFor(NetworkState.METERED, StreamQuality.HIGH))
        assertEquals(480, VideoQuality.maxHeightFor(NetworkState.METERED, StreamQuality.NORMAL))
        // Mobile quality on Low is a data saver: the picture is saved on too.
        assertEquals(360, VideoQuality.maxHeightFor(NetworkState.METERED, StreamQuality.LOW))
        assertEquals(720, VideoQuality.maxHeightFor(NetworkState.UNMETERED, StreamQuality.LOW))
        // Offline: whichever connection comes back gets nothing over its own.
        assertEquals(480, VideoQuality.maxHeightFor(NetworkState.OFFLINE, StreamQuality.HIGH))
    }

    @Test
    fun picksTheTallestOfferedUnderTheCeiling() {
        // The heights of the saved player response's video formats.
        val offered = listOf(1080, 1080, 720, 720, 480, 480, 360)
        assertEquals(720, VideoQuality.pick(offered, 720))
        assertEquals(480, VideoQuality.pick(offered, 480))
        assertEquals(480, VideoQuality.pick(offered, 600))
        assertEquals(360, VideoQuality.pick(offered, 360))
    }

    @Test
    fun aVideoOnlyOfferedAboveTheCeilingStillPlaysAtItsSmallest() {
        assertEquals(1080, VideoQuality.pick(listOf(1440, 1080), 720))
        // Nothing known yet: ask for the ceiling.
        assertEquals(720, VideoQuality.pick(emptyList(), 720))
        assertEquals(480, VideoQuality.pick(listOf(0, -1), 480))
    }

    @Test
    fun labelIsTheShortSide() {
        assertEquals("720p", VideoQuality.label(1280, 720))
        assertEquals("1080p", VideoQuality.label(1080, 1920))
        assertEquals("480p", VideoQuality.label(0, 480))
        assertNull(VideoQuality.label(0, 0))
    }
}
