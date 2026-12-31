package com.fahadali.onemusic.engine.direct

import android.media.AudioDeviceInfo
import androidx.media3.common.AudioAttributes
import androidx.media3.common.AuxEffectInfo
import androidx.media3.common.Format
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import java.nio.ByteBuffer

/** The phone's usual output as the tests of the switch need it: it takes [bytesToConsumePerCall] a call and remembers what it was told. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class NormalSink : AudioSink {
    var bytesToConsumePerCall = Int.MAX_VALUE
    var hasPendingDataReturn = false
    var isEndedReturn = false

    var flushed = false
        private set
    var resetCount = 0
        private set
    var playedToEndOfStream = false
        private set
    var handleBufferCallCount = 0
        private set

    /** Bytes still unread in the buffer it was last handed. */
    var lastHandledRemaining = -1
        private set

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        handleBufferCallCount++
        lastHandledRemaining = buffer.remaining()
        buffer.position(buffer.position() + minOf(buffer.remaining(), bytesToConsumePerCall))
        return !buffer.hasRemaining()
    }

    override fun playToEndOfStream() {
        playedToEndOfStream = true
    }

    override fun flush() {
        flushed = true
    }

    override fun reset() {
        resetCount++
    }

    override fun isEnded() = isEndedReturn
    override fun hasPendingData() = hasPendingDataReturn
    override fun supportsFormat(format: Format) = true
    override fun getFormatSupport(format: Format) = AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
    override fun getCurrentPositionUs(sourceEnded: Boolean) = 0L
    override fun getPlaybackParameters(): PlaybackParameters = PlaybackParameters.DEFAULT
    override fun getSkipSilenceEnabled() = false
    override fun getAudioAttributes(): AudioAttributes? = null
    override fun getAudioTrackBufferSizeUs() = 0L
    override fun setListener(listener: AudioSink.Listener) = Unit
    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) = Unit
    override fun play() = Unit
    override fun pause() = Unit
    override fun handleDiscontinuity() = Unit
    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) = Unit
    override fun setSkipSilenceEnabled(skipSilenceEnabled: Boolean) = Unit
    override fun setAudioAttributes(audioAttributes: AudioAttributes) = Unit
    override fun setAudioSessionId(audioSessionId: Int) = Unit
    override fun setAuxEffectInfo(auxEffectInfo: AuxEffectInfo) = Unit
    override fun setPreferredDevice(audioDeviceInfo: AudioDeviceInfo?) = Unit
    override fun enableTunnelingV21() = Unit
    override fun disableTunneling() = Unit
    override fun setVolume(volume: Float) = Unit
}
