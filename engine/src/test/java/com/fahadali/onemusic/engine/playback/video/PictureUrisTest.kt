package com.fahadali.onemusic.engine.playback.video

import com.fahadali.onemusic.engine.playback.stream.YouTubeUris
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A row's picture rides on its track address without changing what the song cache and the audio see. */
class PictureUrisTest {

    private val track = YouTubeUris.watchString("omvFixture1")

    @Test
    fun theFlagRoundTrips() {
        val flagged = PictureUris.withPicture(track, 720)
        assertEquals(720, PictureUris.pictureHeightOf(flagged))
        assertEquals(track, PictureUris.without(flagged))
        // Asked again at another height, the flag is replaced, not added.
        assertEquals(480, PictureUris.pictureHeightOf(PictureUris.withPicture(flagged, 480)))
        assertNull(PictureUris.pictureHeightOf(track))
        assertNull(PictureUris.pictureHeightOf("file:///music/a.flac?picture=720"))
    }

    @Test
    fun theSongCacheStillSeesTheTrack() {
        assertEquals("omvFixture1", YouTubeUris.videoIdOf(PictureUris.withPicture(track, 720)))
    }

    @Test
    fun thePictureAddressIsNotATrackAddress() {
        // So the song cache, which keys track addresses, never takes a picture's bytes in.
        assertNull(YouTubeUris.videoIdOf(PictureUris.picture("omvFixture1", 720)))
    }
}
