package com.fahadali.onemusic.ui.player.motion

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View

/**
 * Next and previous held down wind the song on or back, as One UI 9.5's do: from [FIRST_MS] on a step every [EVERY_MS], each length of
 * step ([STEPS_MS]) twice and then the longest. Let go it stops, and is no tap. [wind] gets each step's length; false stops it.
 */
@SuppressLint("ClickableViewAccessibility") // The seek bar does the same for TalkBack and keys.
class HoldToWind(private val button: View, private val wind: (stepMs: Long) -> Boolean) {

    private var steps = 0
    private val next = object : Runnable {
        override fun run() {
            if (!button.isPressed || !button.isEnabled) return
            if (!wind(stepAt(steps++))) return
            button.postDelayed(this, EVERY_MS)
        }
    }

    init {
        button.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    steps = 0
                    view.removeCallbacks(next)
                    view.postDelayed(next, FIRST_MS)
                }
                MotionEvent.ACTION_UP -> {
                    view.removeCallbacks(next)
                    if (steps > 0) {
                        view.isPressed = false
                        val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                        view.onTouchEvent(cancel)
                        cancel.recycle()
                        return@setOnTouchListener true
                    }
                }
                MotionEvent.ACTION_CANCEL -> view.removeCallbacks(next)
            }
            false
        }
    }

    companion object {
        const val FIRST_MS = 400L
        const val EVERY_MS = 400L
        private val STEPS_MS = longArrayOf(2_000, 3_000, 4_000, 8_000, 16_000)

        /** The length of the step after [done] others. */
        fun stepAt(done: Int): Long = STEPS_MS[(done / 2).coerceAtMost(STEPS_MS.lastIndex)]
    }
}
