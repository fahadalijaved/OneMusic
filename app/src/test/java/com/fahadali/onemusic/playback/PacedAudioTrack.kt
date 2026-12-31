package com.fahadali.onemusic.playback

import android.media.AudioTrack
import android.os.SystemClock
import java.nio.ByteBuffer
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadows.ShadowAudioTrack

/**
 * The phone's speaker for a test in which the playback service really plays (`@Config(shadows = [PacedAudioTrack::class])`): it takes a
 * fifth of a second ahead and plays at the pace of the test's clock, as a phone does. Robolectric's own has played whatever it is given
 * at once. Where the song was loaded before the first of it was taken (a busy computer), that is all there is in the buffer, and the
 * player then waits for good for sound to come, far behind it and with no room to load more.
 */
@Implements(AudioTrack::class)
class PacedAudioTrack : ShadowAudioTrack() {

    @RealObject private lateinit var track: AudioTrack

    private var written = 0L
    private var played = 0L
    private var since: Long? = null

    @Synchronized private fun played(): Long {
        val from = since ?: return played
        val now = SystemClock.elapsedRealtime()
        val frames = (now - from) * track.sampleRate / 1000
        if (played + frames >= written) {
            played = written
            since = now
        } else {
            // What is left of a frame counts towards the next one.
            played += frames
            since = from + frames * 1000 / track.sampleRate
        }
        return played
    }

    /** How many of [bytes] there is room for. */
    @Synchronized private fun take(bytes: Int): Int {
        val room = (played() + track.sampleRate / 5 - written).coerceAtLeast(0)
        val frames = minOf(room, (bytes / track.format.frameSizeInBytes).toLong())
        written += frames
        return frames.toInt() * track.format.frameSizeInBytes
    }

    @Implementation override fun native_write_native_bytes(data: ByteBuffer, at: Int, bytes: Int, format: Int, blocking: Boolean): Int = take(bytes)
    @Implementation override fun native_write_byte(data: ByteArray, at: Int, bytes: Int, format: Int, blocking: Boolean): Int = take(bytes)
    @Implementation override fun getPlaybackHeadPosition(): Int = played().toInt()

    @Implementation @Synchronized fun native_start() {
        if (since == null) since = SystemClock.elapsedRealtime()
    }

    @Implementation @Synchronized fun native_pause() {
        played()
        since = null
    }

    /** What was handed over still sounds. */
    @Implementation fun native_stop() = Unit

    @Implementation @Synchronized fun native_flush() {
        written = 0
        played = 0
    }
}
