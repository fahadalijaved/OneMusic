package com.fahadali.onemusic.engine.playback.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeUrisTest {

    @Test
    fun aVideoIdIsElevenUrlSafeCharacters() {
        assertTrue(YouTubeUris.isVideoId("dQw4w9WgXcQ"))
        assertTrue(YouTubeUris.isVideoId("a-b_c-d_e-f"))
        assertFalse(YouTubeUris.isVideoId("dQw4w9WgXc"))
        assertFalse(YouTubeUris.isVideoId("dQw4w9WgXcQQ"))
        assertFalse(YouTubeUris.isVideoId("dQw4w9WgX.Q"))
        assertFalse("a MediaStore row is not one", YouTubeUris.isVideoId("1234"))
        assertFalse(YouTubeUris.isVideoId("content://media/external/audio/media/12"))
    }

    @Test
    fun theAddressRoundTrips() {
        val address = YouTubeUris.watchString("dQw4w9WgXcQ")
        assertEquals("onemusic-src://watch?v=dQw4w9WgXcQ", address)
        assertEquals("dQw4w9WgXcQ", YouTubeUris.videoIdOf(address))
    }

    @Test
    fun otherAddressesHaveNoVideoId() {
        assertNull(YouTubeUris.videoIdOf("content://media/external/audio/media/12"))
        assertNull(YouTubeUris.videoIdOf("file:///sdcard/Music/a.mp3"))
        assertNull(YouTubeUris.videoIdOf("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertNull("another host of the scheme", YouTubeUris.videoIdOf("onemusic-src://album?v=dQw4w9WgXcQ"))
        assertNull("not a video id", YouTubeUris.videoIdOf("onemusic-src://watch?v=short"))
        assertNull(YouTubeUris.videoIdOf(null as String?))
    }

    @Test
    fun theIdIsFoundAmongOtherParameters() {
        assertEquals("dQw4w9WgXcQ", YouTubeUris.videoIdOf("onemusic-src://watch?list=RD1&v=dQw4w9WgXcQ&t=3"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun onlyAVideoIdGetsAnAddress() {
        YouTubeUris.watchString("content://x")
    }
}
