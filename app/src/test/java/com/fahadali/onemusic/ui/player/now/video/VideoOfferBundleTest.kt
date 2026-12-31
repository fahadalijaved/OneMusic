package com.fahadali.onemusic.ui.player.now.video

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.playback.stream.status.StreamStatus
import com.fahadali.onemusic.engine.playback.video.VideoMode
import com.fahadali.onemusic.engine.playback.video.VideoOffer
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The Song / Video switch's state and the picture's size cross the session as bundles, whole. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class VideoOfferBundleTest {

    @Test
    fun anOfferSurvivesTheTrip() {
        val offer = VideoOffer(mediaId = "abcdefghijk", available = true, mode = VideoMode.VIDEO, drawn = true, width = 1280, height = 720)
        assertEquals(offer, VideoOffer.fromBundle(offer.toBundle()))
        assertEquals(16f / 9f, offer.aspect, 0.001f)
        assertEquals(VideoOffer.NONE, VideoOffer.fromBundle(Bundle()))
    }

    @Test
    fun theStatusCarriesThePicture() {
        val status = StreamStatus(videoWidth = 1920, videoHeight = 1080, videoCodecMime = "video/x-vnd.on2.vp9")
        val back = StreamStatus.fromBundle(status.toBundle())
        assertEquals(1080, back.videoHeight)
        assertEquals("video/x-vnd.on2.vp9", back.videoCodecMime)
    }
}
