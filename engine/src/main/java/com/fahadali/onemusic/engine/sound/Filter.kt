package com.fahadali.onemusic.engine.sound

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt

/** One second-order filter's figures (Robert Bristow-Johnson's equalizer cookbook), already divided by a0. */
class Shape(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {

    /** How much this lifts or lowers a tone of [hz], in dB. */
    fun gainDb(hz: Double, sampleRate: Int): Double {
        val w = 2 * PI * hz / sampleRate
        val re1 = cos(w)
        val im1 = -sin(w)
        val re2 = cos(2 * w)
        val im2 = -sin(2 * w)
        val top = square(b0 + b1 * re1 + b2 * re2) + square(b1 * im1 + b2 * im2)
        val bottom = square(1 + a1 * re1 + a2 * re2) + square(a1 * im1 + a2 * im2)
        return 10 * ln(top / bottom) / ln(10.0)
    }

    companion object {
        /** A bell of [db] around [hz], [octaves] wide. */
        fun bell(hz: Double, octaves: Double, db: Double, sampleRate: Int): Shape {
            val a = 10.0.pow(db / 40)
            val w = angle(hz, sampleRate)
            val alpha = sin(w) * sinh(ln(2.0) / 2 * octaves * w / sin(w))
            val a0 = 1 + alpha / a
            return Shape((1 + alpha * a) / a0, -2 * cos(w) / a0, (1 - alpha * a) / a0, -2 * cos(w) / a0, (1 - alpha / a) / a0)
        }

        /** Everything under [hz] by [db]. */
        fun lowShelf(hz: Double, db: Double, sampleRate: Int): Shape {
            val a = 10.0.pow(db / 40)
            val w = angle(hz, sampleRate)
            val c = cos(w)
            val r = 2 * sqrt(a) * (sin(w) / sqrt(2.0))
            val a0 = (a + 1) + (a - 1) * c + r
            return Shape(
                a * ((a + 1) - (a - 1) * c + r) / a0,
                2 * a * ((a - 1) - (a + 1) * c) / a0,
                a * ((a + 1) - (a - 1) * c - r) / a0,
                -2 * ((a - 1) + (a + 1) * c) / a0,
                ((a + 1) + (a - 1) * c - r) / a0,
            )
        }

        /** Everything over [hz] by [db]. */
        fun highShelf(hz: Double, db: Double, sampleRate: Int): Shape {
            val a = 10.0.pow(db / 40)
            val w = angle(hz, sampleRate)
            val c = cos(w)
            val r = 2 * sqrt(a) * (sin(w) / sqrt(2.0))
            val a0 = (a + 1) - (a - 1) * c + r
            return Shape(
                a * ((a + 1) + (a - 1) * c + r) / a0,
                -2 * a * ((a - 1) + (a + 1) * c) / a0,
                a * ((a + 1) + (a - 1) * c - r) / a0,
                2 * ((a - 1) - (a + 1) * c) / a0,
                ((a + 1) - (a - 1) * c - r) / a0,
            )
        }

        /** Only what is under [hz]. */
        fun lowPass(hz: Double, sampleRate: Int, q: Double = sqrt(0.5)): Shape {
            val w = angle(hz, sampleRate)
            val alpha = sin(w) / (2 * q)
            val a0 = 1 + alpha
            return Shape((1 - cos(w)) / 2 / a0, (1 - cos(w)) / a0, (1 - cos(w)) / 2 / a0, -2 * cos(w) / a0, (1 - alpha) / a0)
        }

        /** Only what is over [hz]. */
        fun highPass(hz: Double, sampleRate: Int, q: Double = sqrt(0.5)): Shape {
            val w = angle(hz, sampleRate)
            val alpha = sin(w) / (2 * q)
            val a0 = 1 + alpha
            return Shape((1 + cos(w)) / 2 / a0, -(1 + cos(w)) / a0, (1 + cos(w)) / 2 / a0, -2 * cos(w) / a0, (1 - alpha) / a0)
        }

        /** Kept under half the sample rate, where these figures stop meaning anything. */
        private fun angle(hz: Double, sampleRate: Int) = 2 * PI * hz.coerceAtMost(sampleRate * 0.45) / sampleRate

        private fun square(v: Double) = v * v
    }
}

/** A [Shape] at work on up to two channels. */
class Filter {
    var shape: Shape? = null
    private val z1 = DoubleArray(CHANNELS)
    private val z2 = DoubleArray(CHANNELS)

    fun run(channel: Int, x: Double): Double {
        val s = shape ?: return x
        val y = s.b0 * x + z1[channel]
        z1[channel] = s.b1 * x - s.a1 * y + z2[channel]
        z2[channel] = s.b2 * x - s.a2 * y
        return y
    }

    /** Forgets the sound before this (a seek, another song). */
    fun clear() {
        z1.fill(0.0)
        z2.fill(0.0)
    }

    companion object {
        const val CHANNELS = 2
    }
}
