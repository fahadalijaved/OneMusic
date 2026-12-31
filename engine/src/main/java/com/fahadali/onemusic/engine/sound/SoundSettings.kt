package com.fahadali.onemusic.engine.sound

import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import java.util.Locale

/** The equalizer's bands: an octave apart, from the lowest bass to the last of the treble. */
object Bands {
    val HZ = intArrayOf(31, 62, 125, 250, 500, 1_000, 2_000, 4_000, 8_000, 16_000)
    val COUNT = HZ.size

    /** Each way, in dB. */
    const val RANGE_DB = 10f
    const val OCTAVES = 1.0

    val FLAT: List<Float> = List(COUNT) { 0f }

    fun decode(words: List<String>): List<Float> =
        if (words.size != COUNT) FLAT else words.map { (it.toFloatOrNull() ?: 0f).coerceIn(-RANGE_DB, RANGE_DB) }

    fun encode(bands: List<Float>): List<String> = bands.map { String.format(Locale.ROOT, "%.1f", it) }
}

/** A ready-made curve. [CUSTOM] stands for the listener's own. */
enum class SoundPreset(val word: String, val bands: List<Float>) {
    FLAT("flat", Bands.FLAT),
    BASS("bass", listOf(6f, 5.5f, 4.5f, 2.5f, 0.5f, 0f, 0f, 0f, 0f, 0f)),
    CLEAR_VOCALS("vocals", listOf(-3f, -2.5f, -1.5f, 0f, 2f, 3.5f, 4f, 3f, 1f, 0f)),
    BRIGHT("bright", listOf(0f, 0f, 0f, -0.5f, 0f, 1f, 2.5f, 4f, 5f, 5.5f)),
    POP("pop", listOf(-1f, 0.5f, 2f, 3f, 2f, 0f, -0.5f, 0.5f, 1.5f, 2f)),
    ROCK("rock", listOf(4.5f, 3.5f, 2f, 0f, -1.5f, -1f, 0.5f, 2.5f, 3.5f, 4f)),
    HIP_HOP("hiphop", listOf(5.5f, 5f, 2.5f, 1.5f, -0.5f, -0.5f, 1f, 0.5f, 2f, 2.5f)),
    ELECTRONIC("electronic", listOf(5f, 4.5f, 2f, 0f, -1.5f, 1f, 0.5f, 2f, 4f, 4.5f)),
    ACOUSTIC("acoustic", listOf(3f, 3f, 2.5f, 1f, 1.5f, 1.5f, 2.5f, 3f, 2.5f, 1.5f)),
    CLASSICAL("classical", listOf(3f, 2.5f, 1.5f, 0.5f, -0.5f, -0.5f, 0f, 1.5f, 2.5f, 3f)),
    JAZZ("jazz", listOf(3f, 2.5f, 1f, 1.5f, -1f, -1f, 0f, 1f, 2.5f, 3f)),
    SPOKEN("spoken", listOf(-6f, -4f, -1f, 1f, 2.5f, 3.5f, 3.5f, 2f, 0f, -2f)),
    CUSTOM("custom", Bands.FLAT),
    ;

    companion object {
        val WORDS = entries.map { it.word }
        fun of(word: String): SoundPreset = entries.firstOrNull { it.word == word } ?: FLAT
    }
}

/**
 * The sound the listener asked for. [bands] in dB; [bass], [treble], [width] and [quietVoice] 0 to [STEPS]. [on] covers the bands,
 * bass, treble and width; [quietVoice] (sing along) and [evenVolume] stand on their own.
 */
data class SoundSettings(
    val on: Boolean = false,
    val bands: List<Float> = Bands.FLAT,
    val bass: Int = 0,
    val treble: Int = 0,
    val width: Int = 0,
    val quietVoice: Int = 0,
    val evenVolume: Boolean = false,
) {
    /** The bands as they sound: flat while the equalizer is off. */
    val soundingBands: List<Float> get() = if (on) bands else Bands.FLAT
    val bassDb: Float get() = if (on) bass * BASS_DB / STEPS else 0f
    val trebleDb: Float get() = if (on) treble * TREBLE_DB / STEPS else 0f

    /** How much wider the sides are than recorded: 1 is as recorded. */
    val sides: Float get() = if (on) 1f + width * MORE_SIDES / STEPS else 1f

    companion object {
        const val STEPS = 10
        const val BASS_DB = 9f
        const val TREBLE_DB = 7f
        const val MORE_SIDES = 0.9f

        fun read(settings: SettingsStore, quietVoice: Int = 0): SoundSettings {
            val preset = SoundPreset.of(settings[Keys.SOUND_PRESET])
            return SoundSettings(
                on = settings[Keys.SOUND_ON],
                bands = if (preset == SoundPreset.CUSTOM) Bands.decode(settings[Keys.SOUND_BANDS]) else preset.bands,
                bass = settings[Keys.SOUND_BASS],
                treble = settings[Keys.SOUND_TREBLE],
                width = settings[Keys.SOUND_WIDTH],
                quietVoice = quietVoice,
                evenVolume = settings[Keys.EVEN_VOLUME],
            )
        }

        fun flow(settings: SettingsStore, quietVoice: Flow<Int>): Flow<SoundSettings> = combine(
            listOf(
                settings.flow(Keys.SOUND_ON), settings.flow(Keys.SOUND_PRESET), settings.flow(Keys.SOUND_BANDS), settings.flow(Keys.SOUND_BASS),
                settings.flow(Keys.SOUND_TREBLE), settings.flow(Keys.SOUND_WIDTH), settings.flow(Keys.EVEN_VOLUME), quietVoice,
            ),
        ) { read(settings, it.last() as Int) }.distinctUntilChanged()
    }
}

/** The curve [SoundSettings] makes, for drawing it and for leaving it room. */
object SoundCurve {
    private const val SAMPLE_RATE = 48_000
    const val BASS_HZ = 90.0
    const val TREBLE_HZ = 9_000.0

    /** The lift or cut at each of [hz], in dB. */
    fun gainsDb(bands: List<Float>, bassDb: Float, trebleDb: Float, hz: DoubleArray, sampleRate: Int = SAMPLE_RATE): FloatArray {
        val shapes = buildList {
            bands.forEachIndexed { i, db -> if (db != 0f) add(Shape.bell(Bands.HZ[i].toDouble(), Bands.OCTAVES, db.toDouble(), sampleRate)) }
            if (bassDb != 0f) add(Shape.lowShelf(BASS_HZ, bassDb.toDouble(), sampleRate))
            if (trebleDb != 0f) add(Shape.highShelf(TREBLE_HZ, trebleDb.toDouble(), sampleRate))
        }
        return FloatArray(hz.size) { i -> shapes.sumOf { it.gainDb(hz[i], sampleRate) }.toFloat() }
    }

    /** The highest point of the curve over 0 dB. */
    fun peakDb(bands: List<Float>, bassDb: Float, trebleDb: Float): Float =
        gainsDb(bands, bassDb, trebleDb, SCAN).max().coerceAtLeast(0f)

    /** Three points an octave from 20 Hz to 20 kHz. */
    private val SCAN = DoubleArray(31) { 20.0 * Math.pow(2.0, it / 3.0) }
}
