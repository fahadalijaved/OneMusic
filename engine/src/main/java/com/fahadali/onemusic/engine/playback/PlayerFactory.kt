package com.fahadali.onemusic.engine.playback

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ShuffleOrder
import androidx.media3.exoplayer.text.TextOutput
import com.fahadali.onemusic.engine.cast.CastClock
import com.fahadali.onemusic.engine.cast.CastSink
import com.fahadali.onemusic.engine.direct.DirectOutput
import com.fahadali.onemusic.engine.playback.queue.BACK_RESTARTS_AFTER_MS
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.sound.DeckSound
import com.fahadali.onemusic.engine.sound.SongAwareSink
import com.fahadali.onemusic.engine.sound.SoundProcessor
import kotlin.math.pow

/**
 * Builds the service's ExoPlayer decks and puts the stored playback settings on them.
 *
 * The second deck, for a [Crossfade], is built the same way with [build]'s `ownsSession = false`, so only the deck the session is on
 * ever holds audio focus or reacts to headphones being unplugged (see [SwappablePlayer.setSessionOwner]).
 */
@OptIn(UnstableApi::class)
object PlayerFactory {

    /** Music, for every deck: the system treats it as media (volume stream, ducking, focus) and effects as music. */
    val AUDIO_ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .build()

    /**
     * The shortest silence "Skip silence" removes: a second. Media3's own threshold is a tenth of that, which eats the rests and
     * breaths inside a song; a second only takes the dead air at the start and end of a track.
     */
    const val MIN_SILENCE_US = 1_000_000L

    /** Past any song, so the byte ceiling is what stops loading. */
    const val FAR_BUFFER_MS = 15 * 60 * 1000

    /** About six minutes at 160 kbps: a whole track, for all but the longest. */
    const val FAR_BUFFER_BYTES = 8 * 1024 * 1024

    /** A short nudge backwards and no more: it shares the byte ceiling with the read-ahead it would otherwise starve. */
    const val BACK_BUFFER_MS = 30 * 1000

    /** Enough to cover the decoder's own latency, not seconds of dead air. */
    const val START_PLAYBACK_MS = 500

    /** More room after a stall than at the start, so a weak connection does not stutter from one stall into the next. */
    const val RESUME_PLAYBACK_MS = 2_000

    /**
     * How much finished sound waits at the phone's output, twice Media3's least (250 to 750 ms): a small phone that is busy drawing the
     * app's first screen is late in filling it, most of all with a Bluetooth headset. Longer, and the equalizer would answer late.
     */
    private const val MIN_SOUND_READY_US = 500_000
    private const val MAX_SOUND_READY_US = 1_000_000

    /**
     * How far a deck reads ahead: a streamed song is loaded whole while the connection is good (googlevideo serves ranged reads at
     * line rate), so a tunnel or a lift does not stop it, bounded by bytes rather than time. A file on the phone fills the same
     * buffer from disk, as it always did.
     */
    fun streamingLoadControl(): LoadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            DefaultLoadControl.DEFAULT_MIN_BUFFER_MS,
            /* maxBufferMs = */ FAR_BUFFER_MS,
            /* bufferForPlaybackMs = */ START_PLAYBACK_MS,
            /* bufferForPlaybackAfterRebufferMs = */ RESUME_PLAYBACK_MS,
        )
        .setTargetBufferBytes(FAR_BUFFER_BYTES)
        .setBackBuffer(/* backBufferDurationMs = */ BACK_BUFFER_MS, /* retainBackBufferFromKeyframe = */ true)
        .build()

    /**
     * A deck. [ownsSession]: whether it takes audio focus and pauses when headphones are unplugged (only the deck the session is
     * on). [mediaSourceFactory]: the service passes the streaming chain (files and YouTube tracks); the default reads files only.
     * [sound]: the listener's sound, put on the deck.
     */
    fun build(
        context: Context,
        ownsSession: Boolean,
        mediaSourceFactory: MediaSource.Factory = DefaultMediaSourceFactory(context),
        looper: Looper? = null,
        loadControl: LoadControl = streamingLoadControl(),
        sound: DeckSound? = null,
        /** The time of songs that sound on a TV instead ([CastSink]); none, they always sound here. */
        tv: CastClock? = null,
    ): ExoPlayer {
        val processor = sound?.processor()
        return newPlayer(context, ownsSession, mediaSourceFactory, looper, loadControl, processor, tv).also { player ->
            if (processor != null) sound.follow(player, processor)
        }
    }

    private fun newPlayer(
        context: Context,
        ownsSession: Boolean,
        mediaSourceFactory: MediaSource.Factory,
        looper: Looper?,
        loadControl: LoadControl,
        sound: SoundProcessor?,
        tv: CastClock?,
    ): ExoPlayer = ExoPlayer.Builder(context)
        .setRenderersFactory(MusicRenderers(context, sound, tv))
        .setMediaSourceFactory(mediaSourceFactory)
        .setLoadControl(loadControl)
        .setAudioAttributes(AUDIO_ATTRIBUTES, /* handleAudioFocus = */ ownsSession)
        .setHandleAudioBecomingNoisy(ownsSession)
        // Keeps the CPU and the Wi-Fi awake while the deck plays with the screen off: without the Wi-Fi lock a stream stalls some
        // minutes into a locked screen. (Files on the phone only ever needed the CPU; holding the Wi-Fi lock costs them nothing,
        // since Android takes it only while the deck plays.)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        // Back restarts the track once it has played this long; only a press before that goes to the previous one.
        .setMaxSeekToPreviousPositionMs(BACK_RESTARTS_AFTER_MS)
        .apply { if (looper != null) setLooper(looper) }
        .build()

    /**
     * Puts the stored settings on [player]: skip silence, speed and repeat. Shuffle is the app's own (an edit to the queue, see
     * [com.fahadali.onemusic.engine.playback.queue.QueueShuffle]), so ExoPlayer's stays off and its order is the queue's own.
     */
    fun applySettings(player: ExoPlayer, settings: SettingsStore) {
        player.skipSilenceEnabled = settings[Keys.SKIP_SILENCE]
        player.playbackParameters = playbackParameters(settings[Keys.PLAY_SPEED], settings[Keys.PITCH])
        player.shuffleModeEnabled = false
        player.setShuffleOrder(ShuffleOrder.UnshuffledShuffleOrder(player.mediaItemCount))
        player.repeatMode = settings[Keys.REPEAT_MODE]
    }

    /** [speed] with the pitch [semitones] away from the recording's, whatever the speed. */
    fun playbackParameters(speed: Float, semitones: Int) = PlaybackParameters(speed, if (semitones == 0) 1f else 2f.pow(semitones / 12f))

    /**
     * Media3's own chain with [sound] behind the silence skipping: that goes by a fixed level, so a song made quieter first (the same
     * loudness from song to song, room for the equalizer) would lose its soft passages as silence.
     */
    private class Chain(
        private val sound: SoundProcessor?,
        private val silence: SilenceSkippingAudioProcessor,
        private val speed: SonicAudioProcessor,
        media3: DefaultAudioSink.DefaultAudioProcessorChain = DefaultAudioSink.DefaultAudioProcessorChain(emptyArray(), silence, speed),
    ) : DefaultAudioSink.AudioProcessorChain by media3 {
        override fun getAudioProcessors(): Array<AudioProcessor> = listOfNotNull(silence, sound, EndsOnce(speed)).toTypedArray()
    }

    /**
     * Audio renderers, and Media3's video renderers for a music video's picture (they take part only while a track has a video track,
     * so a song costs nothing extra); no subtitles, camera motion or images. The audio sink's silence skipping keeps rests inside a
     * song ([MIN_SILENCE_US]); [sound] comes after it ([Chain]). The rest is Media3's default, so speed and skip silence still work through the player.
     *
     * Behind the phone's own decoders stands one of ours (engine/native/ffmpeg) for what few phones play: Apple Lossless, Dolby (AC-3,
     * E-AC-3, TrueHD) and DTS. The player takes the first that can, so it is used only where the phone cannot.
     */
    internal class MusicRenderers(context: Context, private val sound: SoundProcessor? = null, private val tv: CastClock? = null) : DefaultRenderersFactory(context) {

        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
            DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioTrackBufferSizeProvider(
                    DefaultAudioTrackBufferSizeProvider.Builder()
                        .setMinPcmBufferDurationUs(MIN_SOUND_READY_US)
                        .setMaxPcmBufferDurationUs(MAX_SOUND_READY_US)
                        .build(),
                )
                .setAudioProcessorChain(
                    Chain(
                        sound,
                        SilenceSkippingAudioProcessor(
                            MIN_SILENCE_US,
                            SilenceSkippingAudioProcessor.DEFAULT_SILENCE_RETENTION_RATIO,
                            SilenceSkippingAudioProcessor.DEFAULT_MAX_SILENCE_TO_KEEP_DURATION_US,
                            SilenceSkippingAudioProcessor.DEFAULT_MIN_VOLUME_TO_KEEP_PERCENTAGE,
                            SilenceSkippingAudioProcessor.DEFAULT_SILENCE_THRESHOLD_LEVEL,
                        ),
                        SonicAudioProcessor(),
                    ),
                )
                .build()
                .let { sink -> if (sound != null) SongAwareSink(sink, sound) else sink }
                .let { sink -> DirectOutput.beside(context, sink) }
                .let { sink -> if (tv != null) CastSink(sink, tv) else sink }

        override fun buildAudioRenderers(
            context: Context,
            extensionRendererMode: Int,
            mediaCodecSelector: MediaCodecSelector,
            enableDecoderFallback: Boolean,
            audioSink: AudioSink,
            eventHandler: Handler,
            eventListener: AudioRendererEventListener,
            out: ArrayList<Renderer>,
        ) {
            super.buildAudioRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback, audioSink, eventHandler, eventListener, out)
            out += FfmpegAudioRenderer(eventHandler, eventListener, audioSink)
        }

        override fun buildTextRenderers(
            context: Context,
            output: TextOutput,
            outputLooper: Looper,
            extensionRendererMode: Int,
            out: ArrayList<Renderer>,
        ) = Unit

        override fun buildCameraMotionRenderers(context: Context, extensionRendererMode: Int, out: ArrayList<Renderer>) = Unit

        override fun buildImageRenderers(context: Context, out: ArrayList<Renderer>) = Unit
    }
}

/**
 * Media3's speed and pitch, told only once that the sound ends. The chain tells it again each time it asks for what is left, and every
 * telling can round up to one more sample: with the key 3 lower at 48 kHz (2 lower at 44.1 kHz) there was always one left, and the
 * player went round for ever, silent until the app was started again. That end comes with every change of key or speed.
 */
@OptIn(UnstableApi::class)
internal class EndsOnce(private val speed: SonicAudioProcessor) : AudioProcessor by speed {
    private var ended = false

    override fun queueEndOfStream() {
        if (ended) return
        ended = true
        speed.queueEndOfStream()
    }

    override fun flush(streamMetadata: AudioProcessor.StreamMetadata) {
        ended = false
        speed.flush(streamMetadata)
    }

    @Deprecated("Media3 calls the other one")
    override fun flush() = flush(AudioProcessor.StreamMetadata.DEFAULT)

    override fun reset() {
        ended = false
        speed.reset()
    }

    // Not handed on by itself: the interface has an answer of its own.
    override fun getDurationAfterProcessorApplied(durationUs: Long): Long = speed.getDurationAfterProcessorApplied(durationUs)
}

/**
 * Stores repeat whenever the deck's repeat changes, whoever changed it (the app, the notification, a headset, a car), so the next
 * start comes back to it ([PlayerFactory.applySettings] puts it back).
 */
class RepeatPersistence(
    private val settings: SettingsStore,
    /** False while the player's repeat is not the listener's choice (a party plays every song once). */
    private val listens: () -> Boolean = { true },
) : Player.Listener {
    override fun onRepeatModeChanged(repeatMode: Int) {
        if (listens()) settings[Keys.REPEAT_MODE] = repeatMode
    }
}
