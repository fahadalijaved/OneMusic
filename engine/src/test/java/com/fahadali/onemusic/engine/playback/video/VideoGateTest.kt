package com.fahadali.onemusic.engine.playback.video

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The background / foreground fallback: the picture loads only while Now Playing gives it a surface, the music carries on as audio
 * without one, and a surface that comes straight back (a fold, a turn) costs nothing.
 */
class VideoGateTest {

    private val gate = VideoGate(graceMs = 1_500)

    @Test
    fun videoOnScreen_loadsThePicture() {
        gate.onSurface(true, 0)
        val before = gate.decide(VideoMode.VIDEO, available = true, merged = false, nowMs = 0)
        assertTrue(before.needsPicture, "the row is asked to carry its picture")
        assertFalse(before.videoOn)
        val after = gate.decide(VideoMode.VIDEO, available = true, merged = true, nowMs = 10)
        assertTrue(after.videoOn)
        assertFalse(after.needsPicture)
    }

    @Test
    fun goingToTheBackgroundFallsBackToAudioAfterTheGrace() {
        gate.onSurface(true, 0)
        gate.onSurface(false, 1_000)
        val soon = gate.decide(VideoMode.VIDEO, available = true, merged = true, nowMs = 1_200)
        assertTrue(soon.videoOn, "a fold or a turn gets its surface back without a reload")
        assertEquals(1_300L, soon.recheckInMs)
        val later = gate.decide(VideoMode.VIDEO, available = true, merged = true, nowMs = 2_500)
        assertFalse(later.videoOn, "locked or in the background: audio only")
        assertFalse(later.needsPicture, "and nothing is swapped while nobody looks")
        assertNull(later.recheckInMs)
    }

    @Test
    fun comingBackRestoresTheVideo() {
        gate.onSurface(true, 0)
        gate.onSurface(false, 100)
        assertFalse(gate.decide(VideoMode.VIDEO, true, merged = true, nowMs = 5_000).videoOn)
        gate.onSurface(true, 60_000)
        val back = gate.decide(VideoMode.VIDEO, true, merged = true, nowMs = 60_000)
        assertTrue(back.videoOn)
        assertFalse(back.needsPicture, "the same row: the picture picks up at the playhead")
    }

    @Test
    fun aTrackThatStartsInTheBackgroundGetsItsPictureOnlyWhenSeen() {
        val background = gate.decide(VideoMode.VIDEO, available = true, merged = false, nowMs = 0)
        assertFalse(background.needsPicture)
        assertFalse(background.videoOn)
        gate.onSurface(true, 10_000)
        assertTrue(gate.decide(VideoMode.VIDEO, available = true, merged = false, nowMs = 10_000).needsPicture)
    }

    @Test
    fun songTurnsThePictureOffAtOnce() {
        gate.onSurface(true, 0)
        val song = gate.decide(VideoMode.SONG, available = true, merged = true, nowMs = 0)
        assertFalse(song.videoOn)
        assertFalse(song.needsPicture)
        assertNull(song.recheckInMs)
    }

    @Test
    fun noPictureMeansNothingToLoad() {
        gate.onSurface(true, 0)
        val none = gate.decide(VideoMode.VIDEO, available = false, merged = false, nowMs = 0)
        assertFalse(none.videoOn)
        assertFalse(none.needsPicture)
    }
}
