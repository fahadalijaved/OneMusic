package com.fahadali.onemusic.ui.common

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * How One UI tones what it has blurred, for a picture we blur ourselves: first the colours are lifted ([saturation]: 0 leaves them, 1 is the
 * most), then each channel's [from]..[to] is brought to [low]..[high], a little lighter or darker in between ([level], -100..100).
 * Lifting them is what keeps a frost the picture's own colour: a blur alone mixes them to grey.
 *
 * Pure (ARGB Ints), so it runs in plain JVM tests.
 */
class FrostTone(private val saturation: Float, private val level: Float, private val from: Float, private val to: Float, private val low: Float, private val high: Float) {

    private val curve = IntArray(256) { v ->
        val t = ((v - from) / (to - from)).coerceIn(0f, 1f)
        (low + (high - low) * (t + level / 100f * t * (1 - t))).roundToInt().coerceIn(0, 255)
    }

    fun on(color: Int): Int {
        val r = (color shr 16 and 0xFF) / 255f
        val g = (color shr 8 and 0xFF) / 255f
        val b = (color and 0xFF) / 255f
        val v = max(r, max(g, b))
        val least = min(r, min(g, b))
        val s = if (v <= 0f) 0f else (v - least) / v
        var toS = s
        var toV = v
        if (s > 0.0038f) {
            // One UI's own: how far a colour can go depends on how full and how light it is already.
            val s06 = s - 0.6f
            val s04 = s - 0.4f
            val k1 = 0.84415f + 0.53f * s06 * s06 + 0.43f * s04 * s04 * s04
            val k2 = 0.475f + 0.0064f * saturation / (1.04f - saturation + (s - 0.0038f) * 4.5f)
            val sat = min(saturation, min((s + k1) * (1f - s), 1.01f * (1f - v) / (k2 * v * s + 1f - v)))
            toS = (s + sat * s / (s + k1 - sat)).coerceIn(0f, 1f)
            toV = (v + k2 * v * sat * s / (1.01f - sat)).coerceIn(0f, 1f)
        }
        // The hue stays: each channel keeps its place between the lightest and the darkest.
        fun channel(c: Float): Int {
            val share = if (v > least) (v - c) / (v - least) else 0f
            return curve[(toV * (1f - toS * share) * 255f).roundToInt().coerceIn(0, 255)]
        }
        return (0xFF shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
    }

    companion object {
        /**
         * One UI's five steps of frost for white words, from the clearest to the thickest, and for dark ones: its middle set of three. The
         * fuller one turns a cover that is colourful already into neon, the plainer one turns any to grey.
         */
        val DARK = listOf(
            FrostTone(0.3f, -10f, 5f, 250f, 17.9f, 239.8f),
            FrostTone(0.3f, -15f, 5f, 250f, 17.8f, 209.1f),
            FrostTone(0.4f, -15f, 5f, 250f, 19.6f, 185.4f),
            FrostTone(0.4f, -23f, 5f, 250f, 21.6f, 141.5f),
            FrostTone(0.5f, -23f, 5f, 250f, 21.4f, 97.9f),
        )
        val LIGHT = listOf(
            FrostTone(0.25f, 15f, 5f, 245f, 17.8f, 247.3f),
            FrostTone(0.25f, 15f, 15f, 245f, 68.8f, 247.4f),
            FrostTone(0.35f, 20f, 15f, 235f, 118.6f, 246.1f),
            FrostTone(0.4f, 20f, 15f, 235f, 169.6f, 246.1f),
            FrostTone(0.55f, 20f, 15f, 235f, 208.1f, 246.3f),
        )
    }
}
