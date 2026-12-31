package com.fahadali.onemusic.ui.player.now

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils
import com.fahadali.onemusic.R

/**
 * The play button's ring while a song loads: a faint full circle and, over it, an arc that fills toward "enough to start"
 * ([setProgress], 0..1). Each new value is reached over the time until the next one is due, so four updates a second read as one
 * steady fill rather than four jumps. Drawing allocates nothing.
 */
class LoadRingView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private val stroke = resources.getDimension(R.dimen.stream_ring_stroke)
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = stroke }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
        strokeCap = Paint.Cap.ROUND
    }
    private val oval = RectF()
    private var shown = 0f
    private var target = 0f
    private var animator: ValueAnimator? = null

    var color: Int = 0
        set(value) {
            field = value
            arc.color = value
            track.color = ColorUtils.setAlphaComponent(value, TRACK_ALPHA)
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        color = 0xFF000000.toInt()
    }

    /** The share of the start buffer loaded. [animate]: glide there; otherwise jump (a new song starts empty). */
    fun setProgress(value: Float, animate: Boolean) {
        val v = value.coerceIn(0f, 1f)
        if (v == target && (animator?.isRunning == true || shown == v)) return
        target = v
        animator?.cancel()
        if (!animate || !isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled() || v < shown) {
            shown = v
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(shown, v).apply {
            duration = GLIDE_MS
            interpolator = LinearInterpolator()
            addUpdateListener {
                shown = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val inset = stroke / 2f
        oval.set(inset, inset, width - inset, height - inset)
        canvas.drawOval(oval, track)
        // A sliver shows from the start, so the ring reads as waiting on bytes, not as an empty decoration.
        val sweep = 360f * shown.coerceAtLeast(MIN_SHOWN)
        canvas.drawArc(oval, -90f, sweep, false, arc)
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        shown = target
        super.onDetachedFromWindow()
    }

    private companion object {
        const val GLIDE_MS = 250L
        const val TRACK_ALPHA = 0x40
        const val MIN_SHOWN = 0.03f
    }
}
