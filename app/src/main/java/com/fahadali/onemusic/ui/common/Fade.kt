package com.fahadali.onemusic.ui.common

import android.animation.ValueAnimator
import android.view.animation.LinearInterpolator

/**
 * Something that comes and goes evenly in a time of its own, however fast the page under it moves: a floating header's glass, the name
 * in an opened page's bar. [drawn] is told each time [amount] changes. With no times it only ever is there or not ([set]).
 */
class Fade(private var on: Boolean, private val inMs: Long = 0, private val outMs: Long = 0, private val drawn: () -> Unit) {

    /** How far it is there: 0 to 1. */
    var amount = if (on) 1f else 0f
        private set
    private var going: ValueAnimator? = null

    fun to(on: Boolean) {
        if (on == this.on) return
        this.on = on
        going?.cancel()
        going = ValueAnimator.ofFloat(amount, if (on) 1f else 0f).apply {
            duration = if (on) inMs else outMs
            interpolator = LinearInterpolator()
            addUpdateListener {
                amount = it.animatedValue as Float
                drawn()
            }
            start()
        }
    }

    /** There or not from now on, with nothing in between. */
    fun set(on: Boolean) {
        if (on == this.on && amount == (if (on) 1f else 0f)) return
        going?.cancel()
        this.on = on
        amount = if (on) 1f else 0f
        drawn()
    }

    companion object {
        /** The glass behind a header's buttons, in and out. */
        const val GLASS_MS = 150L
    }
}
