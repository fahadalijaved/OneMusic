package com.fahadali.onemusic.ui.player.lyrics

import android.os.SystemClock
import com.fahadali.onemusic.engine.playback.client.PositionReading

/**
 * The lyric clock's time base. Choreographer's frame time is on System.nanoTime (CLOCK_MONOTONIC, which stops in deep sleep) and a
 * [PositionReading] is stamped on SystemClock.elapsedRealtime: a frame's time is moved onto the readings' clock once per frame, with no
 * allocation. Tests hand the view their own.
 */
fun interface LyricsTime {
    /** The frame at [frameTimeNanos] (Choreographer's time) as elapsedRealtime milliseconds. */
    fun elapsedMs(frameTimeNanos: Long): Double

    /** Now, as elapsedRealtime milliseconds (for readings taken between frames). */
    fun nowMs(): Double = SystemClock.elapsedRealtimeNanos() / 1e6

    companion object {
        /** The device's clocks. */
        val SYSTEM = LyricsTime { frameTimeNanos -> (frameTimeNanos + (SystemClock.elapsedRealtimeNanos() - System.nanoTime())) / 1e6 }
    }
}
