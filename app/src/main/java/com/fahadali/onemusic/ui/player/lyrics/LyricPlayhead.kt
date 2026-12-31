package com.fahadali.onemusic.ui.player.lyrics

import com.fahadali.onemusic.engine.playback.client.PositionReading

/**
 * What the lyrics read the playhead through: the player's latest [PositionReading], moved by the lyrics offset, together with when it
 * was taken and whether the player has jumped since (see [LyricClock] for why all three are needed).
 *
 * Kept as plain fields, set when a reading arrives (twice a second while playing) and read by the frame loop on every frame without
 * creating anything.
 */
class LyricPlayhead {
    /** The reading's position minus the offset, never below 0. */
    var positionMs: Long = 0
        private set

    /** When the reading was taken (elapsedRealtime ms), NaN when it carries no stamp. */
    var sampledAtMs: Double = Double.NaN
        private set

    var isPlaying: Boolean = false
        private set

    /** The track's length (0 while unknown), kept so the clock is never drawn past the end. */
    var durationMs: Long = 0
        private set

    private var rawPositionMs = 0L
    private var jumps = 0

    /** The lyrics offset in ms (a positive offset shows each line later). */
    var offsetMs: Int = 0
        private set

    /**
     * Changes whenever the lyrics are meant to jump: the player seeking, or the reader moving the lyrics offset, which shifts every
     * reading at once and, without saying so, would look like a reading gone wrong.
     */
    val discontinuity: Long get() = (jumps.toLong() shl 32) or (offsetMs.toLong() and 0xFFFF_FFFFL)

    fun set(reading: PositionReading) {
        rawPositionMs = reading.positionMs
        sampledAtMs = if (reading.elapsedRealtimeMs > 0L) reading.elapsedRealtimeMs.toDouble() else Double.NaN
        isPlaying = reading.playing
        durationMs = reading.durationMs
        jumps = reading.jumps
        positionMs = adjustedLyricsPosition(rawPositionMs, offsetMs)
    }

    fun setOffset(offsetMs: Int) {
        this.offsetMs = offsetMs
        positionMs = adjustedLyricsPosition(rawPositionMs, offsetMs)
    }

    /** The current values as one reading (tests, and readings taken outside the frame loop). */
    fun reading(): LyricClockReading = LyricClockReading(positionMs, sampledAtMs, discontinuity, isPlaying)
}
