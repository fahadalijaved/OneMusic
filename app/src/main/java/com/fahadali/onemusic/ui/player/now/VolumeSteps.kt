package com.fahadali.onemusic.ui.player.now

import kotlin.math.roundToInt

/**
 * The media volume's steps (Android has 15 to 25 of them) against a bar that moves smoothly: the bar follows the finger to the pixel
 * and the volume is the step nearest to where it is, so a step changes half way between two steps' places, as the finger crosses it.
 */
object VolumeSteps {

    /** The step nearest to [fraction] (0..1 along the bar) between [min] and [max]. */
    fun stepAt(fraction: Float, min: Int, max: Int): Int {
        if (max <= min) return min
        return (min + fraction.coerceIn(0f, 1f) * (max - min)).roundToInt().coerceIn(min, max)
    }

    /** Where [step] sits along the bar, 0..1. */
    fun fractionOf(step: Int, min: Int, max: Int): Float {
        if (max <= min) return 0f
        return ((step - min).toFloat() / (max - min)).coerceIn(0f, 1f)
    }

    /** [step] as a percentage of the range, for TalkBack ("40%"). */
    fun percent(step: Int, min: Int, max: Int): Int = (fractionOf(step, min, max) * 100f).roundToInt()
}
