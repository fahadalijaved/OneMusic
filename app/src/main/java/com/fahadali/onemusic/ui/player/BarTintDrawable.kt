package com.fahadali.onemusic.ui.player

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.animation.PathInterpolator
import com.fahadali.onemusic.ui.player.now.ArtworkTint

/**
 * The mini player's song colour, laid on the floating container's pill: a capsule (round ends, as the pill is) under the bar's row.
 * [color] is what it draws now; [show] moves it to a new colour, at once or crossfading over [BarTint.CROSSFADE_MS].
 *
 * One animator, made once and restarted from wherever the colour is (a second change mid-way never stacks a second animator), and
 * nothing is allocated per frame. Fully transparent draws nothing, so the bar shows its neutral glass.
 */
class BarTintDrawable : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var from = 0
    private var to = 0

    /** The colour drawn now (ARGB; transparent: nothing). */
    var color: Int = 0
        private set

    /** The colour it is on its way to (or at). */
    val target: Int get() = to

    private val animator: ValueAnimator by lazy {
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = BarTint.CROSSFADE_MS
            interpolator = PathInterpolator(0.33f, 0f, 0.3f, 1f)
            addUpdateListener { a -> paintAt(a.animatedFraction) }
        }
    }

    /** Whether a crossfade is running. */
    val animating: Boolean get() = color != to

    /** Moves to [target]: crossfading from what is drawn now when [animate], at once otherwise. */
    fun show(target: Int, animate: Boolean) {
        // To or from nothing, only the alpha moves: the hue never passes through black.
        val end = if ((target ushr 24) == 0) (if ((color ushr 24) != 0) color else to) and 0x00FFFFFF else target
        if (end == to && (animate || color == to)) return
        val start = if ((color ushr 24) == 0) end and 0x00FFFFFF else color
        to = end
        if (!animate || start == end) {
            if (animator.isStarted) animator.cancel()
            from = end
            paintAt(1f)
            return
        }
        from = start
        if (animator.isStarted) animator.cancel()
        animator.start()
    }

    private fun paintAt(t: Float) {
        val c = if (t >= 1f) to else ArtworkTint.blend(from, to, t)
        if (c == color) return
        color = c
        invalidateSelf()
    }

    /** Stops a crossfade where it is going. */
    fun finish() {
        if (animator.isStarted) animator.cancel()
        paintAt(1f)
    }

    override fun draw(canvas: Canvas) {
        val c = color
        if ((c ushr 24) == 0) return
        val b = bounds
        if (b.isEmpty) return
        rect.set(b)
        val r = b.height() / 2f
        paint.color = c
        canvas.drawRoundRect(rect, r, r, paint)
    }

    override fun setAlpha(alpha: Int) = Unit

    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
