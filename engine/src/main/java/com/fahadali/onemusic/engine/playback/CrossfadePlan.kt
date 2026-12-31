package com.fahadali.onemusic.engine.playback

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A crossfade's numbers: how long it is, when it starts, and how loud each song is through it. Times are listening time, in ms. */
internal object CrossfadePlan {

    /** With less than this left of a song there is no time to blend it: the next song simply follows. */
    const val MIN_LEFT_MS = 700L

    /** How long before the fade the next song starts loading on the second player: a stream has to be found and buffered. */
    const val ARM_LEAD_MS = 10_000L

    /**
     * The length of the fade between two songs of [currentMs] and [nextMs] (null: not known yet), with [seconds] chosen in Settings.
     * Never more than a third of either song, so a short one is still heard. 0: no crossfade.
     */
    fun fadeMs(seconds: Int, currentMs: Long, nextMs: Long?): Long {
        if (seconds <= 0 || currentMs <= 0) return 0
        var fade = minOf(seconds * 1000L, currentMs / 3)
        if (nextMs != null && nextMs > 0) fade = minOf(fade, nextMs / 3)
        return if (fade >= MIN_LEFT_MS) fade else 0
    }

    /** How long until a song of [durationMs] at [positionMs] ends when it plays at [speed]. */
    fun leftMs(durationMs: Long, positionMs: Long, speed: Float): Long =
        ((durationMs - positionMs).coerceAtLeast(0) / speed.coerceAtLeast(0.1f)).toLong()

    /** How far the fade is ([0, 1]): by the clock, or by what is left of the leaving song when that ends sooner than thought. */
    fun progress(elapsedMs: Long, fadeMs: Long, tailLeftMs: Long?): Float {
        val byClock = elapsedMs.toFloat() / fadeMs
        val byEnd = if (tailLeftMs == null) 0f else 1f - tailLeftMs.toFloat() / fadeMs
        return maxOf(byClock, byEnd).coerceIn(0f, 1f)
    }

    /**
     * The coming song's volume at [progress], and the leaving one's. Halfway between keeping the sum of the two level (which dips in
     * the middle) and keeping their power level (which adds two loud masters up past full scale, and clips).
     */
    fun coming(progress: Float): Float = sqrt(sin(progress * PI / 2) * progress).toFloat()

    fun leaving(progress: Float): Float = sqrt(cos(progress * PI / 2).coerceAtLeast(0.0) * (1f - progress)).toFloat()
}
