package com.fahadali.onemusic.engine.sound

import kotlin.math.log10

/**
 * How loud a song is as a whole, in LUFS (ITU-R BS.1770: a filter for how the ear weighs tones, blocks of 400 ms, the quiet ones left
 * out), measured on the way to the speaker. [measured] once there is enough of the song to go by.
 */
class LoudnessMeter {
    private val head = Filter()
    private val low = Filter()
    private var channels = 0
    private var stepFrames = 0
    private var sum = 0.0
    private var frames = 0
    private val steps = DoubleArray(BLOCK_STEPS)
    private var stepCount = 0L

    /** Blocks by loudness, a tenth of a LU each: a whole song fits in a fixed space. */
    private val counts = IntArray(BINS)

    fun format(sampleRate: Int, channelCount: Int) {
        channels = channelCount.coerceAtMost(Filter.CHANNELS)
        stepFrames = sampleRate / 10
        head.shape = Shape.highShelf(HEAD_HZ, HEAD_DB, sampleRate)
        low.shape = Shape.highPass(LOW_HZ, sampleRate)
        restart()
    }

    fun restart() {
        head.clear()
        low.clear()
        sum = 0.0
        frames = 0
        stepCount = 0
        counts.fill(0)
    }

    /** One frame, -1..1. */
    fun add(left: Double, right: Double) {
        val l = low.run(0, head.run(0, left))
        sum += l * l
        if (channels > 1) {
            val r = low.run(1, head.run(1, right))
            sum += r * r
        }
        if (++frames < stepFrames) return
        steps[(stepCount % BLOCK_STEPS).toInt()] = sum / frames
        stepCount++
        sum = 0.0
        frames = 0
        if (stepCount >= BLOCK_STEPS) {
            val lufs = lufs(steps.average())
            if (lufs >= SILENCE_LUFS) counts[((lufs - SILENCE_LUFS) * 10).toInt().coerceIn(0, BINS - 1)]++
        }
    }

    /** Seconds of sound heard so far. */
    val seconds: Int get() = (stepCount / 10).toInt()

    /** The song's loudness, or null before [ENOUGH_SECONDS] of it. */
    fun measured(): Double? {
        if (seconds < ENOUGH_SECONDS) return null
        val all = mean(0) ?: return null
        val gate = ((lufs(all) - GATE_LU - SILENCE_LUFS) * 10).toInt().coerceIn(0, BINS - 1)
        return mean(gate)?.let(::lufs)
    }

    private fun mean(fromBin: Int): Double? {
        var total = 0.0
        var n = 0L
        for (i in fromBin until BINS) {
            if (counts[i] == 0) continue
            total += counts[i] * power(SILENCE_LUFS + (i + 0.5) / 10)
            n += counts[i]
        }
        return if (n == 0L) null else total / n
    }

    private fun lufs(power: Double) = -0.691 + 10 * log10(power.coerceAtLeast(1e-12))
    private fun power(lufs: Double) = Math.pow(10.0, (lufs + 0.691) / 10)

    companion object {
        const val ENOUGH_SECONDS = 45
        private const val SILENCE_LUFS = -70.0
        private const val GATE_LU = 10.0
        private const val BINS = 800
        private const val BLOCK_STEPS = 4
        private const val HEAD_HZ = 1_500.0
        private const val HEAD_DB = 4.0
        private const val LOW_HZ = 38.0
    }
}
