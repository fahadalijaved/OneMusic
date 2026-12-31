package com.fahadali.onemusic.ui.player.queue

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.os.SystemClock
import java.util.Random

/**
 * The mark of the song playing now, as One UI 9.5 draws it: three columns of dots ([PlayingDots]) that climb and fall, a dot at a time,
 * while the music plays, and settle to three dots in a line once it is paused. With animations off it is a still picture either way.
 * Nothing runs while it is off screen. Drawn in a box [sizePx] wide, or to whatever size its bounds give it.
 */
class PlayingDotsDrawable(private val sizePx: Int, color: Int) : Drawable(), Animatable {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private val solid = paint.alpha
    private var strength = 0xFF
    private val dots = PlayingDots()
    private var playing = false
    private var stepping = false
    private val step = Runnable {
        stepping = false
        next()
    }

    /** The columns move while [playing]; paused, they settle to the line. */
    fun setPlaying(playing: Boolean) {
        if (this.playing == playing) return
        this.playing = playing
        go()
    }

    /** From the state now: on step by step where it can be seen to move, at once to the still picture where it cannot. */
    private fun go() {
        unscheduleSelf(step)
        stepping = false
        if (isVisible && ValueAnimator.areAnimatorsEnabled()) next() else {
            dots.stand(playing)
            invalidateSelf()
        }
    }

    private fun next() {
        if (!ValueAnimator.areAnimatorsEnabled()) dots.stand(playing) else dots.step(playing)
        invalidateSelf()
        if (!isVisible || !ValueAnimator.areAnimatorsEnabled() || (!playing && dots.atRest)) return
        stepping = true
        scheduleSelf(step, SystemClock.uptimeMillis() + if (playing) STEP_MS else SETTLE_STEP_MS)
    }

    override fun draw(canvas: Canvas) {
        val unit = minOf(bounds.width(), bounds.height()) / BOX
        val left = bounds.exactCenterX() - unit * BOX / 2
        val top = bounds.exactCenterY() - unit * BOX / 2
        for (column in 0 until PlayingDots.COLUMNS) for (dot in 0 until PlayingDots.HIGHEST) {
            val alpha = dots.alpha(column, dot, playing)
            if (alpha == 0) continue
            paint.alpha = solid * alpha / 0xFF * strength / 0xFF
            canvas.drawCircle(left + unit * (FIRST_X + column * GAP), top + unit * (LOWEST_Y - dot * GAP), unit * RADIUS, paint)
        }
    }

    override fun start() = setPlaying(true)

    override fun stop() = setPlaying(false)

    override fun isRunning() = stepping

    override fun setVisible(visible: Boolean, restart: Boolean): Boolean {
        val changed = super.setVisible(visible, restart)
        if (changed) go()
        return changed
    }

    override fun getIntrinsicWidth() = sizePx
    override fun getIntrinsicHeight() = sizePx

    override fun setAlpha(alpha: Int) {
        strength = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    private companion object {
        // One UI 9.5's places in a box 24 wide: the first column, the lowest dot, from one dot to the next, a dot's radius.
        const val BOX = 24f
        const val FIRST_X = 7.5f
        const val LOWEST_Y = 20.25f
        const val GAP = 4f
        const val RADIUS = 1.25f
        const val STEP_MS = 100L
        const val SETTLE_STEP_MS = 80L
    }
}

/**
 * How high the mark's three columns stand. Playing, each goes a dot at a time to a height of its own, 0 to 5, then picks the next; on
 * its way down its top dots fade. Paused, each goes a dot at a time to the third dot, which alone is drawn: three dots in a line.
 */
internal class PlayingDots(private val random: Random = Random()) {
    private val heights = IntArray(COLUMNS) { REST }
    private val goals = IntArray(COLUMNS) { REST }
    private val falling = BooleanArray(COLUMNS)

    /** Every column stands at the line of rest. */
    val atRest: Boolean get() = heights.all { it == REST }

    fun height(column: Int): Int = heights[column]

    fun step(playing: Boolean) {
        for (i in 0 until COLUMNS) {
            if (!playing) goals[i] = REST
            when {
                heights[i] < goals[i] -> heights[i]++
                heights[i] > goals[i] -> heights[i]--
                playing -> {
                    goals[i] = random.nextInt(HIGHEST + 1)
                    falling[i] = goals[i] < heights[i]
                }
            }
        }
    }

    /** The still picture of a song that plays ([playing]) or is paused. */
    fun stand(playing: Boolean) {
        for (i in 0 until COLUMNS) {
            heights[i] = if (playing) STILL[i] else REST
            goals[i] = heights[i]
            falling[i] = false
        }
    }

    /** How strongly the [dot]th dot from the foot of [column] is drawn, 0 to 255. */
    fun alpha(column: Int, dot: Int, playing: Boolean): Int = when {
        !playing && heights[column] == REST -> if (dot == REST - 1) 0xFF else 0
        dot >= heights[column] -> 0
        falling[column] && dot >= goals[column] - 1 -> 0xFF - dot * FADE
        else -> 0xFF
    }

    companion object {
        const val COLUMNS = 3
        const val HIGHEST = 5
        const val REST = 3

        /** What each dot of a falling column loses against the one under it. */
        private const val FADE = 60
        private val STILL = intArrayOf(2, 5, 3)
    }
}
