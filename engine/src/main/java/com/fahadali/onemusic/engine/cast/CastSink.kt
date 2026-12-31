package com.fahadali.onemusic.engine.cast

import androidx.annotation.OptIn
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer

/**
 * In front of the phone's own [speaker]. While songs sound on a TV this swallows them, at the pace of the TV's clock ([CastClock]): to the
 * player nothing is different, it plays, comes to the end and goes on to the next song. So the queue, listening history, the sleep timer and
 * the widgets need to know nothing of TVs.
 *
 * Which of the two it is, is settled each time the player starts its sound anew: a seek to where it is switches over.
 */
@OptIn(UnstableApi::class)
class CastSink(private val speaker: AudioSink, private val clock: CastClock) : ForwardingAudioSink(speaker) {

    private var silent = false
    private var playing = false
    private var zeroUs = 0L
    private var newSong = false
    private var owed: AudioSink.AudioSinkConfig? = null

    private fun settle() {
        val before = silent
        silent = clock.active
        newSong = false
        if (silent) {
            clock.restart()
            clock.setPlaying(playing)
            if (!before) speaker.pause()
        } else if (before && playing) {
            speaker.play()
        }
    }

    /** The speaker is told of a song's format when it is to play it, not before: it may take a DAC for itself. */
    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
        if (silent) {
            owed = audioSinkConfig
        } else {
            owed = null
            super.configure(audioSinkConfig)
        }
    }

    override fun flush() {
        super.flush()
        settle()
    }

    override fun reset() {
        super.reset()
        playing = false
        settle()
    }

    override fun play() {
        playing = true
        if (silent) clock.setPlaying(true) else super.play()
    }

    override fun pause() {
        playing = false
        if (silent) clock.setPlaying(false) else super.pause()
    }

    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
        zeroUs = outputStreamOffsetUs
        super.setOutputStreamOffsetUs(outputStreamOffsetUs)
    }

    override fun handleDiscontinuity() {
        if (silent) newSong = true else super.handleDiscontinuity()
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        if (!silent) {
            owed?.let {
                owed = null
                try {
                    speaker.configure(it)
                } catch (error: AudioSink.ConfigurationException) {
                    throw IllegalStateException(error)
                }
            }
            return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }
        val starts = newSong
        newSong = false
        if (!clock.take(presentationTimeUs, zeroUs, starts)) return false
        buffer.position(buffer.limit())
        return true
    }

    override fun playToEndOfStream() = if (silent) clock.noMore() else super.playToEndOfStream()
    override fun isEnded(): Boolean = if (silent) clock.ended() else super.isEnded()
    override fun hasPendingData(): Boolean = if (silent) clock.pending() else super.hasPendingData()

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        if (!silent) return super.getCurrentPositionUs(sourceEnded)
        val at = clock.positionUs()
        return if (at == CastClock.UNSET) AudioSink.CURRENT_POSITION_NOT_SET else at
    }

    /** The TV plays at the song's own speed. */
    override fun getPlaybackParameters(): PlaybackParameters = if (silent) PlaybackParameters.DEFAULT else super.getPlaybackParameters()
    override fun getSkipSilenceEnabled(): Boolean = !silent && super.getSkipSilenceEnabled()
}
