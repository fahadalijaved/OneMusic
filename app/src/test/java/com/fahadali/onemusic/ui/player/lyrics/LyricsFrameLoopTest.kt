package com.fahadali.onemusic.ui.player.lyrics

import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer

/**
 * The lyrics' frame callback runs only while it has to: attached, shown, started and playing. A pause draws one last frame and stops;
 * hiding, stopping or detaching takes the callback back at once. Driven by app time (16 ms steps of the main looper), never by sleeps.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class LyricsFrameLoopTest {

    init {
        // One frame per 16 ms of app time, as on a 60 Hz screen.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    private var frames = 0
    private val loop = LyricsFrameLoop({ frames++ })

    private fun step(n: Int = 1) = repeat(n) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }

    private fun open(playing: Boolean) {
        loop.attached = true
        loop.shown = true
        loop.started = true
        loop.playing = playing
    }

    @Test
    fun nothingIsPostedWhilePaused() {
        open(playing = false)
        assertFalse(loop.posted)
        step(10)
        assertEquals(0, frames)
    }

    @Test
    fun nothingIsPostedWhileHiddenOrStopped() {
        loop.attached = true
        loop.started = true
        loop.playing = true
        assertFalse("not shown", loop.posted)
        loop.shown = true
        loop.started = false
        assertFalse("not started", loop.posted)
        step(10)
        assertEquals(0, frames)
    }

    @Test
    fun framesRunWhilePlayingAndShown() {
        open(playing = true)
        assertTrue(loop.posted)
        step(10)
        assertTrue("frames: $frames", frames >= 5)
        assertTrue(loop.posted)
    }

    @Test
    fun aPauseDrawsOneLastFrameThenStops() {
        open(playing = true)
        step(3)
        loop.playing = false
        assertTrue("the frame already asked for still runs", loop.posted)
        val before = frames
        step(1)
        assertEquals(before + 1, frames)
        assertFalse(loop.posted)
        step(10)
        assertEquals(before + 1, frames)
    }

    @Test
    fun detachingOrHidingTakesTheCallbackBack() {
        open(playing = true)
        step(2)
        loop.attached = false
        assertFalse(loop.posted)
        val before = frames
        step(10)
        assertEquals(before, frames)

        loop.attached = true
        assertTrue(loop.posted)
        loop.shown = false
        assertFalse(loop.posted)
        step(10)
        assertEquals(before, frames)
    }

    @Test
    fun aSettleKeepsFramesComingWhilePaused() {
        open(playing = false)
        loop.settling = true
        assertTrue(loop.posted)
        step(3)
        assertTrue(frames >= 2)
        loop.settling = false
        val before = frames
        step(5)
        assertTrue(frames <= before + 1)
        assertFalse(loop.posted)
    }
}
