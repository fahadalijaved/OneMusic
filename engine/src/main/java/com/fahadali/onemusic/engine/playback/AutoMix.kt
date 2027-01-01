package com.fahadali.onemusic.engine.playback

import kotlin.math.roundToLong

/** All times are listening time, and levels are RMS dBFS before the players' volume controls. */
internal object AutoMix {
    private const val MIN_SONG_MS = 15_000L
    private const val FALLBACK_MS = 3_000L

    /** Start listening early enough for the longest possible blend. Leave short clips alone. */
    fun windowMs(currentMs: Long, nextMs: Long? = null): Long {
        val shorter = minOf(currentMs, nextMs ?: currentMs)
        return if (shorter < MIN_SONG_MS) 0L else minOf(8_000L, shorter / 10)
    }

    /** Revisited as the song winds down. A quiet intro can enter sooner, a loud one gets out of the way of a loud ending. */
    fun overlapMs(windowMs: Long, endingDb: Double?, introDb: Double?): Long {
        if (endingDb == null) return minOf(windowMs, FALLBACK_MS)
        val ending = quietness(endingDb)
        val intro = introDb?.let(::quietness) ?: 0.0
        return minOf(windowMs, (1_800 + 4_700 * ending + 1_500 * intro).roundToLong())
    }

    /** An outro already fading to silence needs the next song to come up faster. */
    fun fadeMs(overlapMs: Long, endingDb: Double?): Long =
        if (endingDb == null) overlapMs else minOf(overlapMs, (1_200 + 6_800 * (1 - quietness(endingDb))).roundToLong())

    private fun quietness(db: Double): Double = ((-14.0 - db) / 24.0).coerceIn(0.0, 1.0)
}
