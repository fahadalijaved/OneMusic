package com.fahadali.onemusic.ui.player.motion

import android.view.animation.Interpolator

/**
 * One of One UI's curves, from (0, 0) to (1, 1) through the control points ([x1], [y1]) and ([x2], [y2]). Pure arithmetic, so what is
 * drawn from it can be read for any moment, by an animator or without one.
 */
class Ease(private val x1: Float, private val y1: Float, private val x2: Float, private val y2: Float) : Interpolator {

    override fun getInterpolation(input: Float): Float {
        if (input <= 0f) return 0f
        if (input >= 1f) return 1f
        // How far along the curve its x is [input]: x only grows, so halving finds it.
        var low = 0f
        var high = 1f
        repeat(HALVINGS) {
            val middle = (low + high) / 2f
            if (along(x1, x2, middle) < input) low = middle else high = middle
        }
        return along(y1, y2, (low + high) / 2f)
    }

    private fun along(a: Float, b: Float, t: Float): Float {
        val rest = 1f - t
        return 3f * rest * rest * t * a + 3f * rest * t * t * b + t * t * t
    }

    companion object {
        /** Slow at both ends alike. */
        val EVEN = Ease(0.33f, 0f, 0.67f, 1f)

        /** Slow at both ends, longer at the second: the player's covers, buttons and panels. */
        val SOFT = Ease(0.33f, 0f, 0.4f, 1f)

        /** Soon there, and then slow for a long time. */
        val LONG = Ease(0.33f, 0f, 0.1f, 1f)

        /** Something held under the finger grows or moves out of its way. */
        val HELD = Ease(0.4f, 0f, 0.2f, 1f)

        /** What leaves for good, or comes to its place from afar: slow to set off, and still quick at its end. */
        val LATE = Ease(0.5f, 0f, 0.83f, 0.83f)

        /** What follows a tap: off at once, and a long way to rest. */
        val QUICK = Ease(0.22f, 0.25f, 0f, 1f)

        private const val HALVINGS = 18
    }
}
