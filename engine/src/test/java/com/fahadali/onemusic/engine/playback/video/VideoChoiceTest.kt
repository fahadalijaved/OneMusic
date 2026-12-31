package com.fahadali.onemusic.engine.playback.video

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The setting decides the default; the switch overrides it for its track (and the track's other half) for the session. */
class VideoChoiceTest {

    private var preferSongs = true
    private val choice = VideoChoice { preferSongs }

    @Test
    fun theSettingDecidesTheDefault() {
        assertEquals(VideoMode.SONG, choice.modeFor("omv", isVideo = true))
        preferSongs = false
        assertEquals(VideoMode.VIDEO, choice.modeFor("omv", isVideo = true))
        // A song stays a song either way.
        assertEquals(VideoMode.SONG, choice.modeFor("atv", isVideo = false))
    }

    @Test
    fun theSwitchOverridesItForItsPair() {
        choice.choose(VideoMode.VIDEO, "atv", "omv")
        assertEquals(VideoMode.VIDEO, choice.modeFor("atv", isVideo = false))
        assertEquals(VideoMode.VIDEO, choice.modeFor("omv", isVideo = true))
        assertTrue(choice.choseVideo("omv"))
        // Other tracks keep the default.
        assertEquals(VideoMode.SONG, choice.modeFor("other", isVideo = true))
        // The setting changing later does not undo a choice made for this track.
        preferSongs = false
        choice.choose(VideoMode.SONG, "omv", null)
        assertEquals(VideoMode.SONG, choice.modeFor("omv", isVideo = true))
        assertFalse(choice.choseVideo("omv"))
        assertEquals(VideoMode.VIDEO, choice.modeFor("other", isVideo = true))
    }

    @Test
    fun aNewSessionForgets() {
        choice.choose(VideoMode.VIDEO, "omv")
        choice.clear()
        assertEquals(VideoMode.SONG, choice.modeFor("omv", isVideo = true))
    }
}
