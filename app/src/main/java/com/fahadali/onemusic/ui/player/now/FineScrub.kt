package com.fahadali.onemusic.ui.player.now

import kotlin.math.roundToInt

/**
 * Seeking more slowly with the finger lifted off the seek bar: on the bar the song follows the finger, [HALF_DP] above it a move goes
 * half as far, [QUARTER_DP] above it a quarter. Changing height never moves the song by itself: the new rate counts from where the
 * finger and the song are then.
 *
 * Works in the bar's own steps. [start] with the finger down, [lift] with its height, [move] with the step the finger is at.
 */
class FineScrub {

    enum class Rate(val share: Float) { FULL(1f), HALF(0.5f), QUARTER(0.25f) }

    var rate = Rate.FULL
        private set

    private var steps = 1
    private var finger = 0
    private var fingerFrom = 0
    private var songFrom = 0f
    private var song = 0f

    /** The finger came down on step [at] of [steps]. */
    fun start(at: Int, steps: Int) {
        this.steps = steps
        rate = Rate.FULL
        finger = at
        fingerFrom = at
        song = at.toFloat()
        songFrom = song
    }

    /** The finger is [aboveDp] over the bar's top edge (below it: negative). Whether the rate changed. */
    fun lift(aboveDp: Float): Boolean {
        val next = when {
            aboveDp > QUARTER_DP -> Rate.QUARTER
            aboveDp > HALF_DP -> Rate.HALF
            else -> Rate.FULL
        }
        if (next == rate) return false
        rate = next
        fingerFrom = finger
        songFrom = song
        return true
    }

    /** The finger is at step [at]: the step the song is at. */
    fun move(at: Int): Int {
        finger = at
        song = (songFrom + (at - fingerFrom) * rate.share).coerceIn(0f, steps.toFloat())
        return song.roundToInt()
    }

    companion object {
        /** One UI 9.5's heights. */
        const val HALF_DP = 20f
        const val QUARTER_DP = 80f
    }
}
