package com.fahadali.onemusic.ui.player.now

import android.animation.ValueAnimator
import com.fahadali.onemusic.ui.player.motion.Ease

/** One value between 0 and 1 that goes where it is sent, on the player's soft curve, from wherever it is; [changed] hears each step. */
class Fade(start: Float = 0f, private val changed: (Float) -> Unit) {

    var value = start
        private set
    private var running: ValueAnimator? = null

    /** To [target] in [ms]; 0: at once. */
    fun to(target: Float, ms: Long) {
        running?.cancel()
        running = null
        if (ms <= 0L || value == target) {
            value = target
            changed(target)
            return
        }
        running = ValueAnimator.ofFloat(value, target).apply {
            duration = ms
            interpolator = Ease.SOFT
            addUpdateListener {
                value = it.animatedValue as Float
                changed(value)
            }
            start()
        }
    }

    fun cancel() {
        running?.cancel()
        running = null
    }
}
