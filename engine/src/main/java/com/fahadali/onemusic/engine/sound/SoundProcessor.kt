package com.fahadali.onemusic.engine.sound

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.tanh

/**
 * The listener's sound ([SoundSettings]) put on a player's audio: the equalizer, bass and treble, a wider stereo image, a quieter
 * voice and the same loudness from song to song. With nothing set it hands the audio on untouched, bit for bit.
 *
 * [settings] and the song's gain may change at any time from the app's thread; the sound follows over a few hundredths of a second, so
 * moving a slider never clicks. Each player has its own.
 */
@OptIn(UnstableApi::class)
class SoundProcessor : BaseAudioProcessor() {

    @Volatile var settings: SoundSettings = SoundSettings()

    /** Only present while AutoMix has a second song cued. */
    @Volatile internal var mixLevel: MixLevel? = null

    /** The gain that brings the song playing to the common loudness, in dB, and the one for the song after it ([nextSong]). */
    @Volatile var songGainDb: Float = 0f
    @Volatile var upcomingGainDb: Float = 0f

    /** A song's loudness, and how many seconds of it that goes by. */
    class Heard(val lufs: Double, val seconds: Int)

    /** What [meter] heard of the song that just ended, for the app to take ([takeMeasured]). */
    @Volatile private var measured: Heard? = null

    /** The same of the song playing, as far as it has come. */
    @Volatile private var soFar: Heard? = null

    /** Another song was gone to: what was heard belongs to the one left ([leaveSong]). */
    @Volatile private var left = false

    // The rest belongs to the playback thread.
    private val meter = LoudnessMeter()
    private val bells = Array(Bands.COUNT) { Filter() }
    private val bassShelf = Filter()
    private val trebleShelf = Filter()
    private val voiceLow = Array(2) { Filter() }
    private val voiceHigh = Array(2) { Filter() }
    private val bandsNow = FloatArray(Bands.COUNT)
    private var bassNow = 0f
    private var trebleNow = 0f
    private var sidesNow = 1f
    private var voiceNow = 0f
    private var gainNow = 1.0
    private var sampleRate = 0
    private var channels = 0
    private var fresh = true
    private var cut = true

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT && inputAudioFormat.channelCount in 1..Filter.CHANNELS) inputAudioFormat else AudioFormat.NOT_SET

    override fun onFlush(streamMetadata: StreamMetadata) {
        mixLevel?.reset()
        val format = inputAudioFormat
        if (format.sampleRate != sampleRate || format.channelCount != channels) {
            sampleRate = format.sampleRate
            channels = format.channelCount
            if (sampleRate > 0) {
                keepSoFar()
                meter.format(sampleRate, channels)
                for (i in 0..1) {
                    voiceLow[i].shape = Shape.lowPass(VOICE_FROM_HZ, sampleRate)
                    voiceHigh[i].shape = Shape.highPass(VOICE_TO_HZ, sampleRate)
                }
            }
            fresh = true
            cut = true
        }
        // One song running into the next, or a new speed: the sound goes on, and so do the filters. Emptied there, they would click.
        if (cut) forget()
        cut = false
    }

    /** The sound is about to jump (a seek, a skip): what the filters remember is not what comes next. The playback thread. */
    fun jump() {
        cut = true
    }

    override fun onReset() {
        sampleRate = 0
        channels = 0
        fresh = true
        cut = true
        forget()
    }

    private fun forget() {
        bells.forEach(Filter::clear)
        bassShelf.clear()
        trebleShelf.clear()
        voiceLow.forEach(Filter::clear)
        voiceHigh.forEach(Filter::clear)
    }

    /** The player's audio moves on to the next song here (the playback thread, between two buffers). */
    fun nextSong() {
        mixLevel?.reset()
        measured = heardNow()
        soFar = null
        meter.restart()
        songGainDb = upcomingGainDb
    }

    /** The loudness heard of the last song, once. */
    fun takeMeasured(): Heard? = measured.also { measured = null }

    /** What was heard of the song the listener (or the end of a crossfade) went away from; the next sound is another song's. */
    fun leaveSong(): Heard? = soFar.also {
        soFar = null
        left = true
    }

    private fun heardNow(): Heard? = meter.measured()?.let { Heard(it, meter.seconds) }

    private fun keepSoFar() {
        heardNow()?.let { soFar = it }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        if (left) {
            left = false
            soFar = null
            meter.restart()
        }
        if (settings.evenVolume && meter.seconds >= (soFar?.seconds ?: 0) + KEEP_EVERY_SECONDS) keepSoFar()
        val out = replaceOutputBuffer(size)
        val want = settings
        if (neutral(want)) {
            if (want.evenVolume) listen(inputBuffer.duplicate().order(inputBuffer.order()))
            out.put(inputBuffer)
            // From here a change eases in: only the first sound of all starts where it should be.
            fresh = false
        } else {
            shape(inputBuffer, out, want)
        }
        out.flip()
        mixLevel?.read(out, sampleRate, channels)
    }

    /** Nothing to do now, and nothing left over from a moment ago to ease out of. */
    private fun neutral(want: SoundSettings): Boolean =
        targetGain(want) == 1.0 && gainNow == 1.0 && want.quietVoice == 0 && voiceNow == 0f && want.sides == 1f && sidesNow == 1f &&
            want.bassDb == 0f && bassNow == 0f && want.trebleDb == 0f && trebleNow == 0f &&
            want.soundingBands.all { it == 0f } && bandsNow.all { it == 0f }

    private fun listen(input: ByteBuffer) {
        while (input.remaining() >= channels * 2) {
            val l = input.short / FULL
            val r = if (channels > 1) input.short / FULL else l
            meter.add(l, r)
        }
    }

    private fun shape(input: ByteBuffer, out: ByteBuffer, want: SoundSettings) {
        val stereo = channels > 1
        val frameBytes = channels * 2
        while (input.remaining() >= frameBytes) {
            ease(want)
            val frames = minOf(BLOCK, input.remaining() / frameBytes)
            val gain = gainNow
            val sides = sidesNow.toDouble()
            val voice = voiceNow.toDouble()
            repeat(frames) {
                var l = input.short / FULL
                var r = if (stereo) input.short / FULL else l
                if (want.evenVolume) meter.add(l, r)
                if (stereo && (voice > 0 || sides != 1.0)) {
                    val mid = (l + r) / 2
                    val side = (l - r) / 2
                    var centre = mid
                    if (voice > 0) {
                        // The voice sits in the middle of most mixes: the middle keeps only its bass and air, the sides stay as they are.
                        val kept = voiceLow[1].run(0, voiceLow[0].run(0, mid)) + voiceHigh[1].run(0, voiceHigh[0].run(0, mid))
                        centre = mid + (kept - mid) * voice
                    }
                    l = centre + side * sides
                    r = centre - side * sides
                }
                l = equalize(0, l) * gain
                out.putShort(sample(l))
                if (stereo) {
                    r = equalize(1, r) * gain
                    out.putShort(sample(r))
                }
            }
        }
    }

    private fun equalize(channel: Int, x: Double): Double {
        var y = x
        for (i in bells.indices) if (bandsNow[i] != 0f) y = bells[i].run(channel, y)
        if (bassNow != 0f) y = bassShelf.run(channel, y)
        if (trebleNow != 0f) y = trebleShelf.run(channel, y)
        return y
    }

    /** One step of every figure toward what is wanted ([fresh]: straight there), and the filters that go with it. */
    private fun ease(want: SoundSettings) {
        val target = want.soundingBands
        for (i in bandsNow.indices) {
            val next = toward(bandsNow[i], target[i])
            if (next != bandsNow[i] || (fresh && next != 0f)) {
                bandsNow[i] = next
                bells[i].shape = Shape.bell(Bands.HZ[i].toDouble(), Bands.OCTAVES, next.toDouble(), sampleRate)
                if (next == 0f) bells[i].clear()
            }
        }
        val bass = toward(bassNow, want.bassDb)
        if (bass != bassNow || (fresh && bass != 0f)) {
            bassNow = bass
            bassShelf.shape = Shape.lowShelf(SoundCurve.BASS_HZ, bass.toDouble(), sampleRate)
            if (bass == 0f) bassShelf.clear()
        }
        val treble = toward(trebleNow, want.trebleDb)
        if (treble != trebleNow || (fresh && treble != 0f)) {
            trebleNow = treble
            trebleShelf.shape = Shape.highShelf(SoundCurve.TREBLE_HZ, treble.toDouble(), sampleRate)
            if (treble == 0f) trebleShelf.clear()
        }
        sidesNow = toward(sidesNow, want.sides, SMALL_STEP)
        voiceNow = toward(voiceNow, want.quietVoice * VOICE_MOST / SoundSettings.STEPS, SMALL_STEP)
        val gain = targetGain(want)
        gainNow = if (fresh || abs(gain - gainNow) < 0.0005) gain else gainNow + (gain - gainNow) * EASE
        fresh = false
    }

    private fun toward(now: Float, target: Float, close: Float = CLOSE_DB): Float =
        if (fresh || abs(target - now) < close) target else now + (target - now) * EASE.toFloat()

    private var roomFor: SoundSettings? = null
    private var room = 1.0

    /** The song's own gain, less most of what the equalizer adds at its highest, so a lifted song is not squashed against the top. */
    private fun targetGain(want: SoundSettings): Double {
        if (want !== roomFor) {
            roomFor = want
            room = db(-ROOM * SoundCurve.peakDb(want.soundingBands, want.bassDb, want.trebleDb))
        }
        return if (want.evenVolume && songGainDb != 0f) room * db(songGainDb) else room
    }

    private fun db(v: Float) = if (v == 0f) 1.0 else 10.0.pow(v / 20.0)

    /** Straight through up to [KNEE]; what is over it bends toward full scale instead of being cut off. */
    private fun sample(x: Double): Short {
        val size = abs(x)
        val y = if (size <= KNEE) x else Math.copySign(KNEE + (1 - KNEE) * tanh((size - KNEE) / (1 - KNEE)), x)
        return Math.round(y * 32_767).toInt().coerceIn(-32_768, 32_767).toShort()
    }

    private companion object {
        const val FULL = 32_768.0

        /** Frames between two steps of the figures: under 3 ms. */
        const val BLOCK = 128

        /** The share of the way still to go covered in one step: about 40 ms to all but arrive. */
        const val EASE = 0.18
        const val CLOSE_DB = 0.05f
        const val SMALL_STEP = 0.005f
        const val KNEE = 0.89
        const val ROOM = 0.75f
        const val KEEP_EVERY_SECONDS = 5
        const val VOICE_FROM_HZ = 170.0
        const val VOICE_TO_HZ = 7_500.0
        const val VOICE_MOST = 0.97f
    }
}
