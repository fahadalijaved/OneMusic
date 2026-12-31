package com.fahadali.onemusic.engine.sound

import java.nio.ByteBuffer
import kotlin.math.log10

/**
 * RMS level at the end of a deck's processor chain, before the crossfade volume.
 * The paused deck may have decoded only a fraction of a second of the intro. Use as many
 * 100 ms blocks as we have, up to 800 ms so a single rest in the outro doesn't start a fade.
 */
internal class MixLevel {
    private val blocks = DoubleArray(8)
    private var count = 0
    private var index = 0
    private var energy = 0.0
    private var samples = 0

    /** Written by the audio thread, read by the transition on the main thread. */
    @Volatile var db: Double = Double.NaN
        private set

    fun reset() {
        count = 0
        index = 0
        energy = 0.0
        samples = 0
        db = Double.NaN
    }

    /** Absolute reads leave every sample for the audio sink. */
    fun read(pcm: ByteBuffer, sampleRate: Int, channels: Int) {
        val block = (sampleRate / 10) * channels
        var at = pcm.position()
        while (at + 1 < pcm.limit()) {
            val sample = pcm.getShort(at).toDouble()
            at += 2
            energy += sample * sample
            if (++samples < block) continue
            blocks[index] = energy / samples
            index = (index + 1) % blocks.size
            count = minOf(count + 1, blocks.size)
            samples = 0
            energy = 0.0
            var total = 0.0
            for (i in 0 until count) total += blocks[i]
            db = 10 * log10((total / count / (32768.0 * 32768.0)).coerceAtLeast(1e-12))
        }
    }
}
